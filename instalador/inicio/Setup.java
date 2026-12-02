package cl.butake.tv.inicio;

import android.accounts.AccountManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.provider.Settings;

/**
 * Estado de los pasos de "Prepara tu Butake OS": red, cuenta de Google, registro del equipo y Google Play.
 * Solo lee estado; no cambia nada del sistema. Sus preferencias viven aparte ("bienvenida") para poder
 * reiniciar la guía sin tocar perfiles ni el resto de Butake Inicio.
 */
final class Setup {
    static final String PREFS = "bienvenida";
    static final String GOOGLE = "com.google";
    static final String PLAY_STORE = "com.android.vending";
    static final String UNCERTIFIED = "https://www.google.com/android/uncertified";

    enum State { DONE, PENDING, UNKNOWN }

    private Setup() {}

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Red: DONE con internet comprobado; UNKNOWN si hay red pero Android aún no confirma internet. */
    static State network(Context context) {
        try {
            ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
            Network active = manager == null ? null : manager.getActiveNetwork();
            NetworkCapabilities caps = active == null ? null : manager.getNetworkCapabilities(active);
            if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return State.PENDING;
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ? State.DONE : State.UNKNOWN;
        } catch (RuntimeException unavailable) {
            return State.UNKNOWN;
        }
    }

    /** Ethernet o Wi-Fi, para el detalle del paso. */
    static String networkKind(Context context) {
        try {
            ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
            NetworkCapabilities caps = manager.getNetworkCapabilities(manager.getActiveNetwork());
            if (caps == null) return "";
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "Ethernet";
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "Wi-Fi";
        } catch (RuntimeException unavailable) { /* Sin detalle. */ }
        return "";
    }

    /**
     * Cuenta de Google. Android solo deja ver cuentas ajenas con GET_ACCOUNTS_PRIVILEGED (app privilegiada,
     * debe estar en la lista privapp de la imagen). Sin ese permiso no se puede saber: UNKNOWN.
     */
    static State account(Context context) {
        if (context.checkSelfPermission("android.permission.GET_ACCOUNTS_PRIVILEGED") != PackageManager.PERMISSION_GRANTED) {
            return State.UNKNOWN;
        }
        try {
            return AccountManager.get(context).getAccountsByType(GOOGLE).length > 0 ? State.DONE : State.PENDING;
        } catch (RuntimeException unavailable) {
            return State.UNKNOWN;
        }
    }

    /** Agregar cuenta de Google, de preferencia con la pantalla de Ajustes de TV. */
    static Intent addAccount(Context context) {
        Intent intent = new Intent(Settings.ACTION_ADD_ACCOUNT)
            .putExtra("account_types", new String[]{GOOGLE})
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Intent tv = new Intent(intent).setPackage("com.android.tv.settings");
        return tv.resolveActivity(context.getPackageManager()) != null ? tv : intent;
    }

    /**
     * GSF ID en decimal, el que pide Google para registrar equipos con Android propio. En Android 16 el
     * proveedor com.google.android.gsf.gservices lo sirve Google Play Services (por eso va en &lt;queries&gt;).
     */
    static String gsfId(Context context) {
        // Butake OS (servicio butake-gsf) lo lee de Google Play Services apenas el equipo se reporta a Google, sin
        // cuenta. Sin esto el ID solo es visible después de iniciar sesión, y el registro debe ir antes.
        String system = systemProperty("debug.butake.gsf");
        if (system.matches("[0-9]{5,20}")) return system;
        try (android.database.Cursor cursor = context.getContentResolver().query(
                Uri.parse("content://com.google.android.gsf.gservices"), null, null, new String[]{"android_id"}, null)) {
            if (cursor != null && cursor.moveToFirst() && cursor.getColumnCount() >= 2) {
                String value = cursor.getString(1);
                if (value != null && !value.isEmpty() && !"0".equals(value)) {
                    // Por si alguna versión lo entrega en hexadecimal: Google lo pide en decimal.
                    if (!value.matches("[0-9]+") && value.matches("[0-9a-fA-F]{1,16}")) {
                        value = Long.toUnsignedString(Long.parseUnsignedLong(value, 16));
                    }
                    return value;
                }
            }
        } catch (RuntimeException unavailable) { /* Sin Google Play Services o sin permiso. */ }
        return "";
    }

