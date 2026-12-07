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
 * Ported from libwebp src/utils/palette.c, src/utils/palette.h. In this repository libwebp's COPYING, PATENTS and
 * AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import com.soberlemur.webp.internal.lossless.dsp.Predictors;

import static com.soberlemur.webp.internal.FormatConstants.MAX_PALETTE_SIZE;

/**
 * Palette reordering for smaller sum of deltas (and for smaller storage), and the modified Zeng and MinLA reorderings
 * for smaller compressed index images. Sums of co-occurrences are uint32 and compared as unsigned.
 */
public final class PaletteSorter {

    // enum PaletteSorting
    public static final int K_SORTED_DEFAULT = 0;
    public static final int K_MINIMIZE_DELTA = 1;
    public static final int K_MODIFIED_ZENG = 2;
    public static final int K_MIN_LA_FROM_ZENG = 3;
    public static final int K_MIN_LA_FROM_DELTA = 4;
    public static final int K_UNUSED_PALETTE = 5;
    public static final int K_PALETTE_SORTING_NUM = 6;

    private static final int MINLA_MAX_SWEEPS = 40;

    /**
     * The picture pixels the co-occurrences are computed on.
     */
    public record Picture(int[] argb, int width, int height, int stride) {
    }

    private PaletteSorter() {
        // static algorithms only
    }

    /**
     * @libwebp src/utils/palette.c PaletteComponentDistance
     */
    static int paletteComponentDistance(int v) {
        return (v <= 128) ? v : (256 - v);
    }

    /**
     * Computes a value that is related to the entropy created by the palette entry diff.
     *
     * @libwebp src/utils/palette.c PaletteColorDistance
     */
    static int paletteColorDistance(int col1, int col2) {
        final int diff = Predictors.subPixels(col1, col2);
        final int kMoreWeightForRGBThanForAlpha = 9;
        int score = paletteComponentDistance(diff & 0xff);
        score += paletteComponentDistance((diff >> 8) & 0xff);
        score += paletteComponentDistance((diff >> 16) & 0xff);
        score *= kMoreWeightForRGBThanForAlpha;
        score += paletteComponentDistance((diff >>> 24) & 0xff);
        return score;
    }

    /**
     * @libwebp src/utils/palette.c SwapColor
     */
    private static void swapColor(int[] palette, int i, int j) {
        final int tmp = palette[i];
        palette[i] = palette[j];
        palette[j] = tmp;
    }

    /**
     * The palette has been sorted by alpha. This function checks if the other components of the palette have a monotonic
     * development with regards to position in the palette. If all have monotonic development, there is no benefit to
     * re-organize them greedily. A monotonic development would be spotted in green-only situations (like lossy alpha) or
     * gray-scale images.
     *
     * @libwebp src/utils/palette.c PaletteHasNonMonotonousDeltas
     */
    static boolean paletteHasNonMonotonousDeltas(int[] palette, int numColors) {
        int predict = 0x000000;
        int signFound = 0x00;
        for (int i = 0; i < numColors; ++i) {
            final int diff = Predictors.subPixels(palette[i], predict);
            final int rd = (diff >> 16) & 0xff;
            final int gd = (diff >> 8) & 0xff;
            final int bd = diff & 0xff;
            if (rd != 0x00) {
                signFound |= (rd < 0x80) ? 1 : 2;
            }
            if (gd != 0x00) {
                signFound |= (gd < 0x80) ? 8 : 16;
            }
            if (bd != 0x00) {
                signFound |= (bd < 0x80) ? 64 : 128;
            }
            predict = palette[i];
        }
        return (signFound & (signFound << 1) & 0xff) != 0;  // two consequent signs.
    }

    /**
     * @libwebp src/utils/palette.c PaletteSortMinimizeDeltas
     */
    static void paletteSortMinimizeDeltas(int[] paletteSorted, int numColorsIn, int[] palette) {
        int predict = 0x00000000;
        int numColors = numColorsIn;
        System.arraycopy(paletteSorted, 0, palette, 0, numColors);
        if (paletteHasNonMonotonousDeltas(paletteSorted, numColors)) {
            // Find greedily always the closest color of the predicted color to minimize deltas in the palette. This
            // reduces storage needs since the palette is stored with delta encoding.
            if (numColors > 17 && palette[0] == 0) {
                --numColors;
                swapColor(palette, numColors, 0);
            }
            for (int i = 0; i < numColors; ++i) {
                int bestIx = i;
                int bestScore = ~0;
                for (int k = i; k < numColors; ++k) {
                    final int curScore = paletteColorDistance(palette[k], predict);
                    if (Integer.compareUnsigned(bestScore, curScore) > 0) {
                        bestScore = curScore;
                        bestIx = k;
                    }
                }
                swapColor(palette, bestIx, i);
                predict = palette[i];
            }
        }
    }

