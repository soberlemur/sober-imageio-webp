/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2012, 2016 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/predictor_enc.c, src/enc/vp8li_enc.h. In this repository libwebp's COPYING, PATENTS
 * and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause
 * license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.encode.Progress;
import com.soberlemur.webp.internal.lossless.dsp.Entropy;
import com.soberlemur.webp.internal.lossless.dsp.Predictors;
import com.soberlemur.webp.internal.lossless.dsp.VectorOps;

import java.util.Arrays;

import static com.soberlemur.webp.internal.FormatConstants.ARGB_BLACK;
import static com.soberlemur.webp.internal.FormatConstants.MIN_TRANSFORM_BITS;
import static com.soberlemur.webp.internal.FormatConstants.NUM_TRANSFORM_BITS;
import static com.soberlemur.webp.internal.lossless.HistogramClustering.subSampleSize;
import static com.soberlemur.webp.internal.lossless.dsp.FastLog.LOG_2_PRECISION_BITS;
import static com.soberlemur.webp.internal.lossless.dsp.FastLog.divRound;

/**
 * The predictor (spatial) transform: finds the best predictor for each tile and the best sampling of the predictor
 * image, then converts the image to residuals.
 * <p>
 * The scratch memory {@code argb_scratch} of C holds two rows of {@code width + 1} pixels followed by the max_diffs
 * bytes; here they are the {@link Scratch} rows and byte arrays. Nothing reads across them (docs/DESIGN.md §3.3).
 */
public final class PredictorTransform {

    /** maximum value of 'transform_bits' in VP8LEncoder. */
    public static final int MAX_TRANSFORM_BITS = MIN_TRANSFORM_BITS + (1 << NUM_TRANSFORM_BITS) - 1;

    private static final int HISTO_SIZE = 4 * 256;
    private static final long K_SPATIAL_PREDICTOR_BIAS = 15L << LOG_2_PRECISION_BITS;
    private static final int K_PRED_LOW_EFFORT = 11;
    private static final int K_NUM_PRED_MODES = 14;

    /**
     * The scratch memory for argb rows (used for prediction): two rows of width + 1 pixels, and two rows of max_diffs.
     */
    public static final class Scratch {
        private final int width;
        private final int[] rows;
        private final byte[] maxDiffs;

        public Scratch(int width) {
            this.width = width;
            this.rows = new int[(width + 1) * 2];
            this.maxDiffs = new byte[width * 2];
        }

        /**
         * @return the image width the scratch rows are sized for
         */
        public int width() {
            return width;
        }
    }

    /**
     * The 4-bit mask of planes to consider and the first predictor mode to try.
     */
    record PlaneDiff(int diffMask, int minMode) {
    }

    /**
     * The best predictor image and its sampling bits.
     */
    private record BestPredictors(int bits, int[] modes) {
    }

    private PredictorTransform() {
        // static algorithms only
    }

    /**
     * Compute a bias for prediction entropy using a global heuristic to favor values closer to 0. Hence the final
     * negative sign. 'exp_val' has a scaling factor of 1/100.
     *
     * @libwebp src/enc/predictor_enc.c PredictionCostBias
     */
    static long predictionCostBias(int[] counts, int offset, long weight0, long expValIn) {
        final int significantSymbols = 256 >> 4;
        final long expDecayFactor = 6;  // has a scaling factor of 1/10
        long bits = (weight0 * Integer.toUnsignedLong(counts[offset])) << LOG_2_PRECISION_BITS;
        long expVal = expValIn << LOG_2_PRECISION_BITS;
        for (int i = 1; i < significantSymbols; ++i) {
            bits += divRound(expVal * Integer.toUnsignedLong(counts[offset + i] + counts[offset + 256 - i]), 100);
            expVal = divRound(expDecayFactor * expVal, 10);
        }
        return -divRound(bits, 10);
    }

