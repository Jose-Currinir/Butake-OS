package cl.butake.tv.inicio;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;

/**
 * Actualizaciones de Butake OS por internet (la parte de Inicio). Una vez al día lee manifest.json y su firma
 * (manifest.sig, RSA-SHA256 con la llave de Butake OS: el certificado público va en assets/ota-cert.pem), y si hay
 * una versión mayor que la instalada descarga system.efs a files/ota, retomando si se corta, y verifica su SHA-256.
 * Al terminar deja "listo": el servicio butake-ota (root) la copia a la otra ranura y escribe "preparado".
 * Nada se instala sin firma válida: un servidor intervenido no puede entregar un sistema propio.
 */
final class Updater {
    interface Listener { void changed(); }

    static final long INTERVALO_MS = 24L * 60 * 60 * 1000;

    private final Context context;
    private final SharedPreferences prefs;
    final File dir;
    private volatile boolean running;
    volatile int progress = -1;
    volatile String error = "";

    Updater(Context context, SharedPreferences prefs) {
        this.context = context;
        this.prefs = prefs;
        this.dir = new File(context.getFilesDir(), "ota");
    }

    /** OTA_URL de /system/etc/butake-ota.conf; debug.butake.ota_url la reemplaza para pruebas. */
    String url() {
        String override = Setup.systemProperty("debug.butake.ota_url");
        if (override.startsWith("http")) return override.endsWith("/") ? override : override + "/";
        try (BufferedReader reader = new BufferedReader(new FileReader("/system/etc/butake-ota.conf"))) {
            for (String line; (line = reader.readLine()) != null; ) {
                if (line.startsWith("OTA_URL=")) {
                    String value = line.substring(8).trim();
                    if (value.startsWith("http")) return value.endsWith("/") ? value : value + "/";
                }
            }
        } catch (IOException missing) { /* Sin configuración: sin actualizaciones. */ }
        return "";
    }

    /** Número de la imagen instalada: el de la huella (…/2026120214:user/…), que cambia en cada firma. */
    static long installedCode() {
        try {
            String[] parts = Build.FINGERPRINT.split("/");
            return Long.parseLong(parts[4].split(":")[0]);
        } catch (RuntimeException unknown) {
            return 0;
        }
    }

    boolean running() { return running; }
    String prepared() { return read(new File(dir, "preparado")); }
    boolean downloaded() { return new File(dir, "listo").isFile(); }
    long lastCheck() { return prefs.getLong("ota_revisado", 0); }
    String available() { return prefs.getString("ota_disponible", ""); }

