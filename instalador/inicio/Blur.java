package cl.butake.tv.inicio;

import android.graphics.Bitmap;

final class Blur {
    static Bitmap background(Bitmap source) {
        if (source.getConfig() == Bitmap.Config.HARDWARE) source = source.copy(Bitmap.Config.ARGB_8888, false);
        int width = Math.max(1, Math.min(240, source.getWidth() / 8));
        int height = Math.max(1, Math.round(source.getHeight() * (width / (float) source.getWidth())));
        Bitmap scaled = Bitmap.createScaledBitmap(source, width, height, true);
        int[] pixels = new int[width * height], work = new int[pixels.length];
        scaled.getPixels(pixels, 0, width, 0, 0, width, height);
        for (int pass = 0; pass < 3; pass++) {
            blur(pixels, work, width, height, 5);
            blur(work, pixels, height, width, 5);
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
    }

    private static void blur(int[] input, int[] output, int width, int height, int radius) {
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int r = 0, g = 0, b = 0;
                for (int step = -radius; step <= radius; step++) {
                    int p = input[y * width + Math.max(0, Math.min(width - 1, x + step))];
                    r += (p >> 16) & 255; g += (p >> 8) & 255; b += p & 255;
                }
                int n = radius * 2 + 1;
                output[x * height + y] = 0xff000000 | ((r / n) << 16) | ((g / n) << 8) | (b / n);
            }
        }
    }
}
