/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2023 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/utils/palette.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import java.util.Arrays;

import static com.soberlemur.webp.internal.FormatConstants.MAX_PALETTE_SIZE;

/**
 * Palette extraction and the mapping of colors to palette indices. Colors are uint32 values compared as unsigned.
 */
public final class Palette {

    private static final int COLOR_HASH_SIZE = MAX_PALETTE_SIZE * 4;
    private static final int COLOR_HASH_RIGHT_SHIFT = 22;  // 32 - log2(COLOR_HASH_SIZE).

    private Palette() {
        // static algorithms only
    }

    /**
     * Sorts {@code colors[0..numColors)} in increasing unsigned order, as qsort with PaletteCompareColorsForQsort. The
     * colors are distinct, so the order is total.
     *
     * @libwebp src/utils/palette.c PaletteCompareColorsForQsort
     */
    static void sortUnsigned(int[] colors, int numColors) {
        for (int i = 0; i < numColors; ++i) {
            colors[i] ^= Integer.MIN_VALUE;
        }
        Arrays.sort(colors, 0, numColors);
        for (int i = 0; i < numColors; ++i) {
            colors[i] ^= Integer.MIN_VALUE;
        }
    }

    /**
     * @return the index of 'color' in the sorted palette, which must contain it
     * @libwebp src/utils/palette.c SearchColorNoIdx
     */
    public static int searchColorNoIdx(int[] sorted, int color, int numColors) {
        int low = 0;
        int hi = numColors;
        int result = -1;
        if (sorted[low] == color) {
            result = low;  // loop invariant: sorted[low] != color
        }
        while (result < 0) {
            final int mid = (low + hi) >> 1;
            if (sorted[mid] == color) {
                result = mid;
            } else if (Integer.compareUnsigned(sorted[mid], color) < 0) {
                low = mid;
            } else {
                hi = mid;
            }
        }
        return result;
    }

    /**
     * Sort palette in increasing order and prepare an inverse mapping array.
     *
     * @libwebp src/utils/palette.c PrepareMapToPalette
     */
    public static void prepareMapToPalette(int[] palette, int numColors, int[] sorted, int[] idxMap) {
        System.arraycopy(palette, 0, sorted, 0, numColors);
        sortUnsigned(sorted, numColors);
        for (int i = 0; i < numColors; ++i) {
            idxMap[searchColorNoIdx(sorted, palette[i], numColors)] = i;
        }
    }

    /**
     * Returns count of unique colors in 'pic', assuming pic->use_argb is true. If the unique color count is more than
     * MAX_PALETTE_SIZE, returns MAX_PALETTE_SIZE+1. If 'palette' is not NULL and the number of unique colors is less
     * than or equal to MAX_PALETTE_SIZE, also outputs the actual unique colors into 'palette', sorted in increasing
     * order.
     *
     * @libwebp src/utils/palette.c GetColorPalette
     */
    public static int colorPalette(int[] argb, int width, int height, int stride, int[] palette) {
        int numColors = 0;
        final var inUse = new boolean[COLOR_HASH_SIZE];
        final var colors = new int[COLOR_HASH_SIZE];
        int lastPix = ~argb[0];  // so we're sure that last_pix != argb[0]
        int row = 0;
        for (int y = 0; y < height && numColors <= MAX_PALETTE_SIZE; ++y) {
            for (int x = 0; x < width && numColors <= MAX_PALETTE_SIZE; ++x) {
                if (argb[row + x] != lastPix) {
                    lastPix = argb[row + x];
                    numColors += insertColor(inUse, colors, lastPix);
                }
            }
            row += stride;
        }
        if (numColors > MAX_PALETTE_SIZE) {
            numColors = MAX_PALETTE_SIZE + 1;  // Exact count not needed.
        } else if (palette != null) {  // Fill the colors into palette.
            numColors = 0;
            for (int i = 0; i < COLOR_HASH_SIZE; ++i) {
                if (inUse[i]) {
                    palette[numColors] = colors[i];
                    ++numColors;
                }
            }
            sortUnsigned(palette, numColors);
        }
        return numColors;
    }

    /**
     * Inserts a color in the hash with linear conflict resolution.
     *
     * @return 1 if the color was not there yet, 0 otherwise
     * @libwebp src/utils/palette.c part of GetColorPalette
     */
    private static int insertColor(boolean[] inUse, int[] colors, int color) {
        int key = ColorCache.hashPix(color, COLOR_HASH_RIGHT_SHIFT);
        int added = -1;
        while (added < 0) {
            if (!inUse[key]) {
                colors[key] = color;
                inUse[key] = true;
                added = 1;
            } else if (colors[key] == color) {
                added = 0;  // The color is already there.
            } else {
                // Some other color sits here, so do linear conflict resolution.
                ++key;
                key &= (COLOR_HASH_SIZE - 1);  // Key mask.
            }
        }
        return added;
    }
}
