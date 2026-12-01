// Bonus-PartB
package org.inmoscenecolors.glasses;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Locale;

final class ColorDetector {
    static final int COLOR_COUNT = 5;
    private static final int BINS = 4096;
    private static final int REGION_DISTANCE_SQUARED = 4900;
    private static final int MIN_REGION_SAMPLES = 12;
    private static final int MAX_REGIONS = 8;

    static final class Tone {
        final int red, green, blue, percent;
        final String hex;

        Tone(int red, int green, int blue, int count, int total) {
            this.red = red;
            this.green = green;
            this.blue = blue;
            percent = Math.max(1, Math.round(100f * count / total));
            hex = String.format(Locale.ROOT, "#%02X%02X%02X", red, green, blue);
        }

        int distanceSquared(int red, int green, int blue) {
            int dr = this.red - red;
            int dg = this.green - green;
            int db = this.blue - blue;
            return dr * dr + dg * dg + db * db;
        }
    }

    static final class Box {
        final int left, top, right, bottom, count;

        Box(int left, int top, int right, int bottom, int count) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.count = count;
        }
    }

    final int width, height;
    final Tone[] palette;
    private final int columns, rows, step;
    private final int[] pixels;

    private ColorDetector(int width, int height, int columns, int rows, int step,
                          Tone[] palette, int[] pixels) {
        this.width = width;
        this.height = height;
        this.columns = columns;
        this.rows = rows;
        this.step = step;
        this.palette = palette;
        this.pixels = pixels;
    }

    // Preserve the glasses app's NV21 sampling and 4-bit RGB histogram.
    static ColorDetector analyze(byte[] nv21, int width, int height) {
        int step = Math.max(4, Math.min(width, height) / 100);
        int columns = width / step;
        int rows = height / step;
        int[] pixels = new int[columns * rows];
        int[] counts = new int[BINS];
        int[] reds = new int[BINS];
        int[] greens = new int[BINS];
        int[] blues = new int[BINS];
        for (int y = 0; y < rows; y++) {
            for (int x = 0; x < columns; x++) {
                int px = x * step;
                int py = y * step;
                int luma = nv21[py * width + px] & 255;
                int chroma = width * height + (py / 2) * width + (px & ~1);
                int v = (nv21[chroma] & 255) - 128;
                int u = (nv21[chroma + 1] & 255) - 128;
                int red = clip(luma + (int) (1.402f * v));
                int green = clip(luma - (int) (.344f * u + .714f * v));
                int blue = clip(luma + (int) (1.772f * u));
                pixels[y * columns + x] = red << 16 | green << 8 | blue;
                int bin = (red >> 4) << 8 | (green >> 4) << 4 | (blue >> 4);
                counts[bin]++;
                reds[bin] += red;
                greens[bin] += green;
                blues[bin] += blue;
            }
        }

        Tone[] palette = new Tone[COLOR_COUNT];
        for (int rank = 0; rank < COLOR_COUNT; rank++) {
            int best = 0;
            for (int bin = 1; bin < BINS; bin++) {
                if (counts[bin] > counts[best]) best = bin;
            }
            int count = counts[best];
            if (count == 0) break;
            palette[rank] = new Tone(reds[best] / count, greens[best] / count,
                    blues[best] / count, count, pixels.length);
            counts[best] = 0;
        }
        return new ColorDetector(width, height, columns, rows, step, palette, pixels);
    }

    Box[] regions(Tone selected) {
        boolean[] matches = new boolean[pixels.length];
        for (int i = 0; i < pixels.length; i++) {
            int color = pixels[i];
            matches[i] = selected.distanceSquared(color >> 16, color >> 8 & 255, color & 255)
                    <= REGION_DISTANCE_SQUARED;
        }
        ArrayList<Box> regions = new ArrayList<>();
        int[] queue = new int[pixels.length];
        for (int start = 0; start < pixels.length; start++) {
            if (!matches[start]) continue;
            int end = enqueue(start, matches, queue, 0);
            int left = columns, top = rows, right = 0, bottom = 0;
            for (int cursor = 0; cursor < end; cursor++) {
                int index = queue[cursor];
                int x = index % columns;
                int y = index / columns;
                left = Math.min(left, x);
                top = Math.min(top, y);
                right = Math.max(right, x);
                bottom = Math.max(bottom, y);
                if (x > 0) end = enqueue(index - 1, matches, queue, end);
                if (x + 1 < columns) end = enqueue(index + 1, matches, queue, end);
                if (y > 0) end = enqueue(index - columns, matches, queue, end);
                if (y + 1 < rows) end = enqueue(index + columns, matches, queue, end);
            }
            if (end >= MIN_REGION_SAMPLES) {
                regions.add(new Box(left * step, top * step, (right + 1) * step,
                        (bottom + 1) * step, end));
            }
        }
        regions.sort(Comparator.comparingInt((Box box) -> box.count).reversed());
        return regions.subList(0, Math.min(MAX_REGIONS, regions.size())).toArray(new Box[0]);
    }

    private static int enqueue(int index, boolean[] matches, int[] queue, int end) {
        if (!matches[index]) return end;
        matches[index] = false;
        queue[end] = index;
        return end + 1;
    }

    private static int clip(int value) {
        return Math.max(0, Math.min(255, value));
    }
}