    /**
     * @libwebp src/enc/predictor_enc.c PredictionCostSpatialHistogram
     */
    static long predictionCostSpatialHistogram(int[] accumulated, int accumulatedOffset, int[] tile, int tileOffset, int mode,
            int leftMode, int aboveMode, int diffMask) {
        long retval = 0;
        for (int i = 0; i < 4; ++i) {
            if (((diffMask >> i) & 1) != 0) {
                final long kExpValue = 94;
                retval += predictionCostBias(tile, tileOffset + i * 256, 1, kExpValue);
                // Compute the new cost if 'tile' is added to 'accumulate' but also add the cost of the current histogram
                // to guide the spatial predictor selection. Basically, favor low entropy, locally and globally.
                retval += Entropy.combinedShannonEntropy(tile, tileOffset + i * 256, accumulated, accumulatedOffset + i * 256);
            }
        }
        // Favor keeping the areas locally similar.
        if (mode == leftMode) {
            retval -= K_SPATIAL_PREDICTOR_BIAS;
        }
        if (mode == aboveMode) {
            retval -= K_SPATIAL_PREDICTOR_BIAS;
        }
        return retval;
    }

    /**
     * @libwebp src/enc/predictor_enc.c UpdateHisto
     */
    static void updateHisto(int[] histoArgb, int histoOffset, int[] residuals, int maxX, int diffMask) {
        for (int plane = 0; plane < 4; ++plane) {
            if (((diffMask >> plane) & 1) != 0) {
                final int histo = histoOffset + plane * 256;
                final int shift = (3 - plane) * 8;
                for (int x = 0; x < maxX; ++x) {
                    ++histoArgb[histo + ((residuals[x] >>> shift) & 0xff)];
                }
            }
        }
    }

    /**
     * Returns a 4-bit mask (bit 0 = Alpha, 1 = Red, 2 = Green, 3 = Blue) where bit i is set if plane i is non-constant
     * and must be included in residual histograms and entropy calculations. min_mode is 1 if predictor mode 0
     * (ARGB_BLACK) must be skipped, or 0 otherwise.
     *
     * @libwebp src/enc/predictor_enc.c GetPlaneDiffMask
     */
    static PlaneDiff planeDiffMask(int[] argb, int width, int height, int maxQuantization, boolean exact) {
        final int n = width * height;
        final int first = argb[0];
        PlaneDiff result;
        // In near-lossless mode, GetResidual() modifies pixels in-place based on local smoothness, so an initially
        // constant plane may not remain constant.
        if (maxQuantization > 1) {
            result = new PlaneDiff(0xf, 0);
        } else {
            int hasDiff = 0;
            for (int i = 1; i < n; ++i) {
                hasDiff |= argb[i] ^ first;
            }
            if (!exact && (hasDiff & 0xff000000) == 0 && (first & 0xff000000) == 0) {
                // When !exact, GetResidual() zeroes RGB residuals on transparent pixels (alpha == 0) and overwrites their
                // RGB values with the prediction. Alpha is constantly 0: all RGB residuals are forced to 0 and alpha is
                // constant. Skip mode 0 (which predicts alpha = 0xff) and all planes.
                result = new PlaneDiff(0, 1);
            } else {
                if (!exact && (hasDiff & 0xff000000) != 0) {
                    // Alpha varies, so some pixels have alpha == 0 and others have alpha != 0. A constant RGB channel
                    // remains constant after transparent pixel cleanup only if its constant value is 0 (and mode 0 is
                    // also fine since ARGB_BLACK has RGB == 0).
                    hasDiff |= first & 0x00ffffff;
                }
                result = diffMaskOf(hasDiff, first);
            }
        }
        return result;
    }

    /**
     * @libwebp src/enc/predictor_enc.c part of GetPlaneDiffMask
     */
    private static PlaneDiff diffMaskOf(int hasDiff, int first) {
        int diffMask = 0;
        if ((hasDiff & 0xff000000) != 0) {
            diffMask |= 1;
        }
        if ((hasDiff & 0x00ff0000) != 0) {
            diffMask |= 2;
        }
        if ((hasDiff & 0x0000ff00) != 0) {
            diffMask |= 4;
        }
        if ((hasDiff & 0x000000ff) != 0) {
            diffMask |= 8;
        }
        // For a constant plane i, predictors 1..13 predict from neighboring pixels and yield 0 residuals everywhere
        // (except at (0, 0)), whereas mode 0 predicts ARGB_BLACK on interior pixels (x > 0, y > 0). If the constant plane
        // value differs from ARGB_BLACK, skip mode 0 so it cannot be selected and pollute the constant plane with
        // non-zero residuals.
        int minMode = 0;
        for (int i = 0; i < 4; ++i) {
            if (((diffMask >> i) & 1) == 0) {
                final int mask = 0xff000000 >>> (8 * i);
                if ((first & mask) != (ARGB_BLACK & mask)) {
                    minMode = 1;
                }
            }
        }
        return new PlaneDiff(diffMask, minMode);
    }

