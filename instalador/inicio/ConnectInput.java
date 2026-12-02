package cl.butake.tv.inicio;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.hardware.input.InputManager;
import android.os.Bundle;
import android.view.InputDevice;

/**
 * El asistente de configuración pide "conectar un mando" (CONNECT_INPUT) y Android TV se queda en
 * "Buscando accesorios" aunque ya haya mouse o teclado. Si hay alguno conectado, el paso se da por cumplido;
 * si no, se abre la búsqueda normal de mandos Bluetooth de Ajustes.
 */
public final class ConnectInput extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (hasMouseOrKeyboard()) {
            setResult(RESULT_OK);
            finish();
            return;
        }
        try {
            startActivity(new Intent(getIntent())
                .setComponent(new ComponentName("com.android.tv.settings",
                    "com.android.tv.settings.accessories.AddAccessoryActivity"))
                .addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT));
        } catch (RuntimeException unavailable) {
            setResult(RESULT_OK);
        }
        finish();
    }

    private boolean hasMouseOrKeyboard() {
        InputManager input = getSystemService(InputManager.class);
        if (input == null) return false;
        for (int id : input.getInputDeviceIds()) {
            InputDevice device = input.getInputDevice(id);
            if (device == null || device.isVirtual()) continue;
            if (device.supportsSource(InputDevice.SOURCE_MOUSE)
                    || device.supportsSource(InputDevice.SOURCE_TOUCHPAD)
                    || device.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC) return true;
        }
        return false;
    }
}