    // -----------------------------------------------------------------------------
    // Modified Zeng method from "A Survey on Palette Reordering Methods for Improving the Compression of Color-Indexed
    // Images" by Armando J. Pinho and Antonio J. R. Neves.

    /**
     * Finds the biggest cooccurrence in the matrix.
     *
     * @return c1 in the low 8 bits and c2 in the next 8 bits
     * @libwebp src/utils/palette.c CoOccurrenceFindMax
     */
    static int coOccurrenceFindMax(int[] cooccurrence, int numColors) {
        // Find the index that is most frequently located adjacent to other (different) indexes.
        int bestSum = 0;
        int c1 = 0;
        for (int i = 0; i < numColors; ++i) {
            int sum = 0;
            for (int j = 0; j < numColors; ++j) {
                sum += cooccurrence[i * numColors + j];
            }
            if (Integer.compareUnsigned(sum, bestSum) > 0) {
                bestSum = sum;
                c1 = i;
            }
        }
        // Find the index that is most frequently found adjacent to *c1.
        int c2 = 0;
        int bestCooccurrence = 0;
        for (int i = 0; i < numColors; ++i) {
            if (Integer.compareUnsigned(cooccurrence[c1 * numColors + i], bestCooccurrence) > 0) {
                bestCooccurrence = cooccurrence[c1 * numColors + i];
                c2 = i;
            }
        }
        return (c1 & 0xff) | ((c2 & 0xff) << 8);
    }

    /**
     * Builds the cooccurrence matrix.
     *
     * @libwebp src/utils/palette.c CoOccurrenceBuild
     */
    static void coOccurrenceBuild(Picture pic, int[] paletteSorted, int numColors, int[] cooccurrence) {
        final var lines = new int[2 * pic.width()];
        int lineTop = 0;
        int lineCurrent = pic.width();
        int src = 0;
        int prevPix = ~pic.argb()[0];
        int prevIdx = 0;
        for (int y = 0; y < pic.height(); ++y) {
            for (int x = 0; x < pic.width(); ++x) {
                final int pix = pic.argb()[src + x];
                if (pix != prevPix) {
                    prevIdx = Palette.searchColorNoIdx(paletteSorted, pix, numColors);
                    prevPix = pix;
                }
                lines[lineCurrent + x] = prevIdx;
                // 4-connectivity is what works best as mentioned in "On the relation between Memon's and the modified
                // Zeng's palette reordering methods".
                if (x > 0 && prevIdx != lines[lineCurrent + x - 1]) {
                    final int leftIdx = lines[lineCurrent + x - 1];
                    ++cooccurrence[prevIdx * numColors + leftIdx];
                    ++cooccurrence[leftIdx * numColors + prevIdx];
                }
                if (y > 0 && prevIdx != lines[lineTop + x]) {
                    final int topIdx = lines[lineTop + x];
                    ++cooccurrence[prevIdx * numColors + topIdx];
                    ++cooccurrence[topIdx * numColors + prevIdx];
                }
            }
            final int lineTmp = lineTop;
            lineTop = lineCurrent;
            lineCurrent = lineTmp;
            src += pic.stride();
        }
    }

    /**
     * cut[k] = signed weight difference (to_after - to_before) between the first k entries of 'order' and the rest.
     *
     * @libwebp src/utils/palette.c MinLACutProfile
     */
    static void minLACutProfile(int[] cooccurrence, int numColors, int[] order, long[] cut) {
        long running = 0;
        cut[0] = 0;
        for (int k = 0; k < numColors; ++k) {
            final int row = order[k] * numColors;
            long toBefore = 0;
            long toAfter = 0;
            for (int m = 0; m < k; ++m) {
                toBefore += Integer.toUnsignedLong(cooccurrence[row + order[m]]);
            }
            for (int m = k + 1; m < numColors; ++m) {
                toAfter += Integer.toUnsignedLong(cooccurrence[row + order[m]]);
            }
            running += toAfter - toBefore;
            cut[k + 1] = running;
        }
    }

    /**
     * Returns order[j] as if the segment order[at + 1, m] had been shifted left by one, and order[at] inserted as the new
     * order[m].
     *
     * @libwebp src/utils/palette.c ActualColorIdx
     */
    static int actualColorIdx(int[] order, int at, int m, int j) {
        int idx;
        if (j == m) {
            idx = order[at];
        } else if (j < at) {
            idx = order[j];
        } else {
            idx = order[j + 1];
        }
        return idx;
    }

