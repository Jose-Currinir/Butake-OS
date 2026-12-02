package cl.butake.tv.inicio;

/**
 * Generador de códigos QR propio (ISO/IEC 18004), sin librerías: modo byte, corrección de errores M,
 * versiones 1 a 6 con selección automática y máscara elegida por la penalización estándar.
 * Alcanza para la dirección de registro de Google y el GSF ID (hasta 106 bytes en la versión 6).
 */
final class Qr {
    /** Para cada versión 1..6 con nivel M: codewords totales, de corrección por bloque y número de bloques. */
    private static final int[] TOTAL = {0, 26, 44, 70, 100, 134, 172};
    private static final int[] EC_PER_BLOCK = {0, 10, 16, 26, 18, 24, 16};
    private static final int[] BLOCKS = {0, 1, 1, 1, 2, 2, 4};

    final int version, size, mask;
    private final boolean[][] modules;   // [y][x], true = oscuro
    private final boolean[][] function;

    private Qr(int version, int mask, boolean[][] modules, boolean[][] function) {
        this.version = version;
        this.size = modules.length;
        this.mask = mask;
        this.modules = modules;
        this.function = function;
    }

    boolean dark(int x, int y) { return modules[y][x]; }

    /** Codifica el texto en UTF-8. Lanza IllegalArgumentException si no cabe en la versión 6. */
    static Qr encode(String text) {
        byte[] bytes = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        int version = 1;
        while (version <= 6 && 4 + 8 + bytes.length * 8 > dataCodewords(version) * 8) version++;
        if (version > 6 || bytes.length > 255) throw new IllegalArgumentException("Texto demasiado largo para el código QR");
        int capacity = dataCodewords(version) * 8;

        // Bits de datos: modo byte (0100), largo de 8 bits, los bytes, terminador y relleno.
        Bits bits = new Bits(capacity);
        bits.append(0x4, 4);
        bits.append(bytes.length, 8);
        for (byte b : bytes) bits.append(b & 0xFF, 8);
        bits.append(0, Math.min(4, capacity - bits.length));
        bits.append(0, (8 - bits.length % 8) % 8);
        for (int pad = 0xEC; bits.length < capacity; pad ^= 0xEC ^ 0x11) bits.append(pad, 8);
        byte[] data = bits.toBytes();

        byte[] codewords = addErrorCorrection(data, version);
        int size = version * 4 + 17;
        boolean[][] modules = new boolean[size][size];
        boolean[][] function = new boolean[size][size];
        Qr base = new Qr(version, -1, modules, function);
        base.drawFunctionPatterns();
        base.drawCodewords(codewords);

        // Se prueba cada máscara y se queda la de menor penalización.
        int best = 0;
        long bestScore = Long.MAX_VALUE;
        for (int m = 0; m < 8; m++) {
            base.applyMask(m);
            base.drawFormatBits(m);
            long score = base.penalty();
            if (score < bestScore) { bestScore = score; best = m; }
            base.applyMask(m);  // XOR: deshace la máscara
        }
        base.applyMask(best);
        base.drawFormatBits(best);
        return new Qr(version, best, modules, function);
    }

    private static int dataCodewords(int version) {
        return TOTAL[version] - EC_PER_BLOCK[version] * BLOCKS[version];
    }

    /** Divide en bloques iguales (así son las versiones 1-6 con nivel M), agrega Reed-Solomon e intercala. */
    private static byte[] addErrorCorrection(byte[] data, int version) {
        int blocks = BLOCKS[version], ecLength = EC_PER_BLOCK[version], blockLength = data.length / blocks;
        byte[] divisor = rsDivisor(ecLength);
        byte[][] dataBlocks = new byte[blocks][], ecBlocks = new byte[blocks][];
        for (int i = 0; i < blocks; i++) {
            dataBlocks[i] = java.util.Arrays.copyOfRange(data, i * blockLength, (i + 1) * blockLength);
            ecBlocks[i] = rsRemainder(dataBlocks[i], divisor);
        }
        byte[] result = new byte[TOTAL[version]];
        int k = 0;
        for (int i = 0; i < blockLength; i++) for (int b = 0; b < blocks; b++) result[k++] = dataBlocks[b][i];
        for (int i = 0; i < ecLength; i++) for (int b = 0; b < blocks; b++) result[k++] = ecBlocks[b][i];
        return result;
    }