    static String systemProperty(String name) {
        try {
            Object value = Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, name);
            return value == null ? "" : value.toString().trim();
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return "";
        }
    }

    /** El último GSF ID leído: no cambia mientras no se borren los datos de Google, y leerlo puede tardar. */
    static String cachedGsfId(Context context) {
        return prefs(context).getString("gsf", "");
    }

    /**
     * Busca el GSF ID fuera del hilo principal y lo recuerda. Google Play Services solo entrega el ID por su
     * proveedor a apps que aprueba; si no, Butake (app privilegiada con DUMP) lo lee del volcado del proveedor,
     * lo mismo que muestra "dumpsys activity provider com.google.android.gms.gservices" (en hexadecimal).
     */
    static void resolveGsfId(Context context, java.util.function.Consumer<String> done) {
        Context app = context.getApplicationContext();
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        new Thread(() -> {
            String id = gsfId(app);
            if (id.isEmpty()) id = gsfIdFromDump(app);
            if (!id.isEmpty()) prefs(app).edit().putString("gsf", id).apply();
            else id = cachedGsfId(app);
            String result = id;
            main.post(() -> done.accept(result));
        }, "butake-gsf").start();
    }

    static String gsfIdFromDump(Context context) {
        if (context.checkSelfPermission("android.permission.DUMP") != PackageManager.PERMISSION_GRANTED) return "";
        android.os.ParcelFileDescriptor[] pipe = null;
        try {
            android.os.IBinder activity = (android.os.IBinder) Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class).invoke(null, "activity");
            if (activity == null) return "";
            pipe = android.os.ParcelFileDescriptor.createPipe();
            android.os.ParcelFileDescriptor writer = pipe[1];
            Thread dumper = new Thread(() -> {
                try {
                    activity.dump(writer.getFileDescriptor(), new String[]{"provider", "com.google.android.gms.gservices"});
                } catch (Exception ignored) {
                    // Sin volcado: se devuelve vacío.
                } finally {
                    try { writer.close(); } catch (java.io.IOException ignored) { }
                }
            }, "butake-gsf-dump");
            dumper.start();
            java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(
                new android.os.ParcelFileDescriptor.AutoCloseInputStream(pipe[0])));
            pipe[0] = null;
            long deadline = android.os.SystemClock.uptimeMillis() + 5000;
            String line;
            try {
                while ((line = reader.readLine()) != null && android.os.SystemClock.uptimeMillis() < deadline) {
                    java.util.regex.Matcher match = java.util.regex.Pattern.compile("AndroidId:\\s*([0-9a-fA-F]{1,16})").matcher(line);
                    if (match.find()) return decimal(match.group(1));
                }
            } finally {
                reader.close();
            }
        } catch (Exception unavailable) {
            // Sin acceso directo al servicio: se prueba con el comando dumpsys.
        } finally {
            if (pipe != null && pipe[0] != null) try { pipe[0].close(); } catch (java.io.IOException ignored) { }
        }
        return gsfIdFromCommand();
    }

    private static String gsfIdFromCommand() {
        Process process = null;
        try {
            process = new ProcessBuilder("/system/bin/dumpsys", "activity", "provider", "com.google.android.gms.gservices")
                .redirectErrorStream(true).start();
            java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(process.getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                java.util.regex.Matcher match = java.util.regex.Pattern.compile("AndroidId:\\s*([0-9a-fA-F]{1,16})").matcher(line);
                if (match.find()) return decimal(match.group(1));
            }
        } catch (Exception unavailable) {
            // Sin dumpsys o sin permiso.
        } finally {
            if (process != null) process.destroy();
        }
        return "";
    }

    private static String decimal(String hex) {
        long value = Long.parseUnsignedLong(hex, 16);
        return value == 0 ? "" : Long.toUnsignedString(value);
    }

    static boolean playInstalled(Context context) {
        try {
            context.getPackageManager().getPackageInfo(PLAY_STORE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException missing) {
            return false;
        }
    }

    /** El registro no se puede comprobar desde el equipo: lo marca la persona con "Ya lo registré". */
    static boolean registered(Context context) {
        return prefs(context).getBoolean("registrado", false);
    }

    /**
     * Espera después de registrar el GSF ID y antes de iniciar sesión. Si la cuenta entra antes de que Google aplique el
     * registro, su servidor de cuentas rechaza a Google Play (INVALID_SCOPE) y guarda ese rechazo; por eso el orden es
     * red, registro, espera, cuenta y Play.
     */
    static final long ESPERA_MS = 30L * 60 * 1000;

    static void markRegistered(Context context) {
        prefs(context).edit().putBoolean("registrado", true).putLong("registrado_en", System.currentTimeMillis()).apply();
    }

    /** Milisegundos que faltan para poder iniciar sesión (0 si ya se puede). */
    static long waitLeft(Context context) {
        if (!registered(context)) return ESPERA_MS;
        long since = prefs(context).getLong("registrado_en", 0);
        if (since <= 0) return 0;
        long left = since + ESPERA_MS - System.currentTimeMillis();
        return left > ESPERA_MS ? 0 : Math.max(0, left); // reloj cambiado hacia atrás: no se bloquea para siempre
    }

    /** La cuenta se agrega recién con el equipo registrado y la espera cumplida (o si ya estaba). */
    static boolean accountAllowed(Context context) {
        return account(context) == State.DONE || (registered(context) && waitLeft(context) == 0);
    }

    static boolean complete(Context context) {
        return network(context) == State.DONE && account(context) != State.PENDING
            && registered(context) && playInstalled(context);
    }

    /** Se muestra sola solo hasta que se completa o se descarta; después, desde Sistema. */
    static boolean shouldOffer(Context context) {
        SharedPreferences prefs = prefs(context);
        if (prefs.getBoolean("cerrada", false)) return false;
        if (complete(context)) {
            prefs.edit().putBoolean("cerrada", true).apply();
            return false;
        }
        return true;
    }

    /** Dígitos agrupados de a cuatro, solo para leerlos en la TV (Google acepta el número sin espacios). */
    static String grouped(String id) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < id.length(); i++) {
            if (i > 0 && i % 4 == 0) out.append(' ');
            out.append(id.charAt(i));
        }
        return out.toString();
    }
}