    /** Pide reiniciar a la ranura preparada (lo hace el servicio butake-ota, que es root). */
    void restart() throws IOException {
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, "reiniciar"))) { out.write('1'); }
    }

    /** Si la versión nueva no arrancó (GRUB volvió a la anterior): se avisa una vez y se descarta esa versión. */
    String takeFailure() {
        File fallo = new File(dir, "fallo");
        if (!fallo.isFile()) return null;
        String version = prefs.getString("ota_disponible", "");
        prefs.edit().putString("ota_descartada", version).remove("ota_disponible").apply();
        new File(dir, "preparado").delete();
        fallo.delete();
        return version;
    }

    boolean due() { return !url().isEmpty() && System.currentTimeMillis() - lastCheck() > INTERVALO_MS; }

    /** Revisa y, si hay versión nueva, la descarga. En un hilo propio (la descarga es de ~2,6 GB). */
    void check(Listener listener) {
        if (running || url().isEmpty() || !prepared().isEmpty()) return;
        running = true;
        error = "";
        Thread thread = new Thread(() -> {
            try {
                run(listener);
            } catch (IOException | RuntimeException | java.security.GeneralSecurityException | org.json.JSONException failed) {
                error = failed.getMessage() == null ? failed.getClass().getSimpleName() : failed.getMessage();
            } finally {
                running = false;
                progress = -1;
                prefs.edit().putLong("ota_revisado", System.currentTimeMillis()).apply();
                listener.changed();
            }
        }, "butake-actualizacion");
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    private void run(Listener listener) throws IOException, java.security.GeneralSecurityException, org.json.JSONException {
        String base = url();
        byte[] manifest = fetch(base + "manifest.json", 64 * 1024);
        byte[] signature = android.util.Base64.decode(new String(fetch(base + "manifest.sig", 8 * 1024),
            StandardCharsets.US_ASCII).trim(), android.util.Base64.DEFAULT);
        X509Certificate cert;
        try (InputStream in = context.getAssets().open("ota-cert.pem")) {
            cert = (X509Certificate) CertificateFactory.getInstance("X.509").generateCertificate(in);
        }
        Signature verifier = Signature.getInstance("SHA256withRSA");
        verifier.initVerify(cert.getPublicKey());
        verifier.update(manifest);
        if (!verifier.verify(signature)) throw new SecurityException("La firma de la actualización no es válida");
        JSONObject info = new JSONObject(new String(manifest, StandardCharsets.UTF_8));
        if (!"butake-tv-hp-x86_64".equals(info.optString("product"))) throw new SecurityException("Producto distinto");
        long code = info.getLong("version_code");
        String version = info.optString("version", String.valueOf(code));
        if (code <= installedCode() || version.equals(prefs.getString("ota_descartada", ""))) {
            prefs.edit().remove("ota_disponible").apply();
            return; // al día
        }
        prefs.edit().putString("ota_disponible", version).apply();
        listener.changed();
        dir.mkdirs();
        String expected = info.getString("system_sha256");
        long size = info.getLong("system_size");
        File part = new File(dir, "system.efs.part");
        if (part.length() > size) part.delete();
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[1 << 20];
        if (part.length() > 0) {
            try (InputStream in = new FileInputStream(part)) {
                for (int read; (read = in.read(buffer)) > 0; ) sha.update(buffer, 0, read);
            }
        }
        long have = part.length();
        if (have < size) {
            HttpURLConnection connection = open(base + "system.efs");
            if (have > 0) connection.setRequestProperty("Range", "bytes=" + have + "-");
            int status = connection.getResponseCode();
            if (status == 200 && have > 0) { // el servidor no retoma: se empieza de nuevo
                part.delete();
                sha.reset();
                have = 0;
            } else if (status != 200 && status != 206) {
                throw new IOException("Servidor: " + status);
            }
            try (InputStream in = connection.getInputStream(); FileOutputStream out = new FileOutputStream(part, have > 0)) {
                long lastReport = 0;
                for (int read; (read = in.read(buffer)) > 0; ) {
                    out.write(buffer, 0, read);
                    sha.update(buffer, 0, read);
                    have += read;
                    progress = (int) (have * 100 / size);
                    if (have - lastReport > 50L * 1024 * 1024) { lastReport = have; listener.changed(); }
                }
            } finally {
                connection.disconnect();
            }
        }
        if (have != size) throw new IOException("Descarga incompleta");
        String got = hex(sha.digest());
        if (!got.equalsIgnoreCase(expected)) {
            part.delete();
            throw new SecurityException("El archivo descargado no coincide (SHA-256)");
        }
        File system = new File(dir, "system.efs");
        if (!part.renameTo(system)) throw new IOException("No se pudo guardar");
        try (FileOutputStream out = new FileOutputStream(new File(dir, "manifest.json"))) { out.write(manifest); }
        try (FileOutputStream out = new FileOutputStream(new File(dir, "listo"))) { out.write('1'); }
        // El servicio root lee estos archivos desde la carpeta de Inicio.
        dir.setExecutable(true, false);
        system.setReadable(true, false);
        new File(dir, "manifest.json").setReadable(true, false);
    }

    private static HttpURLConnection open(String address) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(15_000);
        connection.setReadTimeout(60_000);
        connection.setRequestProperty("User-Agent", "ButakeOS-Inicio");
        return connection;
    }

    private static byte[] fetch(String address, int limit) throws IOException {
        HttpURLConnection connection = open(address);
        try {
            if (connection.getResponseCode() != 200) throw new IOException("Servidor: " + connection.getResponseCode());
            try (InputStream in = connection.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                for (int read; (read = in.read(buffer)) > 0; ) {
                    out.write(buffer, 0, read);
                    if (out.size() > limit) throw new IOException("Respuesta demasiado grande");
                }
                return out.toByteArray();
            }
        } finally {
            connection.disconnect();
        }
    }

    private static String read(File file) {
        if (!file.isFile()) return "";
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line = reader.readLine();
            return line == null ? "" : line.trim();
        } catch (IOException unreadable) {
            return "";
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder value = new StringBuilder();
        for (byte b : bytes) value.append(String.format("%02x", b));
        return value.toString();
    }
}