    /**
     * @libwebp src/enc/predictor_enc.c PredictBatch
     */
    static void predictBatch(int mode, int start, int y, int pixels, int[] rows, int current, int upper, int[] out, int outOffset) {
        int xStart = start;
        int numPixels = pixels;
        int outPos = outOffset;
        if (xStart == 0) {
            if (y == 0) {
                // ARGB_BLACK.
                Predictors.predictorSub(0, rows, current, rows, upper, 1, out, outPos);
            } else {
                // Top one.
                Predictors.predictorSub(2, rows, current, rows, upper, 1, out, outPos);
            }
            ++xStart;
            ++outPos;
            --numPixels;
        }
        if (y == 0) {
            // Left one.
            Predictors.predictorSub(1, rows, current + xStart, rows, upper, numPixels, out, outPos);
        } else {
            Predictors.predictorSub(mode, rows, current + xStart, rows, upper + xStart, numPixels, out, outPos);
        }
    }

    /**
     * Residual histograms of all the predictor modes at all samplings, accumulated residual histograms and predictor
     * histograms (the raw_data of C).
     */
    private static final class TileStats {
        private final int[] allArgb;
        private final int[] allAccumulatedArgb;
        private final int[] allPredHistos;
        private final int[][] allModes;

        TileStats(int maxSubsamplingIndex, int[][] allModes) {
            allArgb = new int[(maxSubsamplingIndex + 1) * K_NUM_PRED_MODES * HISTO_SIZE];
            allAccumulatedArgb = new int[(maxSubsamplingIndex + 1) * HISTO_SIZE];
            allPredHistos = new int[(maxSubsamplingIndex + 1) * K_NUM_PRED_MODES];
            this.allModes = allModes;
        }

        /**
         * @libwebp src/enc/predictor_enc.c GetHistoArgb
         */
        static int histoArgb(int subsamplingIndex, int mode) {
            return (subsamplingIndex * K_NUM_PRED_MODES + mode) * HISTO_SIZE;
        }

        /**
         * @libwebp src/enc/predictor_enc.c GetAccumulatedHisto
         */
        static int accumulatedHisto(int subsamplingIndex) {
            return subsamplingIndex * HISTO_SIZE;
        }
    }

    /**
     * Find and store the best predictor for a tile at subsampling 'subsampling_index'.
     *
     * @libwebp src/enc/predictor_enc.c GetBestPredictorForTile
     */
    private static void bestPredictorForTile(TileStats stats, int subsamplingIndex, int tileX, int tileY, int tilesPerRow,
            int minMode, int diffMask) {
        final int accumulatedArgb = TileStats.accumulatedHisto(subsamplingIndex);
        final int[] modes = stats.allModes[subsamplingIndex];
        final int predHistos = subsamplingIndex * K_NUM_PRED_MODES;
        // Prediction modes of the left and above neighbor tiles.
        final int leftMode = (tileX > 0) ? (modes[tileY * tilesPerRow + tileX - 1] >> 8) & 0xff : 0xff;
        final int aboveMode = (tileY > 0) ? (modes[(tileY - 1) * tilesPerRow + tileX] >> 8) & 0xff : 0xff;
        long bestDiff = Long.MAX_VALUE;
        int bestMode = minMode;
        int bestHisto = TileStats.histoArgb(subsamplingIndex, bestMode);
        for (int mode = minMode; mode < K_NUM_PRED_MODES; ++mode) {
            final int histoArgb = TileStats.histoArgb(subsamplingIndex, mode);
            final long curDiff = predictionCostSpatialHistogram(stats.allAccumulatedArgb, accumulatedArgb, stats.allArgb, histoArgb,
                    mode, leftMode, aboveMode, diffMask);
            if (curDiff < bestDiff) {
                bestHisto = histoArgb;
                bestDiff = curDiff;
                bestMode = mode;
            }
        }
        // Update the accumulated histogram.
        for (int plane = 0; plane < 4; ++plane) {
            if (((diffMask >> plane) & 1) != 0) {
                VectorOps.addVectorEq(stats.allArgb, bestHisto + plane * 256, stats.allAccumulatedArgb, accumulatedArgb + plane * 256,
                        256);
            }
        }
        modes[tileY * tilesPerRow + tileX] = ARGB_BLACK | (bestMode << 8);
        ++stats.allPredHistos[predHistos + bestMode];
    }

