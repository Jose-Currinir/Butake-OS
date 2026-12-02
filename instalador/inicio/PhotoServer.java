package cl.butake.tv.inicio;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Servidor web mínimo para subir el fondo desde el teléfono (iPhone o Android, sin instalar nada).
 *
 * Seguridad:
 * - Solo funciona mientras el panel "Foto desde el teléfono" está abierto en la TV (start/stop).
 * - Cada apertura usa un código nuevo de 16 caracteres aleatorios que va en el QR; sin él responde 404.
 * - Solo atiende direcciones de la red local (privadas, enlace local o el propio equipo).
 * - Solo acepta imágenes JPEG, PNG o WebP de hasta 25 MB; lo recibido queda en la caché de la app.
 */
final class PhotoServer {
    interface Listener {
        /** En un hilo de fondo: la imagen recibida y el encuadre elegido (fracciones 0..1 de la imagen). */
        void received(File image, float x, float y, float w, float h);
    }

    static final int MAX_BYTES = 25 * 1024 * 1024;
    private static final int[] PORTS = {8090, 8091, 8092, 8093, 8094};

    private final File cacheDir;
    private final String page;
    private final Listener listener;
    final String token;
    private volatile ServerSocket socket;
    int port;

    PhotoServer(File cacheDir, String page, Listener listener) {
        this.cacheDir = cacheDir;
        this.page = page;
        this.listener = listener;
        this.token = newToken();
    }

    private static String newToken() {
        String alphabet = "abcdefghjkmnpqrstuvwxyz23456789";
        SecureRandom random = new SecureRandom();
        StringBuilder value = new StringBuilder();
        for (int i = 0; i < 16; i++) value.append(alphabet.charAt(random.nextInt(alphabet.length())));
        return value.toString();
    }

    /** Abre el puerto (el primero libre de la lista). Devuelve false si no se pudo. */
    boolean start() {
        for (int candidate : PORTS) {
            try {
                ServerSocket server = new ServerSocket();
                server.setReuseAddress(true);
                server.bind(new InetSocketAddress(candidate));
                socket = server;
                port = candidate;
                Thread loop = new Thread(this::accept, "butake-fondo-web");
                loop.setDaemon(true);
                loop.start();
                return true;
            } catch (IOException busy) { /* Siguiente puerto. */ }
        }
        return false;
    }

    void stop() {
        ServerSocket server = socket;
        socket = null;
        if (server != null) try { server.close(); } catch (IOException ignored) { }
    }

    private void accept() {
        while (socket != null) {
            try {
                Socket client = socket.accept();
                Thread worker = new Thread(() -> handle(client), "butake-fondo-cliente");
                worker.setDaemon(true);
                worker.start();
            } catch (IOException closed) {
                return;
            }
        }
    }

    private static boolean local(InetAddress address) {
        return address.isSiteLocalAddress() || address.isLinkLocalAddress() || address.isLoopbackAddress()
            || (address.getAddress().length == 16 && (address.getAddress()[0] & 0xfe) == 0xfc); // IPv6 ULA fc00::/7
    }

