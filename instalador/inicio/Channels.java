package cl.butake.tv.inicio;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.tv.TvContract;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Filas de contenido de las apps, desde el proveedor de canales de Android TV: "Seguir viendo"
 * (Watch Next) y una fila por cada canal de vista previa visible. Sin permiso o sin datos, no hay filas.
 */
final class Channels {
    static final int MAX_ITEMS = 15;

    static final class Program {
        final long id;
        final String pkg, title, source, intentUri;
        final Uri image;

        Program(long id, String pkg, String title, String source, String intentUri, Uri image) {
            this.id = id; this.pkg = pkg; this.title = title; this.source = source;
            this.intentUri = intentUri; this.image = image;
        }

        /** Intent del programa; si no trae uno válido, abre la app de origen. */
        Intent intent(PackageManager pm) {
            Intent intent = null;
            if (intentUri != null && !intentUri.isEmpty()) {
                try { intent = Intent.parseUri(intentUri, Intent.URI_INTENT_SCHEME); }
                catch (java.net.URISyntaxException | RuntimeException invalid) { intent = null; }
            }
            if (intent != null) intent.setSelector(null);
            if (intent == null) intent = pm.getLeanbackLaunchIntentForPackage(pkg);
            if (intent == null) intent = pm.getLaunchIntentForPackage(pkg);
            if (intent != null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            return intent;
        }

        String signature() { return id + "|" + title + "|" + image; }
    }

    static final class Row {
        final String key, title;
        final List<Program> items;
        Row(String key, String title, List<Program> items) { this.key = key; this.title = title; this.items = items; }
    }

    /** Se llama en un hilo de fondo. Cualquier error del proveedor (permiso, columnas, proveedor ausente) da filas vacías. */
    static List<Row> load(Context context) {
        List<Row> rows = new ArrayList<>();
        ContentResolver resolver = context.getContentResolver();
        PackageManager pm = context.getPackageManager();
        Map<String, String> labels = new HashMap<>();
        try {
            List<Program> next = watchNext(resolver, pm, labels);
            if (!next.isEmpty()) rows.add(new Row("seguir", "Seguir viendo", next));
        } catch (SecurityException | IllegalArgumentException | IllegalStateException | UnsupportedOperationException denied) {
            // Sin acceso a "Seguir viendo": la fila no aparece.
        }
        try {
            rows.addAll(previewChannels(resolver, pm, labels));
        } catch (SecurityException | IllegalArgumentException | IllegalStateException | UnsupportedOperationException denied) {
            // Sin acceso a los canales: las filas no aparecen.
        }
        return rows;
    }

    private static List<Program> watchNext(ContentResolver resolver, PackageManager pm, Map<String, String> labels) {
        List<Program> items = new ArrayList<>();
        String[] columns = {
            TvContract.WatchNextPrograms._ID,
            TvContract.WatchNextPrograms.COLUMN_PACKAGE_NAME,
            TvContract.WatchNextPrograms.COLUMN_TITLE,
            TvContract.WatchNextPrograms.COLUMN_EPISODE_TITLE,
            TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI,
            TvContract.WatchNextPrograms.COLUMN_THUMBNAIL_URI,
            TvContract.WatchNextPrograms.COLUMN_INTENT_URI,
            TvContract.WatchNextPrograms.COLUMN_BROWSABLE,
            TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
        };
        // El proveedor rechaza selección y orden a quien no tiene ACCESS_ALL_EPG_DATA: se filtra y ordena aquí.
        List<long[]> order = new ArrayList<>();
        List<Program> all = new ArrayList<>();
        try (Cursor cursor = resolver.query(TvContract.WatchNextPrograms.CONTENT_URI, columns, null, null, null)) {
            if (cursor == null) return items;
            while (cursor.moveToNext() && all.size() < 200) {
                if (!cursor.isNull(7) && cursor.getInt(7) == 0) continue;
                Program program = program(cursor, pm, labels);
                if (program == null) continue;
                order.add(new long[]{cursor.isNull(8) ? 0 : cursor.getLong(8), all.size()});
                all.add(program);
            }
        }
        order.sort((a, b) -> Long.compare(b[0], a[0]));
        for (long[] entry : order) {
            if (items.size() >= MAX_ITEMS) break;
            items.add(all.get((int) entry[1]));
        }
        return items;
    }

