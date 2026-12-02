package cl.butake.tv.inicio;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.AtomicFile;
import android.view.View;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Perfiles locales por persona: nombre y color, sin fotos ni cuentas. Cada perfil guarda sus favoritos,
 * su orden de apps y su fondo en SharedPreferences con claves "perfil.<id>.<nombre>".
 */
final class Profiles {
    static final String MAIN = "principal";
    /** Colores sobrios, oscurecidos para que la inicial blanca se lea bien. */
    static final int[] COLORS = {0xff3f6aa8, 0xffa8553f, 0xff4c8259, 0xff7f5a9e, 0xffa5832f, 0xff3b8589, 0xff97506b};
    /** Claves que antes eran globales y ahora son de cada perfil. */
    private static final String[] OWN = {"favorites", "unfavorites", "order", "background"};
    private final SharedPreferences prefs;

    Profiles(SharedPreferences prefs) {
        this.prefs = prefs;
        migrate();
    }

    /** Primera vez con perfiles: "Principal" hereda la configuración global de antes, sin borrar nada. */
    private void migrate() {
        if (prefs.contains("perfiles")) return;
        SharedPreferences.Editor editor = prefs.edit();
        for (String name : OWN) {
            String value = prefs.getString(name, null);
            if (value != null) editor.putString("perfil." + MAIN + "." + name, value);
        }
        editor.putString("perfil." + MAIN + ".nombre", "Principal")
            .putInt("perfil." + MAIN + ".color", COLORS[0])
            .putString("perfiles", MAIN)
            .putString("perfil", MAIN)
            .commit();
    }

    List<String> ids() {
        List<String> ids = new ArrayList<>();
        for (String id : prefs.getString("perfiles", MAIN).split(",")) if (!id.isEmpty()) ids.add(id);
        if (ids.isEmpty()) ids.add(MAIN);
        return ids;
    }

    String current() {
        String id = prefs.getString("perfil", MAIN);
        return ids().contains(id) ? id : ids().get(0);
    }

    String key(String name) { return "perfil." + current() + "." + name; }

    String name(String id) { return prefs.getString("perfil." + id + ".nombre", "Perfil"); }

    int color(String id) { return prefs.getInt("perfil." + id + ".color", COLORS[0]); }

    void select(String id) { prefs.edit().putString("perfil", id).apply(); }

    String create(String name) {
        List<String> ids = ids();
        String id = "p" + Long.toString(System.currentTimeMillis(), 36);
        ids.add(id);
        prefs.edit().putString("perfil." + id + ".nombre", name)
            .putInt("perfil." + id + ".color", COLORS[(ids.size() - 1) % COLORS.length])
            .putString("perfiles", String.join(",", ids)).apply();
        return id;
    }

    void rename(String id, String name) { prefs.edit().putString("perfil." + id + ".nombre", name).apply(); }

    void setColor(String id, int color) { prefs.edit().putInt("perfil." + id + ".color", color).apply(); }

    /** Borra el perfil, sus claves y su foto de fondo. "Principal" no se borra: siempre queda uno. */
    void delete(String id, File dir) {
        if (MAIN.equals(id)) return;
        List<String> ids = ids();
        ids.remove(id);
        SharedPreferences.Editor editor = prefs.edit();
        String prefix = "perfil." + id + ".";
        for (Map.Entry<String, ?> item : prefs.getAll().entrySet()) {
            if (item.getKey().startsWith(prefix)) editor.remove(item.getKey());
        }
        editor.putString("perfiles", String.join(",", ids));
        if (id.equals(prefs.getString("perfil", MAIN))) editor.putString("perfil", MAIN);
        editor.apply();
        backgroundFile(dir, id).delete();
        originalFile(dir, id).delete();
        new Gallery(dir, prefs, id).deleteAll();
    }

    /** Foto completa (sin recortar) del fondo propio: permite volver a encuadrarla en la TV. */
    static File originalFile(File dir, String id) {
        return new File(dir, MAIN.equals(id) ? "background-original.jpg" : "background-original-" + id + ".jpg");
    }

    /** La foto de "Principal" sigue en background.jpg, donde estaba antes de los perfiles. */
    static AtomicFile backgroundFile(File dir, String id) {
        return new AtomicFile(new File(dir, MAIN.equals(id) ? "background.jpg" : "background-" + id + ".jpg"));
    }

    static String initial(String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) return "?";
        return trimmed.substring(0, trimmed.offsetByCodePoints(0, 1)).toUpperCase(Locale.getDefault());
    }

    /** Círculo de color con la inicial. Al enfocarse el padre, lleva un anillo blanco. */
    static final class Avatar extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint letter = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private String initial = "";
        private boolean ringAlways;

        Avatar(Context context) {
            super(context);
            letter.setColor(Theme.TEXT_PRIMARY);
            letter.setTextAlign(Paint.Align.CENTER);
            letter.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            ring.setStyle(Paint.Style.STROKE);
            ring.setColor(Theme.TEXT_PRIMARY);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void bind(String name, int color) {
            initial = initial(name);
            fill.setColor(color);
            invalidate();
        }

        /** Marca permanente (perfil en uso en el selector). */
        void setRing(boolean value) { ringAlways = value; invalidate(); }

        @Override protected void onDraw(Canvas canvas) {
            float size = Math.min(getWidth(), getHeight());
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            View parent = getParent() instanceof View ? (View) getParent() : null;
            boolean focused = parent != null && (parent.isFocused() || parent.isHovered()) || isFocused();
            float stroke = Math.max(2, size * .06f);
            float radius = size / 2f - (ringAlways || focused ? stroke * 1.6f : 0);
            canvas.drawCircle(cx, cy, radius, fill);
            if (ringAlways || focused) {
                ring.setStrokeWidth(stroke);
                canvas.drawCircle(cx, cy, size / 2f - stroke / 2f, ring);
            }
            letter.setTextSize(radius * 1.05f);
            canvas.drawText(initial, cx, cy - (letter.descent() + letter.ascent()) / 2f, letter);
        }
    }
}