    private void handle(Socket client) {
        try (Socket connection = client) {
            connection.setSoTimeout(30_000);
            if (!local(connection.getInetAddress())) return;
            InputStream in = connection.getInputStream();
            OutputStream out = connection.getOutputStream();
            String head = readHead(in);
            if (head == null) return;
            String[] lines = head.split("\r\n");
            String[] request = lines[0].split(" ");
            if (request.length < 2) { reply(out, 400, "text/plain", "Solicitud inválida"); return; }
            Map<String, String> headers = new HashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon > 0) headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT), lines[i].substring(colon + 1).trim());
            }
            String method = request[0];
            String target = request[1];
            String path = target.contains("?") ? target.substring(0, target.indexOf('?')) : target;
            Map<String, String> query = query(target.contains("?") ? target.substring(target.indexOf('?') + 1) : "");
            String base = "/f/" + token;
            if ("GET".equals(method) && (path.equals(base) || path.equals(base + "/"))) {
                reply(out, 200, "text/html; charset=utf-8", page.replace("%TOKEN%", token));
            } else if ("POST".equals(method) && path.equals(base + "/foto")) {
                receive(in, out, headers, query);
            } else if (!samePrefix(path, base)) {
                reply(out, 404, "text/plain; charset=utf-8", "No disponible. Abre otra vez el código QR de la TV.");
            } else {
                reply(out, 404, "text/plain; charset=utf-8", "No encontrado");
            }
        } catch (IOException | RuntimeException ignored) {
            // Conexión cortada o solicitud inválida: nada que hacer.
        }
    }

    /** Comparación de tiempo constante del código (no se adivina por cuánto tarda en responder). */
    private static boolean samePrefix(String path, String base) {
        if (!path.startsWith("/f/")) return false;
        String given = path.length() >= base.length() ? path.substring(0, base.length()) : path;
        return MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), base.getBytes(StandardCharsets.UTF_8));
    }

    private void receive(InputStream in, OutputStream out, Map<String, String> headers, Map<String, String> query)
            throws IOException {
        String type = headers.getOrDefault("content-type", "").toLowerCase(Locale.ROOT);
        if (!(type.startsWith("image/jpeg") || type.startsWith("image/png") || type.startsWith("image/webp"))) {
            reply(out, 415, "application/json", "{\"ok\":false,\"error\":\"Solo fotos JPEG, PNG o WebP\"}");
            return;
        }
        long length;
        try { length = Long.parseLong(headers.getOrDefault("content-length", "-1")); } catch (NumberFormatException bad) { length = -1; }
        if (length <= 0 || length > MAX_BYTES) {
            reply(out, 413, "application/json", "{\"ok\":false,\"error\":\"La foto pesa demasiado (máximo 25 MB)\"}");
            return;
        }
        File file = new File(cacheDir, "fondo-recibido.img");
        try (FileOutputStream output = new FileOutputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            long left = length;
            while (left > 0) {
                int read = in.read(buffer, 0, (int) Math.min(buffer.length, left));
                if (read < 0) throw new IOException("Cortado");
                output.write(buffer, 0, read);
                left -= read;
            }
        }
        float x = fraction(query.get("x"), 0f), y = fraction(query.get("y"), 0f);
        float w = fraction(query.get("w"), 1f), h = fraction(query.get("h"), 1f);
        reply(out, 200, "application/json", "{\"ok\":true}");
        listener.received(file, x, y, w, h);
    }

    private static float fraction(String value, float fallback) {
        try {
            float parsed = Float.parseFloat(value);
            return Float.isNaN(parsed) ? fallback : Math.max(0f, Math.min(1f, parsed));
        } catch (RuntimeException bad) {
            return fallback;
        }
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> values = new HashMap<>();
        for (String pair : raw.split("&")) {
            int equals = pair.indexOf('=');
            if (equals > 0) values.put(pair.substring(0, equals), pair.substring(equals + 1));
        }
        return values;
    }

    /** Cabecera HTTP hasta la línea vacía (máximo 16 KB). */
    private static String readHead(InputStream in) throws IOException {
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int matched = 0;
        while (head.size() < 16 * 1024) {
            int b = in.read();
            if (b < 0) return null;
            head.write(b);
            matched = (b == '\r' && (matched == 0 || matched == 2)) || (b == '\n' && (matched == 1 || matched == 3))
                ? matched + 1 : 0;
            if (matched == 4) return head.toString("ISO-8859-1");
        }
        return null;
    }

    private static void reply(OutputStream out, int code, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String status = code == 200 ? "OK" : code == 404 ? "Not Found" : code == 413 ? "Payload Too Large"
            : code == 415 ? "Unsupported Media Type" : "Bad Request";
        String headers = "HTTP/1.1 " + code + " " + status + "\r\n"
            + "Content-Type: " + type + "\r\n"
            + "Content-Length: " + bytes.length + "\r\n"
            + "Cache-Control: no-store\r\n"
            + "X-Content-Type-Options: nosniff\r\n"
            + "Referrer-Policy: no-referrer\r\n"
            + "Connection: close\r\n\r\n";
        out.write(headers.getBytes(StandardCharsets.ISO_8859_1));
        out.write(bytes);
        out.flush();
    }
}