    /**
     * Rows of the scratch buffer, swapped while scanning lines: offsets of upper_row and current_row in
     * {@link Scratch#rows}.
     */
    private static final class Rows {
        private int upper;
        private int current;

        Rows(int width) {
            upper = 0;
            current = width + 1;
        }

        void swap() {
            final int tmp = upper;
            upper = current;
            current = tmp;
        }
    }

    /**
     * Computes the residuals for the different predictors. If max_quantization > 1, assumes that near lossless
     * processing will be applied, quantizing residuals to multiples of quantization levels up to max_quantization (the
     * actual quantization level depends on smoothness near the given pixel).
     *
     * @libwebp src/enc/predictor_enc.c ComputeResidualsForTile
     */
    private static void computeResidualsForTile(int width, int height, int tileX, int tileY, int minBits, int updateUpToIndex,
            TileStats stats, Scratch scratch, int[] argb, int maxQuantization, boolean exact, boolean usedSubtractGreen, int minMode,
            int diffMask) {
        final int startX = tileX << minBits;
        final int startY = tileY << minBits;
        final int tileSize = 1 << minBits;
        final int maxY = Math.min(tileSize, height - startY);
        final int maxX = Math.min(tileSize, width - startX);
        // Whether there exist columns just outside the tile.
        final int haveLeft = startX > 0 ? 1 : 0;
        // Position and size of the strip covering the tile and adjacent columns if they exist.
        final int contextStartX = startX - haveLeft;
        final int contextWidth = maxX + haveLeft + (maxX < width - startX ? 1 : 0);
        // Need pointers to be able to swap arrays.
        final var rows = new Rows(width);
        final int[] residuals = new int[1 << MAX_TRANSFORM_BITS];
        for (int mode = minMode; mode < K_NUM_PRED_MODES; ++mode) {
            final int histoArgb = TileStats.histoArgb(0, mode);
            if (startY > 0) {
                // Read the row above the tile which will become the first upper_row. Include a pixel to the left if it
                // exists; include a pixel to the right in all cases (wrapping to the leftmost pixel of the next row if it
                // does not exist).
                System.arraycopy(argb, (startY - 1) * width + contextStartX, scratch.rows, rows.current + contextStartX,
                        maxX + haveLeft + 1);
            }
            for (int relativeY = 0; relativeY < maxY; ++relativeY) {
                final int y = startY + relativeY;
                rows.swap();
                // Read current_row. Include a pixel to the left if it exists; include a pixel to the right in all cases
                // except at the bottom right corner of the image (wrapping to the leftmost pixel of the next row if it
                // does not exist in the current row).
                System.arraycopy(argb, y * width + contextStartX, scratch.rows, rows.current + contextStartX,
                        maxX + haveLeft + (y + 1 < height ? 1 : 0));
                if (maxQuantization > 1 && y >= 1 && y + 1 < height) {
                    NearLosslessResidual.maxDiffsForRow(contextWidth, width, argb, y * width + contextStartX, scratch.maxDiffs,
                            contextStartX, usedSubtractGreen);
                }
                NearLosslessResidual.residual(width, height, scratch.rows, rows.upper, rows.current, scratch.maxDiffs, 0, mode, startX,
                        startX + maxX, y, maxQuantization, exact, usedSubtractGreen, residuals, 0);
                updateHisto(stats.allArgb, histoArgb, residuals, maxX, diffMask);
                for (int subsamplingIndex = 1; subsamplingIndex <= updateUpToIndex; ++subsamplingIndex) {
                    updateHisto(stats.allArgb, TileStats.histoArgb(subsamplingIndex, mode), residuals, maxX, diffMask);
                }
            }
        }
    }