    private static byte[] rsDivisor(int degree) {
        byte[] result = new byte[degree];
        result[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                result[j] = (byte) multiply(result[j] & 0xFF, root);
                if (j + 1 < degree) result[j] ^= result[j + 1];
            }
            root = multiply(root, 0x02);
        }
        return result;
    }

    private static byte[] rsRemainder(byte[] data, byte[] divisor) {
        byte[] result = new byte[divisor.length];
        for (byte b : data) {
            int factor = (b ^ result[0]) & 0xFF;
            System.arraycopy(result, 1, result, 0, result.length - 1);
            result[result.length - 1] = 0;
            for (int i = 0; i < result.length; i++) result[i] ^= (byte) multiply(divisor[i] & 0xFF, factor);
        }
        return result;
    }

    /** Producto en GF(2^8) con el polinomio 0x11D. */
    private static int multiply(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            z ^= ((y >>> i) & 1) * x;
        }
        return z;
    }

    private void set(int x, int y, boolean dark) {
        modules[y][x] = dark;
        function[y][x] = true;
    }

    private void drawFunctionPatterns() {
        for (int i = 0; i < size; i++) {
            set(6, i, i % 2 == 0);
            set(i, 6, i % 2 == 0);
        }
        drawFinder(3, 3);
        drawFinder(size - 4, 3);
        drawFinder(3, size - 4);
        if (version >= 2) {
            int center = size - 7;  // versiones 2-6: un solo patrón de alineación, abajo a la derecha
            for (int dy = -2; dy <= 2; dy++) {
                for (int dx = -2; dx <= 2; dx++) set(center + dx, center + dy, Math.max(Math.abs(dx), Math.abs(dy)) != 1);
            }
        }
        drawFormatBits(0);  // reserva el área de formato (se reescribe con la máscara elegida)
    }

    private void drawFinder(int cx, int cy) {
        for (int dy = -4; dy <= 4; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                int x = cx + dx, y = cy + dy;
                if (x < 0 || y < 0 || x >= size || y >= size) continue;
                int distance = Math.max(Math.abs(dx), Math.abs(dy));
                set(x, y, distance != 2 && distance != 4);
            }
        }
    }

    /** Nivel M (bits 00) y la máscara, con BCH(15,5) y la máscara fija 0x5412; dos copias y el módulo oscuro. */
    private void drawFormatBits(int mask) {
        int data = mask;  // nivel M = 00 en los dos bits altos
        int rem = data;
        for (int i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        int bits = (data << 10 | rem) ^ 0x5412;
        for (int i = 0; i <= 5; i++) set(8, i, bit(bits, i));
        set(8, 7, bit(bits, 6));
        set(8, 8, bit(bits, 7));
        set(7, 8, bit(bits, 8));
        for (int i = 9; i < 15; i++) set(14 - i, 8, bit(bits, i));
        for (int i = 0; i < 8; i++) set(size - 1 - i, 8, bit(bits, i));
        for (int i = 8; i < 15; i++) set(8, size - 15 + i, bit(bits, i));
        set(8, size - 8, true);
    }

    private static boolean bit(int value, int index) { return ((value >>> index) & 1) != 0; }

    /** Recorrido en zigzag de a dos columnas, de derecha a izquierda, saltando la columna de tiempo. */
    private void drawCodewords(byte[] data) {
        int i = 0;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int vert = 0; vert < size; vert++) {
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    boolean upward = ((right + 1) & 2) == 0;
                    int y = upward ? size - 1 - vert : vert;
                    if (!function[y][x] && i < data.length * 8) {
                        modules[y][x] = bit(data[i >>> 3], 7 - (i & 7));
                        i++;
                    }
                }
            }
        }
    }

    private void applyMask(int mask) {
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (function[y][x]) continue;
                boolean invert;
                switch (mask) {
                    case 0: invert = (x + y) % 2 == 0; break;
                    case 1: invert = y % 2 == 0; break;
                    case 2: invert = x % 3 == 0; break;
                    case 3: invert = (x + y) % 3 == 0; break;
                    case 4: invert = (x / 3 + y / 2) % 2 == 0; break;
                    case 5: invert = x * y % 2 + x * y % 3 == 0; break;
                    case 6: invert = (x * y % 2 + x * y % 3) % 2 == 0; break;
                    default: invert = ((x + y) % 2 + x * y % 3) % 2 == 0; break;
                }
                if (invert) modules[y][x] = !modules[y][x];
            }
        }
    }

    /** Penalización estándar: tramos de 5 o más, bloques 2x2, patrones parecidos al buscador y balance de oscuros. */
    private long penalty() {
        long result = 0;
        for (int pass = 0; pass < 2; pass++) {
            for (int a = 0; a < size; a++) {
                int run = 1;
                for (int b = 1; b <= size; b++) {
                    if (b < size && at(pass, a, b) == at(pass, a, b - 1)) { run++; continue; }
                    if (run >= 5) result += 3 + (run - 5);
                    run = 1;
                }
                // 1:1:3:1:1 con cuatro claros a un lado (fuera del código cuenta como claro).
                for (int b = -10; b < size; b++) {
                    if (matches(pass, a, b, true) || matches(pass, a, b, false)) result += 40;
                }
            }
        }
        for (int y = 0; y + 1 < size; y++) {
            for (int x = 0; x + 1 < size; x++) {
                boolean c = modules[y][x];
                if (c == modules[y][x + 1] && c == modules[y + 1][x] && c == modules[y + 1][x + 1]) result += 3;
            }
        }
        int dark = 0;
        for (boolean[] row : modules) for (boolean m : row) if (m) dark++;
        int total = size * size;
        int k = (int) ((Math.abs(dark * 20L - total * 10L) + total - 1) / total) - 1;
        return result + Math.max(0, k) * 10L;
    }

    private static final boolean[] FINDER_LIKE = {true, false, true, true, true, false, true, false, false, false, false};

    private boolean matches(int pass, int a, int start, boolean forward) {
        for (int i = 0; i < 11; i++) {
            boolean expected = FINDER_LIKE[forward ? i : 10 - i];
            int b = start + i;
            boolean value = b >= 0 && b < size && at(pass, a, b);
            if (value != expected) return false;
        }
        return true;
    }

    /** pass 0 recorre filas (a = y, b = x); pass 1 recorre columnas (a = x, b = y). */
    private boolean at(int pass, int a, int b) { return pass == 0 ? modules[a][b] : modules[b][a]; }

    /** Imagen negro sobre blanco con zona silenciosa de 4 módulos; cada módulo mide exactamente `scale` píxeles. */
    android.graphics.Bitmap bitmap(int scale) {
        int quiet = 4, side = (size + quiet * 2) * scale;
        android.graphics.Bitmap image = android.graphics.Bitmap.createBitmap(side, side, android.graphics.Bitmap.Config.ARGB_8888);
        image.eraseColor(0xffffffff);
        android.graphics.Canvas canvas = new android.graphics.Canvas(image);
        android.graphics.Paint paint = new android.graphics.Paint();
        paint.setColor(0xff000000);
        paint.setAntiAlias(false);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (!modules[y][x]) continue;
                int left = (x + quiet) * scale, top = (y + quiet) * scale;
                canvas.drawRect(left, top, left + scale, top + scale, paint);
            }
        }
        return image;
    }

    private static final class Bits {
        final boolean[] values;
        int length;
        Bits(int capacity) { values = new boolean[capacity]; }
        void append(int value, int count) {
            for (int i = count - 1; i >= 0; i--) values[length++] = ((value >>> i) & 1) != 0;
        }
        byte[] toBytes() {
            byte[] out = new byte[length / 8];
            for (int i = 0; i < length; i++) if (values[i]) out[i >>> 3] |= (byte) (0x80 >>> (i & 7));
            return out;
        }
    }
}