    private static List<Row> previewChannels(ContentResolver resolver, PackageManager pm, Map<String, String> labels) {
        List<Row> rows = new ArrayList<>();
        String[] columns = {
            TvContract.Channels._ID,
            TvContract.Channels.COLUMN_PACKAGE_NAME,
            TvContract.Channels.COLUMN_DISPLAY_NAME,
            TvContract.Channels.COLUMN_BROWSABLE,
            TvContract.Channels.COLUMN_TYPE,
        };
        List<long[]> ids = new ArrayList<>();
        List<String[]> names = new ArrayList<>();
        try (Cursor cursor = resolver.query(TvContract.Channels.CONTENT_URI, columns, null, null, null)) {
            if (cursor == null) return rows;
            while (cursor.moveToNext()) {
                if (!TvContract.Channels.TYPE_PREVIEW.equals(cursor.getString(4))) continue;
                if (!cursor.isNull(3) && cursor.getInt(3) == 0) continue;
                ids.add(new long[]{cursor.getLong(0)});
                names.add(new String[]{cursor.getString(1), cursor.getString(2)});
            }
        }
        String[] programColumns = {
            TvContract.PreviewPrograms._ID,
            TvContract.PreviewPrograms.COLUMN_PACKAGE_NAME,
            TvContract.PreviewPrograms.COLUMN_TITLE,
            TvContract.PreviewPrograms.COLUMN_EPISODE_TITLE,
            TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI,
            TvContract.PreviewPrograms.COLUMN_THUMBNAIL_URI,
            TvContract.PreviewPrograms.COLUMN_INTENT_URI,
            TvContract.PreviewPrograms.COLUMN_BROWSABLE,
            TvContract.PreviewPrograms.COLUMN_WEIGHT,
        };
        for (int i = 0; i < ids.size(); i++) {
            long channel = ids.get(i)[0];
            String pkg = names.get(i)[0], display = names.get(i)[1];
            List<Program> items = new ArrayList<>();
            List<long[]> order = new ArrayList<>();
            List<Program> all = new ArrayList<>();
            try (Cursor cursor = resolver.query(TvContract.buildPreviewProgramsUriForChannel(channel), programColumns,
                    null, null, null)) {
                if (cursor == null) continue;
                while (cursor.moveToNext() && all.size() < 200) {
                    if (!cursor.isNull(7) && cursor.getInt(7) == 0) continue;
                    Program program = program(cursor, pm, labels);
                    if (program == null) continue;
                    order.add(new long[]{cursor.isNull(8) ? 0 : cursor.getLong(8), all.size()});
                    all.add(program);
                }
            } catch (SecurityException | IllegalArgumentException | IllegalStateException denied) {
                continue;
            }
            // Mayor peso primero; a igual peso, el orden del proveedor (el sort es estable).
            order.sort((a, b) -> Long.compare(b[0], a[0]));
            for (long[] entry : order) {
                if (items.size() >= MAX_ITEMS) break;
                items.add(all.get((int) entry[1]));
            }
            if (items.isEmpty()) continue;
            String app = label(pm, pkg, labels);
            String title = display == null || display.trim().isEmpty() || display.equalsIgnoreCase(app)
                ? app : app + "  ·  " + display.trim();
            rows.add(new Row("canal:" + channel, title, items));
        }
        return rows;
    }

    /** Cursor con columnas: id, paquete, título, episodio, póster, miniatura, intent, visible. */
    private static Program program(Cursor cursor, PackageManager pm, Map<String, String> labels) {
        String pkg = cursor.getString(1);
        String title = cursor.getString(2);
        String episode = cursor.getString(3);
        if ((title == null || title.trim().isEmpty()) && episode != null) title = episode;
        if (pkg == null || title == null || title.trim().isEmpty()) return null;
        String poster = cursor.getString(5) != null ? cursor.getString(5) : cursor.getString(4);
        return new Program(cursor.getLong(0), pkg, title.trim(), label(pm, pkg, labels), cursor.getString(6),
            poster == null || poster.isEmpty() ? null : Uri.parse(poster));
    }

