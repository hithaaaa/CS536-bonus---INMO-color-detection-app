// Bonus-PartB
package org.inmoscenecolors.glasses;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Locale;

final class ColorDetector {
    static final int COLOR_COUNT = 5;
    private static final int BINS = 4096;
    private static final int REGION_DISTANCE_SQUARED = 4900;
    private static final int MIN_TONE_DISTANCE_SQUARED = 1600;
    private static final int MIN_REGION_SAMPLES = 12;
    // Outline only the largest connected area of the selected color.
    private static final int MAX_REGIONS = 1;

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
    private final int[] labels; // palette index of each sample

    private ColorDetector(int width, int height, int columns, int rows, int step,
                          Tone[] palette, int[] labels) {
        this.width = width;
        this.height = height;
        this.columns = columns;
        this.rows = rows;
        this.step = step;
        this.palette = palette;
        this.labels = labels;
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

        // Seed the palette with the most common histogram bins, skipping near-duplicate
        // shades so the five swatches are distinct colors.
        int[][] seeds = new int[COLOR_COUNT][];
        int found = 0;
        while (found < COLOR_COUNT) {
            int best = 0;
            for (int bin = 1; bin < BINS; bin++) {
                if (counts[bin] > counts[best]) best = bin;
            }
            int count = counts[best];
            if (count == 0) break;
            counts[best] = 0;
            int[] seed = {reds[best] / count, greens[best] / count, blues[best] / count};
            boolean distinct = true;
            for (int i = 0; i < found && distinct; i++) {
                distinct = distanceSquared(seeds[i], seed[0], seed[1], seed[2]) >= MIN_TONE_DISTANCE_SQUARED;
            }
            if (distinct) seeds[found++] = seed;
        }

        // Assign every sample to its nearest seed so each percentage is the share of the
        // whole frame closest to that swatch and the shares add up to 100%.
        int[] nearest = new int[pixels.length];
        int[] members = new int[found];
        long[][] sums = new long[found][3];
        for (int i = 0; i < pixels.length; i++) {
            int color = pixels[i];
            int red = color >> 16, green = color >> 8 & 255, blue = color & 255;
            int best = 0;
            for (int k = 1; k < found; k++) {
                if (distanceSquared(seeds[k], red, green, blue)
                        < distanceSquared(seeds[best], red, green, blue)) best = k;
            }
            nearest[i] = best;
            members[best]++;
            sums[best][0] += red;
            sums[best][1] += green;
            sums[best][2] += blue;
        }
        Integer[] order = new Integer[found];
        for (int k = 0; k < found; k++) order[k] = k;
        java.util.Arrays.sort(order, (a, b) -> members[b] - members[a]);
        int[] rank = new int[found];
        Tone[] palette = new Tone[COLOR_COUNT];
        for (int r = 0; r < found; r++) {
            int k = order[r];
            rank[k] = r;
            int count = Math.max(1, members[k]);
            palette[r] = new Tone((int) (sums[k][0] / count), (int) (sums[k][1] / count),
                    (int) (sums[k][2] / count), members[k], pixels.length);
        }
        for (int i = 0; i < nearest.length; i++) nearest[i] = rank[nearest[i]];
        return new ColorDetector(width, height, columns, rows, step, palette, nearest);
    }

    private static int distanceSquared(int[] rgb, int red, int green, int blue) {
        int dr = rgb[0] - red;
        int dg = rgb[1] - green;
        int db = rgb[2] - blue;
        return dr * dr + dg * dg + db * db;
    }

    Box[] regions(Tone selected) {
        // Match samples that belong to the current swatch closest to the selected color.
        int target = -1;
        int targetDistance = Integer.MAX_VALUE;
        for (int k = 0; k < palette.length && palette[k] != null; k++) {
            int distance = selected.distanceSquared(palette[k].red, palette[k].green, palette[k].blue);
            if (distance < targetDistance) {
                targetDistance = distance;
                target = k;
            }
        }
        if (target < 0 || targetDistance > REGION_DISTANCE_SQUARED) return new Box[0];
        boolean[] matches = new boolean[labels.length];
        for (int i = 0; i < labels.length; i++) {
            matches[i] = labels[i] == target;
        }
        ArrayList<Box> regions = new ArrayList<>();
        int[] queue = new int[labels.length];
        for (int start = 0; start < labels.length; start++) {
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