    /**
     * Converts pixels of the image to residuals with respect to predictions. If max_quantization > 1, applies near
     * lossless processing, quantizing residuals to multiples of quantization levels up to max_quantization (the actual
     * quantization level depends on smoothness near the given pixel).
     *
     * @libwebp src/enc/predictor_enc.c CopyImageWithPrediction
     */
    private static void copyImageWithPrediction(int width, int height, int bits, int[] modes, Scratch scratch, int[] argb,
            boolean lowEffort, int maxQuantization, boolean exact, boolean usedSubtractGreen) {
        final int tilesPerRow = subSampleSize(width, bits);
        final var rows = new Rows(width);
        int currentMaxDiffs = 0;
        int lowerMaxDiffs = width;
        for (int y = 0; y < height; ++y) {
            rows.swap();
            System.arraycopy(argb, y * width, scratch.rows, rows.current, width + (y + 1 < height ? 1 : 0));
            if (lowEffort) {
                predictBatch(K_PRED_LOW_EFFORT, 0, y, width, scratch.rows, rows.current, rows.upper, argb, y * width);
            } else {
                if (maxQuantization > 1) {
                    // Compute max_diffs for the lower row now, because that needs the contents of argb for the current
                    // row, which we will overwrite with residuals before proceeding with the next row.
                    final int tmp8 = currentMaxDiffs;
                    currentMaxDiffs = lowerMaxDiffs;
                    lowerMaxDiffs = tmp8;
                    if (y + 2 < height) {
                        NearLosslessResidual.maxDiffsForRow(width, width, argb, (y + 1) * width, scratch.maxDiffs, lowerMaxDiffs,
                                usedSubtractGreen);
                    }
                }
                for (int x = 0; x < width;) {
                    final int mode = (modes[(y >> bits) * tilesPerRow + (x >> bits)] >> 8) & 0xff;
                    final int xEnd = Math.min(x + (1 << bits), width);
                    NearLosslessResidual.residual(width, height, scratch.rows, rows.upper, rows.current, scratch.maxDiffs, currentMaxDiffs,
                            mode, x, xEnd, y, maxQuantization, exact, usedSubtractGreen, argb, y * width + x);
                    x = xEnd;
                }
            }
        }
    }

    /**
     * Checks whether 'image' can be subsampled by finding the biggest power of 2 squares (defined by 'best_bits') of
     * uniform value it is made out of.
     *
     * @return the best bits
     * @libwebp src/enc/predictor_enc.c VP8LOptimizeSampling
     */
    public static int optimizeSampling(int[] image, int fullWidth, int fullHeight, int bits, int maxBits) {
        final int width = subSampleSize(fullWidth, bits);
        final int height = subSampleSize(fullHeight, bits);
        int bestBits = bits;
        // Check rows first.
        boolean rowsGood = true;
        while (rowsGood && bestBits < maxBits) {
            final int newSquareSize = 1 << (bestBits + 1 - bits);
            final int squareSize = 1 << (bestBits - bits);
            for (int y = 0; rowsGood && y + squareSize < height; y += newSquareSize) {
                // Check the first lines of consecutive line groups.
                rowsGood = Arrays.equals(image, y * width, y * width + width, image, (y + squareSize) * width,
                        (y + squareSize) * width + width);
            }
            if (rowsGood) {
                ++bestBits;
            }
        }
        if (bestBits != bits) {
            // Check columns.
            while (bestBits > bits && !columnsUniform(image, width, height, 1 << (bestBits - bits))) {
                --bestBits;
            }
            if (bestBits != bits) {
                // Subsample the image.
                final int oldWidth = width;
                final int squareSize = 1 << (bestBits - bits);
                final int newWidth = subSampleSize(fullWidth, bestBits);
                final int newHeight = subSampleSize(fullHeight, bestBits);
                for (int y = 0; y < newHeight; ++y) {
                    for (int x = 0; x < newWidth; ++x) {
                        image[y * newWidth + x] = image[squareSize * (y * oldWidth + x)];
                    }
                }
            }
        }
        return bestBits;
    }