    /**
     * Returns the slot with the lowest reinsertion cost for order[at] (may be 'at' itself). 'at' wins ties against the
     * true minimum, so a color that isn't worth moving never gets shuffled sideways for no gain.
     *
     * @libwebp src/utils/palette.c MinLABestSlot
     */
    static int minLABestSlot(int[] cooccurrence, int numColors, int at, long[] cut, int[] order, long[] rowSum) {
        final int color = order[at];
        final int row = color * numColors;
        final int m = numColors - 1;
        // The self-cooccurrence term is always 0, so summing over all colors but 'color' (as own(j) needs) equals summing
        // over all of them, i.e. row_sum.
        final long totalW = rowSum[color];
        long leftW = 0;
        long leftWr = 0;
        long preV = 0;
        int bestJ = 0;
        long best = Long.MAX_VALUE;
        long atCost = 0;
        for (int j = 0; j < numColors; ++j) {
            final int r = actualColorIdx(order, at, m, j);
            final long rowR = Integer.toUnsignedLong(cooccurrence[row + r]);
            final long rowJ = Integer.toUnsignedLong(cooccurrence[row + order[j]]);
            // color's own edges: sum_u w(u) * |j - (r_u + (r_u >= j))|, up to a constant
            final long own = j * (2 * leftW - totalW) - leftW - 2 * leftWr;
            // edges between the untouched colors that straddle slot j
            final long straddle = (j <= at) ? cut[j] - preV : cut[j + 1] - (totalW - preV - rowJ);
            final long cost = own + straddle;
            if (cost < best) {
                best = cost;
                bestJ = j;
            }
            if (j == at) {
                atCost = cost;
            }
            preV += rowJ;
            leftW += rowR;
            leftWr += rowR * j;
        }
        return (atCost == best) ? at : bestJ;  // at_cost >= best always holds
    }

    /**
     * Improves order[] in-place greedily with local search: relocates one color at a time to its best slot until no
     * relocation improves.
     *
     * @libwebp src/utils/palette.c PaletteMinLARefine
     */
    static void paletteMinLARefine(int[] cooccurrence, int numColors, int[] order) {
        final var cut = new long[MAX_PALETTE_SIZE + 1];
        final var rowSum = new long[MAX_PALETTE_SIZE];
        // Per-color full row sum, independent of order[]/at: computed once here instead of re-summed on every
        // MinLABestSlot() call.
        for (int c = 0; c < numColors; ++c) {
            long sum = 0;
            for (int u = 0; u < numColors; ++u) {
                sum += Integer.toUnsignedLong(cooccurrence[c * numColors + u]);
            }
            rowSum[c] = sum;
        }
        // Computed once for the initial order[]. Kept up-to-date afterward in the loop.
        minLACutProfile(cooccurrence, numColors, order, cut);
        boolean moved = true;
        for (int sweep = 0; sweep < MINLA_MAX_SWEEPS && moved; ++sweep) {
            moved = false;
            for (int at = 0; at < numColors; ++at) {
                final int bestJ = minLABestSlot(cooccurrence, numColors, at, cut, order, rowSum);
                if (bestJ != at) {  // insert: shift only the affected sub-range
                    final int color = order[at];  // read before the shift clobbers it
                    if (bestJ > at) {
                        System.arraycopy(order, at + 1, order, at, bestJ - at);
                    } else {
                        System.arraycopy(order, bestJ, order, bestJ + 1, at - bestJ);
                    }
                    order[bestJ] = color;
                    minLACutProfile(cooccurrence, numColors, order, cut);
                    moved = true;
                }
            }
        }
    }

    /**
     * Refines the color order already in 'palette' and writes it back.
     *
     * @libwebp src/utils/palette.c PaletteMinLARefineColors
     */
    static void paletteMinLARefineColors(Picture pic, int[] paletteIn, int numColors, int[] palette) {
        final var cooccurrence = new int[numColors * numColors];
        final var order = new int[MAX_PALETTE_SIZE];
        coOccurrenceBuild(pic, paletteIn, numColors, cooccurrence);
        for (int i = 0; i < numColors; ++i) {
            order[i] = Palette.searchColorNoIdx(paletteIn, palette[i], numColors) & 0xff;
        }
        paletteMinLARefine(cooccurrence, numColors, order);
        for (int i = 0; i < numColors; ++i) {
            palette[i] = paletteIn[order[i]];
        }
    }

    /**
     * @libwebp src/utils/palette.c PaletteSortModifiedZeng
     */
    static void paletteSortModifiedZeng(Picture pic, int[] paletteIn, int numColors, boolean doMinLa, int[] palette) {
        // TODO(vrabaud) check whether one color images should use palette or not.
        if (numColors > 1) {
            // Build the co-occurrence matrix.
            final var cooccurrence = new int[numColors * numColors];
            coOccurrenceBuild(pic, paletteIn, numColors, cooccurrence);
            final int[] order = zengOrder(cooccurrence, numColors);
            if (doMinLa) {
                paletteMinLARefine(cooccurrence, numColors, order);
            }
            // Re-map the palette.
            for (int i = 0; i < numColors; ++i) {
                palette[i] = paletteIn[order[i]];
            }
        }
    }

