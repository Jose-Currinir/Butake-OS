// Puente HomeKit de Butake OS: presenta la TV como "Televisor" de HomeKit para que aparezca en Apple TV Remote
// (Centro de control del iPhone) y traduce sus teclas a teclas de Android.
//
// Compatible con la versión anterior:
//   - mismo binario /system/bin/butake-remote, lanzado por init como usuario shell;
//   - mismo canal con Mandos: socket abstracto "butake.remote.setup", órdenes status|enable|disable,
//     respuesta "off" o el código de 8 dígitos;
//   - mismo estado en /data/local/tmp/butake-remote (enabled, pin, homekit/ con el formato de brutella/hap),
//     así una TV ya agregada en Casa sigue vinculada.
//
// Novedad: característica RemoteKey (flechas, OK, Atrás, Inicio, Play/Pausa, Info), modo de energía,
// entrada "Butake OS" y altavoz con volumen.
package main

import (
	"bufio"
	"context"
	"crypto/rand"
	"fmt"
	"log"
	"math/big"
	"net"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"syscall"
	"time"

	"github.com/brutella/hap"
	"github.com/brutella/hap/accessory"
	"github.com/brutella/hap/characteristic"
	hlog "github.com/brutella/hap/log"
	"github.com/brutella/hap/service"
)

const (
	stateDir   = "/data/local/tmp/butake-remote"
	socketName = "@butake.remote.setup"
	mandos     = "cl.butake.remote"
	port       = ":51826"
)

var (
	mu      sync.Mutex
	cancel  context.CancelFunc
	running bool
	keys    = make(chan string, 32)
)

func main() {
	logFile, err := os.OpenFile(filepath.Join(stateDir, "registro.txt"), os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0600)
	if err == nil {
		log.SetOutput(logFile)
		hlog.Info.SetOutput(logFile)
		// Registro detallado del protocolo HomeKit solo si existe el archivo "depurar".
		if _, err := os.Stat(filepath.Join(stateDir, "depurar")); err == nil {
			hlog.Debug.SetOutput(logFile)
		}
	}
	log.SetFlags(log.Ldate | log.Ltime)
	if err := os.MkdirAll(filepath.Join(stateDir, "homekit"), 0700); err != nil {
		log.Fatalf("no se pudo crear el estado: %v", err)
	}
	go sendKeys()
	if enabled() {
		start()
	}
	listen()
}

// ---- Canal con Mandos ----

func listen() {
	ln, err := net.Listen("unix", socketName)
	if err != nil {
		log.Fatalf("socket de configuración: %v", err)
	}
	log.Printf("escuchando a Mandos")
	for {
		conn, err := ln.Accept()
		if err != nil {
			continue
		}
		go handle(conn.(*net.UnixConn))
	}
}

func handle(conn *net.UnixConn) {
	defer conn.Close()
	if !trusted(conn) {
		log.Printf("conexión rechazada: no es Mandos")
		return
	}
	conn.SetDeadline(time.Now().Add(3 * time.Second))
	line, err := bufio.NewReader(conn).ReadString('\n')
	if err != nil && line == "" {
		return
	}
	var reply string
	switch strings.TrimSpace(line) {
	case "enable":
		os.WriteFile(filepath.Join(stateDir, "enabled"), nil, 0600)
		start()
		reply = pin()
	case "disable":
		os.Remove(filepath.Join(stateDir, "enabled"))
		stop()
		reply = "off"
	default:
		if enabled() {
			reply = pin()
		} else {
			reply = "off"
		}
	}
	conn.Write([]byte(reply + "\n"))
}

// Solo Mandos (y root/shell para diagnóstico por ADB) pueden activar o desactivar el mando.
func trusted(conn *net.UnixConn) bool {
	raw, err := conn.SyscallConn()
	if err != nil {
		return false
	}
	var cred *syscall.Ucred
	raw.Control(func(fd uintptr) {
		cred, _ = syscall.GetsockoptUcred(int(fd), syscall.SOL_SOCKET, syscall.SO_PEERCRED)
	})
	if cred == nil {
		return false
	}
	if cred.Uid == 0 || cred.Uid == 2000 {
		return true
	}
	cmdline, err := os.ReadFile(fmt.Sprintf("/proc/%d/cmdline", cred.Pid))
	if err != nil {
		return false
	}
	name := strings.SplitN(string(cmdline), "\x00", 2)[0]
	return name == mandos
}