    private static String label(PackageManager pm, String pkg, Map<String, String> labels) {
        String cached = labels.get(pkg);
        if (cached != null) return cached;
        String value = pkg;
        try { value = pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString(); }
        catch (PackageManager.NameNotFoundException missing) { /* Queda el nombre del paquete. */ }
        labels.put(pkg, value);
        return value;
    }

    static String signature(List<Row> rows) {
        StringBuilder value = new StringBuilder();
        for (Row row : rows) {
            value.append(row.key).append('#').append(row.title).append('{');
            for (Program program : row.items) value.append(program.signature()).append(';');
            value.append('}');
        }
        return value.toString();
    }

    /** Carga de imágenes por URI en hilos de fondo, reducidas al ancho de la tarjeta y guardadas en memoria. */
    static final class Images {
        private final Context context;
        private final ExecutorService pool = Executors.newFixedThreadPool(2);
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Map<String, List<Consumer<Bitmap>>> pending = new HashMap<>();
        private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
            @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
        };

        Images(Context context) { this.context = context.getApplicationContext(); }

        Bitmap cached(Uri uri) { return uri == null ? null : cache.get(uri.toString()); }

        /** Entrega el bitmap en el hilo principal; nunca llama si falla. */
        void load(Uri uri, int width, Consumer<Bitmap> done) {
            if (uri == null) return;
            String key = uri.toString();
            Bitmap hit = cache.get(key);
            if (hit != null) { done.accept(hit); return; }
            List<Consumer<Bitmap>> waiting = pending.get(key);
            if (waiting != null) { waiting.add(done); return; }
            waiting = new ArrayList<>();
            waiting.add(done);
            pending.put(key, waiting);
            pool.execute(() -> {
                Bitmap bitmap = null;
                try { bitmap = decode(uri, width); }
                catch (IOException | RuntimeException | OutOfMemoryError failed) { bitmap = null; }
                Bitmap result = bitmap;
                main.post(() -> {
                    List<Consumer<Bitmap>> callbacks = pending.remove(key);
                    if (result == null || callbacks == null) return;
                    cache.put(key, result);
                    for (Consumer<Bitmap> callback : callbacks) callback.accept(result);
                });
            });
        }

        void close() {
            pool.shutdownNow();
            main.removeCallbacksAndMessages(null);
        }

        private Bitmap decode(Uri uri, int width) throws IOException {
            byte[] data = read(uri);
            if (data == null) return null;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            if (bounds.outWidth <= 0) return null;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 1;
            while (bounds.outWidth / (options.inSampleSize * 2) >= width) options.inSampleSize *= 2;
            Bitmap decoded = BitmapFactory.decodeByteArray(data, 0, data.length, options);
            if (decoded == null || decoded.getWidth() <= width) return decoded;
            int height = Math.max(1, decoded.getHeight() * width / decoded.getWidth());
            Bitmap scaled = Bitmap.createScaledBitmap(decoded, width, height, true);
            if (scaled != decoded) decoded.recycle();
            return scaled;
        }

        private byte[] read(Uri uri) throws IOException {
            String scheme = uri.getScheme();
            InputStream input;
            HttpURLConnection connection = null;
            if ("http".equals(scheme) || "https".equals(scheme)) {
                connection = (HttpURLConnection) new URL(uri.toString()).openConnection();
                connection.setConnectTimeout(8000);
                connection.setReadTimeout(10000);
                connection.setInstanceFollowRedirects(true);
                if (connection.getResponseCode() / 100 != 2) { connection.disconnect(); return null; }
                input = connection.getInputStream();
            } else {
                input = context.getContentResolver().openInputStream(uri);
            }
            if (input == null) return null;
            try (InputStream stream = input) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[16 * 1024];
                int count, total = 0;
                while ((count = stream.read(buffer)) > 0) {
                    total += count;
                    // Una imagen de más de 12 MB no es un póster: se descarta.
                    if (total > 12 * 1024 * 1024) return null;
                    output.write(buffer, 0, count);
                }
                return output.toByteArray();
            } finally {
                if (connection != null) connection.disconnect();
            }
        }
    }
}