    /**
     * Initialize the mapping list with the two best indices, then append or prepend the remaining indices one at a time.
     *
     * @return the order of the palette indices
     * @libwebp src/utils/palette.c part of PaletteSortModifiedZeng
     */
    private static int[] zengOrder(int[] cooccurrence, int numColors) {
        final var remapping = new int[MAX_PALETTE_SIZE];
        final int max = coOccurrenceFindMax(cooccurrence, numColors);
        remapping[0] = max & 0xff;
        remapping[1] = (max >> 8) & 0xff;
        // We need to append and prepend to the list of remapping. To this end, we actually define the next start/end of
        // the list as indices in a vector (with a wrap around when the end is reached).
        int first = 0;
        int last = 1;
        int numSums = numColors - 2;  // -2 because we know the first two values
        if (numSums > 0) {
            // struct Sum { uint8_t index; uint32_t sum; } sums[]
            final var sumIndex = new int[MAX_PALETTE_SIZE];
            final var sumValue = new int[MAX_PALETTE_SIZE];
            // Initialize the sums with the first two remappings and find the best one
            int bestSum = 0;
            sumIndex[0] = 0;
            sumValue[0] = 0;
            int j = 0;
            for (int i = 0; i < numColors; ++i) {
                if (i != remapping[0] && i != remapping[1]) {
                    sumIndex[j] = i;
                    sumValue[j] = cooccurrence[i * numColors + remapping[0]] + cooccurrence[i * numColors + remapping[1]];
                    if (Integer.compareUnsigned(sumValue[j], sumValue[bestSum]) > 0) {
                        bestSum = j;
                    }
                    ++j;
                }
            }
            while (numSums > 0) {
                final int bestIndex = sumIndex[bestSum];
                // Compute delta to know if we need to prepend or append the best index.
                int delta = 0;
                final int n = numColors - numSums;
                for (int k = 0; k < n; ++k) {
                    final int lJ = remapping[(first + k) % numColors];
                    delta += (n - 1 - 2 * k) * cooccurrence[bestIndex * numColors + lJ];
                }
                if (delta > 0) {
                    first = (first == 0) ? numColors - 1 : first - 1;
                    remapping[first] = bestIndex;
                } else {
                    ++last;
                    remapping[last] = bestIndex;
                }
                // Remove best_sum from sums.
                sumIndex[bestSum] = sumIndex[numSums - 1];
                sumValue[bestSum] = sumValue[numSums - 1];
                --numSums;
                // Update all the sums and find the best one.
                bestSum = 0;
                for (int i = 0; i < numSums; ++i) {
                    sumValue[i] += cooccurrence[bestIndex * numColors + sumIndex[i]];
                    if (Integer.compareUnsigned(sumValue[i], sumValue[bestSum]) > 0) {
                        bestSum = i;
                    }
                }
            }
        }
        final var order = new int[MAX_PALETTE_SIZE];
        for (int i = 0; i < numColors; ++i) {
            order[i] = remapping[(first + i) % numColors];
        }
        return order;
    }

    /**
     * Sorts the palette according to the criterion defined by 'method'. 'palette_sorted' is the input palette sorted
     * using std::sort. 'palette' is the output palette.
     *
     * @libwebp src/utils/palette.c PaletteSort
     */
    public static void paletteSort(int method, Picture pic, int[] paletteSorted, int numColors, int[] palette) {
        if (numColors == 1) {
            palette[0] = paletteSorted[0];
        } else {
            switch (method) {
                case K_SORTED_DEFAULT -> {
                    if (paletteSorted[0] == 0 && numColors > 17) {
                        System.arraycopy(paletteSorted, 1, palette, 0, numColors - 1);
                        palette[numColors - 1] = 0;
                    } else {
                        System.arraycopy(paletteSorted, 0, palette, 0, numColors);
                    }
                }
                case K_MINIMIZE_DELTA -> paletteSortMinimizeDeltas(paletteSorted, numColors, palette);
                case K_MODIFIED_ZENG, K_MIN_LA_FROM_ZENG -> paletteSortModifiedZeng(pic, paletteSorted, numColors,
                        method == K_MIN_LA_FROM_ZENG, palette);
                case K_MIN_LA_FROM_DELTA -> {
                    paletteSortMinimizeDeltas(paletteSorted, numColors, palette);
                    paletteMinLARefineColors(pic, paletteSorted, numColors, palette);
                }
                default -> throw new IllegalArgumentException("Unknown palette sorting " + method);
            }
        }
    }
}