func enabled() bool {
	_, err := os.Stat(filepath.Join(stateDir, "enabled"))
	return err == nil
}

// Código de 8 dígitos, estable mientras no se borre el estado.
func pin() string {
	path := filepath.Join(stateDir, "pin")
	if data, err := os.ReadFile(path); err == nil {
		value := strings.TrimSpace(string(data))
		if len(value) == 8 && strings.Trim(value, "0123456789") == "" && !weak(value) {
			return value
		}
	}
	var value string
	for value == "" || weak(value) {
		n, _ := rand.Int(rand.Reader, big.NewInt(100000000))
		value = fmt.Sprintf("%08d", n.Int64())
	}
	os.WriteFile(path, []byte(value), 0600)
	return value
}

// HomeKit rechaza códigos triviales.
func weak(p string) bool {
	switch p {
	case "00000000", "11111111", "22222222", "33333333", "44444444", "55555555", "66666666",
		"77777777", "88888888", "99999999", "12345678", "87654321":
		return true
	}
	return false
}

// ---- Accesorio HomeKit ----

func start() {
	mu.Lock()
	defer mu.Unlock()
	if running {
		return
	}
	ctx, c := context.WithCancel(context.Background())
	cancel = c
	running = true
	go func() {
		for ctx.Err() == nil {
			if err := serve(ctx); err != nil && ctx.Err() == nil {
				log.Printf("servidor HomeKit: %v; reintentando", err)
				time.Sleep(5 * time.Second)
			}
		}
	}()
}

func stop() {
	mu.Lock()
	defer mu.Unlock()
	if running {
		cancel()
		running = false
	}
}