    /**
     * @libwebp src/enc/predictor_enc.c part of VP8LOptimizeSampling
     */
    private static boolean columnsUniform(int[] image, int width, int height, int squareSize) {
        boolean isGood = true;
        for (int y = 0; isGood && y < height; ++y) {
            for (int x = 0; isGood && x < width; x += squareSize) {
                final int end = Math.min(x + squareSize, width);
                for (int i = x + 1; isGood && i < end; ++i) {
                    isGood = image[y * width + i] == image[y * width + x];
                }
            }
        }
        return isGood;
    }

    /**
     * Computes the best predictor image. Finds the best predictors per tile. Once done, finds the best predictor image
     * sampling. A tile is a square of side 2^min_bits pixels; a super-tile of a tile is a square of side 2^bits pixels
     * with bits in [min_bits+1, max_bits]; the max-tile of a tile is the square of 2^max_bits pixels containing it (if
     * this max-tile crosses the border of an image, it is cropped). The tiles are processed in a zigzag order to
     * complete the super-tiles as soon as possible. When computing the residuals for a tile, the histogram of the above
     * super-tile is updated. If this super-tile is finished, its histogram is used to update the histogram of the next
     * super-tile and so on up to the max-tile.
     *
     * @param allModes the predictor images of every sampling from min_bits to max_bits
     * @return the best bits and predictor image
     * @libwebp src/enc/predictor_enc.c GetBestPredictorsAndSubSampling
     */
    private static BestPredictors bestPredictorsAndSubSampling(int width, int height, int minBits, int maxBits, Scratch scratch, int[] argb,
            int maxQuantization, boolean exact, boolean usedSubtractGreen, PlaneDiff planeDiff, Progress progress, int percentRange,
            int[][] allModes) throws WebPEncodingException {
        final int minMode = planeDiff.minMode();
        final int diffMask = planeDiff.diffMask();
        final int tilesPerRow = subSampleSize(width, minBits);
        final int tilesPerCol = subSampleSize(height, minBits);
        final int maxSubsamplingIndex = maxBits - minBits;
        final var stats = new TileStats(maxSubsamplingIndex, allModes);
        final int maxTileSize = 1 << maxSubsamplingIndex;  // in tile size
        final int percentStart = progress.percent();
        // When using the residuals of a tile for its super-tiles, you can either:
        // - use each residual to update the histogram of the super-tile, with a cost of 4 * (1<<n)^2 increment operations
        //   (4 for the number of channels, and (1<<n)^2 for the number of pixels in the tile)
        // - use the histogram of the tile to update the histogram of the super-tile, with a cost of HISTO_SIZE (1024)
        // The first method is therefore faster until n==4. 'update_up_to_index' defines the maximum subsampling_index for
        // which the residuals should be individually added to the super-tile histogram.
        final int updateUpToIndex = Math.max(Math.min(4, maxBits), minBits) - minBits;
        // Coordinates in the max-tile in tile units.
        int localTileX = 0;
        int localTileY = 0;
        int maxTileX = 0;
        int maxTileY = 0;
        int tileX = 0;
        int tileY = 0;
        while (tileY < tilesPerCol) {
            computeResidualsForTile(width, height, tileX, tileY, minBits, updateUpToIndex, stats, scratch, argb, maxQuantization, exact,
                    usedSubtractGreen, minMode, diffMask);
            final int subsamplingIndex = updateSuperTiles(stats, width, minBits, maxSubsamplingIndex, updateUpToIndex, tileX, tileY,
                    tilesPerRow, tilesPerCol, localTileX, localTileY, minMode, diffMask);
            resetFinishedHistograms(stats, subsamplingIndex, minMode, diffMask);
            if (subsamplingIndex == maxSubsamplingIndex) {
                // If a new max-tile is started.
                if (tileX == (tilesPerRow - 1)) {
                    maxTileX = 0;
                    ++maxTileY;
                } else {
                    ++maxTileX;
                }
                localTileX = 0;
                localTileY = 0;
            } else {
                // Proceed with the Z traversal.
                int coordX = localTileX >>> subsamplingIndex;
                int coordY = localTileY >>> subsamplingIndex;
                if (tileX == (tilesPerRow - 1) && coordX % 2 == 0) {
                    ++coordY;
                } else if (coordX % 2 == 0) {
                    ++coordX;
                } else {
                    // Z traversal.
                    ++coordY;
                    --coordX;
                }
                localTileX = coordX << subsamplingIndex;
                localTileY = coordY << subsamplingIndex;
            }
            tileX = maxTileX * maxTileSize + localTileX;
            tileY = maxTileY * maxTileSize + localTileY;
            if (tileX == 0) {
                progress.report(percentStart + Integer.divideUnsigned(percentRange * tileY, tilesPerCol));
            }
        }
        return bestSampling(stats, width, height, minBits, maxSubsamplingIndex, diffMask);
    }

