package cl.butake.tv.inicio;

import android.content.SharedPreferences;
import android.graphics.RectF;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Galería de fondos de un perfil: hasta MAX fotos subidas (desde el teléfono o los archivos de la TV), cada una con su
 * foto completa, su recorte 16:9 y su encuadre. Una está en uso; la rotación pasa a la siguiente cada cierto tiempo.
 *
 * Archivos: files/fondos/<perfil>/<id>.jpg (completa) y <id>-tv.jpg (recorte). Datos en las preferencias de
 * apariencia con el prefijo del perfil: galeria (ids, más nueva primero), galeria.<id> (encuadre), foto_en_uso,
 * rotacion (off, hora, dia) y rotada_en.
 */
final class Gallery {
    static final int MAX = 12;
    static final String OFF = "off", HOUR = "hora", DAY = "dia";

    private final File dir;
    private final SharedPreferences prefs;
    private final String prefix;

    Gallery(File filesDir, SharedPreferences prefs, String owner) {
        this.dir = new File(new File(filesDir, "fondos"), owner);
        this.prefs = prefs;
        this.prefix = "perfil." + owner + ".";
    }

    List<String> ids() {
        List<String> ids = new ArrayList<>();
        for (String id : prefs.getString(prefix + "galeria", "").split(",")) {
            if (!id.isEmpty() && original(id).isFile()) ids.add(id);
        }
        return ids;
    }

    File original(String id) { return new File(dir, id + ".jpg"); }
    File crop(String id) { return new File(dir, id + "-tv.jpg"); }

    File newOriginal(String id) {
        dir.mkdirs();
        return original(id);
    }

    static String newId() { return "f" + Long.toString(System.currentTimeMillis(), 36); }

    RectF frame(String id) {
        String[] parts = prefs.getString(prefix + "galeria." + id, "").split(",");
        if (parts.length != 4) return null;
        try {
            return new RectF(Float.parseFloat(parts[0]), Float.parseFloat(parts[1]),
                Float.parseFloat(parts[2]), Float.parseFloat(parts[3]));
        } catch (NumberFormatException bad) {
            return null;
        }
    }

    String current() { return prefs.getString(prefix + "foto_en_uso", ""); }

    String rotation() { return prefs.getString(prefix + "rotacion", OFF); }

    long rotatedAt() { return prefs.getLong(prefix + "rotada_en", 0); }

    void setRotation(String value) {
        prefs.edit().putString(prefix + "rotacion", value).putLong(prefix + "rotada_en", System.currentTimeMillis()).apply();
    }

    static long interval(String rotation) {
        return HOUR.equals(rotation) ? 60L * 60 * 1000 : DAY.equals(rotation) ? 24L * 60 * 60 * 1000 : 0;
    }

    /** Agrega (o actualiza) una foto con su encuadre, la deja en uso y borra las más viejas sobre el máximo. */
    void put(String id, RectF frame) {
        List<String> ids = ids();
        ids.remove(id);
        ids.add(0, id);
        while (ids.size() > MAX) {
            String old = ids.remove(ids.size() - 1);
            original(old).delete();
            crop(old).delete();
        }
        prefs.edit().putString(prefix + "galeria", String.join(",", ids))
            .putString(prefix + "galeria." + id, frame.left + "," + frame.top + "," + frame.right + "," + frame.bottom)
            .putString(prefix + "foto_en_uso", id)
            .putLong(prefix + "rotada_en", System.currentTimeMillis())
            .apply();
    }

    void use(String id) {
        prefs.edit().putString(prefix + "foto_en_uso", id).putLong(prefix + "rotada_en", System.currentTimeMillis()).apply();
    }

    void remove(String id) {
        List<String> ids = ids();
        ids.remove(id);
        original(id).delete();
        crop(id).delete();
        SharedPreferences.Editor editor = prefs.edit().putString(prefix + "galeria", String.join(",", ids))
            .remove(prefix + "galeria." + id);
        if (id.equals(current())) editor.putString(prefix + "foto_en_uso", ids.isEmpty() ? "" : ids.get(0));
        editor.apply();
    }

    /** La foto que sigue a la que está en uso (en orden de la galería, dando la vuelta). */
    String next() {
        List<String> ids = ids();
        if (ids.size() < 2) return null;
        int at = ids.indexOf(current());
        return ids.get((at + 1) % ids.size());
    }

    void deleteAll() {
        File[] files = dir.listFiles();
        if (files != null) for (File file : files) file.delete();
        dir.delete();
    }
}