func serve(ctx context.Context) error {
	tv := accessory.New(accessory.Info{
		Name:         "Butake TV",
		Manufacturer: "Butake",
		Model:        "Butake OS",
		SerialNumber: "BUTAKE-HP",
		Firmware:     "2.0",
	}, accessory.TypeTelevision)

	television := service.NewTelevision()
	television.Primary = true
	television.ConfiguredName.SetValue("Butake TV")
	television.Active.SetValue(characteristic.ActiveActive)
	television.ActiveIdentifier.SetValue(1)
	television.SleepDiscoveryMode.SetValue(characteristic.SleepDiscoveryModeAlwaysDiscoverable)
	television.Active.OnValueRemoteUpdate(func(v int) {
		if v == characteristic.ActiveActive {
			press("KEYCODE_WAKEUP")
		} else {
			press("KEYCODE_SLEEP")
		}
	})
	television.ActiveIdentifier.OnValueRemoteUpdate(func(v int) {
		if v == 1 {
			press("KEYCODE_HOME")
		}
	})

	remote := characteristic.NewRemoteKey()
	television.AddC(remote.C)
	remote.OnValueRemoteUpdate(func(v int) {
		if key, ok := remoteKeys[v]; ok {
			press(key)
		}
	})

	power := characteristic.NewPowerModeSelection()
	television.AddC(power.C)
	power.OnValueRemoteUpdate(func(v int) {
		if v == characteristic.PowerModeSelectionShow {
			press("KEYCODE_INFO") // Butake abre el Centro de control
		}
	})
	// Funciones opcionales que declaran los televisores que sí aparecen en Apple TV Remote.
	currentMedia := characteristic.NewCurrentMediaState()
	currentMedia.SetValue(characteristic.CurrentMediaStateUnknown)
	television.AddC(currentMedia.C)
	targetMedia := characteristic.NewTargetMediaState()
	targetMedia.SetValue(characteristic.TargetMediaStatePlay)
	television.AddC(targetMedia.C)
	targetMedia.OnValueRemoteUpdate(func(int) { press("KEYCODE_MEDIA_PLAY_PAUSE") })
	captions := characteristic.NewClosedCaptions()
	captions.SetValue(characteristic.ClosedCaptionsDisabled)
	television.AddC(captions.C)
	picture := characteristic.NewPictureMode()
	picture.SetValue(characteristic.PictureModeStandard)
	television.AddC(picture.C)
	order := characteristic.NewDisplayOrder()
	order.SetValue([]byte{0x01, 0x04, 0x01, 0x00, 0x00, 0x00}) // TLV8: entrada con identificador 1
	television.AddC(order.C)
	tv.AddS(television.S)

	input := service.NewInputSource()
	identifier := characteristic.NewIdentifier()
	identifier.SetValue(1)
	input.AddC(identifier.C)
	input.ConfiguredName.SetValue("Butake OS")
	input.InputSourceType.SetValue(characteristic.InputSourceTypeHomeScreen)
	input.IsConfigured.SetValue(characteristic.IsConfiguredConfigured)
	input.CurrentVisibilityState.SetValue(characteristic.CurrentVisibilityStateShown)
	targetVisibility := characteristic.NewTargetVisibilityState()
	targetVisibility.SetValue(characteristic.TargetVisibilityStateShown)
	input.AddC(targetVisibility.C)
	deviceType := characteristic.NewInputDeviceType()
	deviceType.SetValue(characteristic.InputDeviceTypeOther)
	input.AddC(deviceType.C)
	television.AddS(input.S)
	tv.AddS(input.S)

	speaker := service.New("113") // TelevisionSpeaker
	mute := characteristic.NewMute()
	speaker.AddC(mute.C)
	mute.OnValueRemoteUpdate(func(bool) { press("KEYCODE_VOLUME_MUTE") })
	speakerActive := characteristic.NewActive()
	speakerActive.SetValue(characteristic.ActiveActive)
	speaker.AddC(speakerActive.C)
	control := characteristic.NewVolumeControlType()
	control.SetValue(characteristic.VolumeControlTypeRelative)
	speaker.AddC(control.C)
	selector := characteristic.NewVolumeSelector()
	speaker.AddC(selector.C)
	selector.OnValueRemoteUpdate(func(v int) {
		if v == characteristic.VolumeSelectorIncrement {
			press("KEYCODE_VOLUME_UP")
		} else {
			press("KEYCODE_VOLUME_DOWN")
		}
	})
	television.AddS(speaker)
	tv.AddS(speaker)

	server, err := hap.NewServer(hap.NewFsStore(filepath.Join(stateDir, "homekit")), tv)
	if err != nil {
		return err
	}
	server.Pin = pin()
	server.Addr = port
	log.Printf("publicando Butake TV (televisor con mando)")
	return server.ListenAndServe(ctx)
}

var remoteKeys = map[int]string{
	characteristic.RemoteKeyRewind:      "KEYCODE_MEDIA_REWIND",
	characteristic.RemoteKeyFastForward: "KEYCODE_MEDIA_FAST_FORWARD",
	characteristic.RemoteKeyNextTrack:   "KEYCODE_MEDIA_NEXT",
	characteristic.RemoteKeyPrevTrack:   "KEYCODE_MEDIA_PREVIOUS",
	characteristic.RemoteKeyArrowUp:     "KEYCODE_DPAD_UP",
	characteristic.RemoteKeyArrowDown:   "KEYCODE_DPAD_DOWN",
	6:                                   "KEYCODE_DPAD_LEFT",
	7:                                   "KEYCODE_DPAD_RIGHT",
	8:                                   "KEYCODE_DPAD_CENTER",
	9:                                   "KEYCODE_BACK",
	characteristic.RemoteKeyExit:        "KEYCODE_HOME",
	characteristic.RemoteKeyPlayPause:   "KEYCODE_MEDIA_PLAY_PAUSE",
	characteristic.RemoteKeyInfo:        "KEYCODE_INFO",
}

// ---- Teclas ----

func press(key string) {
	log.Printf("tecla desde el iPhone: %s", key)
	select {
	case keys <- key:
	default: // si se acumulan, se descartan para no quedar con retraso
	}
}

func sendKeys() {
	for key := range keys {
		if err := exec.Command("/system/bin/input", "keyevent", key).Run(); err != nil {
			log.Printf("tecla %s: %v", key, err)
		}
	}
}