    /**
     * Update all the super-tiles that are complete.
     *
     * @return the index of the last finished super-tile
     * @libwebp src/enc/predictor_enc.c part of GetBestPredictorsAndSubSampling
     */
    private static int updateSuperTiles(TileStats stats, int width, int minBits, int maxSubsamplingIndex, int updateUpToIndex,
            int tileX, int tileY, int tilesPerRow, int tilesPerCol, int localTileX, int localTileY, int minMode, int diffMask) {
        int subsamplingIndex = 0;
        while (true) {
            final int superTileX = tileX >>> subsamplingIndex;
            final int superTileY = tileY >>> subsamplingIndex;
            final int superTilesPerRow = subSampleSize(width, minBits + subsamplingIndex);
            bestPredictorForTile(stats, subsamplingIndex, superTileX, superTileY, superTilesPerRow, minMode, diffMask);
            if (subsamplingIndex == maxSubsamplingIndex) {
                break;
            }
            // Update the following super-tile histogram if it has not been updated yet.
            ++subsamplingIndex;
            if (subsamplingIndex > updateUpToIndex && subsamplingIndex <= maxSubsamplingIndex) {
                for (int mode = minMode; mode < K_NUM_PRED_MODES; ++mode) {
                    final int src = TileStats.histoArgb(subsamplingIndex - 1, mode);
                    final int dst = TileStats.histoArgb(subsamplingIndex, mode);
                    for (int plane = 0; plane < 4; ++plane) {
                        if (((diffMask >> plane) & 1) != 0) {
                            VectorOps.addVectorEq(stats.allArgb, src + plane * 256, stats.allArgb, dst + plane * 256, 256);
                        }
                    }
                }
            }
            // Check whether the super-tile is not complete (if the smallest tile is not at the end of a line/column or at
            // the beginning of a super-tile of size (1 << subsampling_index)).
            final boolean xDone = tileX == (tilesPerRow - 1) || (localTileX + 1) % (1 << subsamplingIndex) == 0;
            final boolean yDone = tileY == (tilesPerCol - 1) || (localTileY + 1) % (1 << subsamplingIndex) == 0;
            if (!(xDone && yDone)) {
                --subsamplingIndex;
                // subsampling_index now is the index of the last finished super-tile.
                break;
            }
        }
        return subsamplingIndex;
    }

    /**
     * Reset all the histograms belonging to finished tiles.
     *
     * @libwebp src/enc/predictor_enc.c part of GetBestPredictorsAndSubSampling
     */
    private static void resetFinishedHistograms(TileStats stats, int subsamplingIndex, int minMode, int diffMask) {
        if (diffMask == 0xf) {
            // If all planes are used, we can just zero the whole buffer.
            Arrays.fill(stats.allArgb, 0, HISTO_SIZE * K_NUM_PRED_MODES * (subsamplingIndex + 1), 0);
        } else {
            for (int s = 0; s <= subsamplingIndex; ++s) {
                for (int mode = minMode; mode < K_NUM_PRED_MODES; ++mode) {
                    final int histo = TileStats.histoArgb(s, mode);
                    for (int plane = 0; plane < 4; ++plane) {
                        if (((diffMask >> plane) & 1) != 0) {
                            Arrays.fill(stats.allArgb, histo + plane * 256, histo + plane * 256 + 256, 0);
                        }
                    }
                }
            }
        }
    }

    /**
     * Figure out the best sampling, then optimize its predictor image.
     *
     * @return the best bits and predictor image
     * @libwebp src/enc/predictor_enc.c part of GetBestPredictorsAndSubSampling
     */
    private static BestPredictors bestSampling(TileStats stats, int width, int height, int minBits, int maxSubsamplingIndex, int diffMask) {
        long bestCost = Long.MAX_VALUE;
        int bestBits = 0;
        int[] bestMode = null;
        for (int subsamplingIndex = 0; subsamplingIndex <= maxSubsamplingIndex; ++subsamplingIndex) {
            final int accumulated = TileStats.accumulatedHisto(subsamplingIndex);
            long cost = Entropy.shannonEntropy(stats.allPredHistos, subsamplingIndex * K_NUM_PRED_MODES, K_NUM_PRED_MODES);
            for (int plane = 0; plane < 4; ++plane) {
                if (((diffMask >> plane) & 1) != 0) {
                    cost += Entropy.shannonEntropy(stats.allAccumulatedArgb, accumulated + plane * 256, 256);
                }
            }
            if (cost < bestCost) {
                bestCost = cost;
                bestBits = minBits + subsamplingIndex;
                bestMode = stats.allModes[subsamplingIndex];
            }
        }
        return new BestPredictors(optimizeSampling(bestMode, width, height, bestBits, MAX_TRANSFORM_BITS), bestMode);
    }

    /**
     * Finds the best predictor for each tile, and converts the image to residuals with respect to predictions. If
     * near_lossless_quality < 100, applies near lossless processing, shaving off more bits of residuals for lower
     * qualities.
     *
     * @param image receives the predictor image
     * @return the best bits
     * @libwebp src/enc/predictor_enc.c VP8LResidualImage
     */
    public static int residualImage(int width, int height, int minBits, int maxBits, boolean lowEffort, int[] argb, Scratch scratch,
            int[] image, int nearLosslessQuality, boolean exact, boolean usedSubtractGreen, Progress progress, int percentRange)
            throws WebPEncodingException {
        final int percentStart = progress.percent();
        final int maxQuantization = 1 << nearLosslessBits(nearLosslessQuality);
        int bestBits;
        if (lowEffort) {
            final int tilesPerRow = subSampleSize(width, maxBits);
            final int tilesPerCol = subSampleSize(height, maxBits);
            Arrays.fill(image, 0, tilesPerRow * tilesPerCol, ARGB_BLACK | (K_PRED_LOW_EFFORT << 8));
            bestBits = maxBits;
        } else {
            // Allocate data to try all samplings from min_bits to max_bits.
            final PlaneDiff planeDiff = planeDiffMask(argb, width, height, maxQuantization, exact);
            final var allModes = new int[maxBits - minBits + 1][];
            for (int bits = minBits; bits <= maxBits; ++bits) {
                allModes[bits - minBits] = new int[subSampleSize(width, bits) * subSampleSize(height, bits)];
            }
            // Find the best sampling.
            final BestPredictors best = bestPredictorsAndSubSampling(width, height, minBits, maxBits, scratch, argb, maxQuantization,
                    exact, usedSubtractGreen, planeDiff, progress, percentRange, allModes);
            bestBits = best.bits();
            // Keep the best predictor image.
            System.arraycopy(best.modes(), 0, image, 0, subSampleSize(width, bestBits) * subSampleSize(height, bestBits));
        }
        copyImageWithPrediction(width, height, bestBits, image, scratch, argb, lowEffort, maxQuantization, exact, usedSubtractGreen);
        progress.report(percentStart + percentRange);
        return bestBits;
    }

    /**
     * Converts near lossless quality into max number of bits shaved off: 100 -> 0, 80..99 -> 1, 60..79 -> 2, 40..59 ->
     * 3, 20..39 -> 4, 0..19 -> 5.
     *
     * @libwebp src/dsp/lossless_common.h VP8LNearLosslessBits
     */
    static int nearLosslessBits(int nearLosslessQuality) {
        return 5 - nearLosslessQuality / 20;
    }
}
