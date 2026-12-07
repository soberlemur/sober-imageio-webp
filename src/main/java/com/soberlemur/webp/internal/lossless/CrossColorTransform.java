/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2016 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/predictor_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are
 * in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.encode.Progress;
import com.soberlemur.webp.internal.lossless.dsp.ColorTransformDsp;
import com.soberlemur.webp.internal.lossless.dsp.Entropy;
import com.soberlemur.webp.internal.lossless.dsp.Multipliers;

import static com.soberlemur.webp.internal.lossless.HistogramClustering.subSampleSize;
import static com.soberlemur.webp.internal.lossless.PredictorTransform.MAX_TRANSFORM_BITS;
import static com.soberlemur.webp.internal.lossless.dsp.FastLog.LOG_2_PRECISION_BITS;

/**
 * The cross-color (color space) transform: finds per tile the multipliers that decorrelate red and blue from green.
 */
public final class CrossColorTransform {

    private static final long LOCAL_SIMILARITY_BONUS = 3L << LOG_2_PRECISION_BITS;
    private static final int K_GREEN_RED_TO_BLUE_NUM_AXIS = 8;
    private static final int K_GREEN_RED_TO_BLUE_MAX_ITERS = 7;
    private static final int[][] K_OFFSET = { { 0, -1 }, { 0, 1 }, { -1, 0 }, { 1, 0 }, { -1, -1 }, { -1, 1 }, { 1, -1 }, { 1, 1 } };
    // Must stay positive and non-increasing: skip_delta below assumes a value never recurs once a smaller one has been
    // tried, and uses -1 as "none".
    private static final int[] K_DELTA_LUT = { 16, 16, 8, 4, 2, 2, 2 };

    private CrossColorTransform() {
        // static algorithms only
    }

    /**
     * @libwebp src/enc/predictor_enc.c MultipliersClear
     */
    static void multipliersClear(Multipliers m) {
        m.greenToRed(0);
        m.greenToBlue(0);
        m.redToBlue(0);
    }

    /**
     * @libwebp src/enc/predictor_enc.c ColorCodeToMultipliers
     */
    static void colorCodeToMultipliers(int colorCode, Multipliers m) {
        m.greenToRed(colorCode & 0xff);
        m.greenToBlue((colorCode >> 8) & 0xff);
        m.redToBlue((colorCode >> 16) & 0xff);
    }

    /**
     * @libwebp src/enc/predictor_enc.c MultipliersToColorCode
     */
    static int multipliersToColorCode(Multipliers m) {
        return 0xff000000 | (m.redToBlue() << 16) | (m.greenToBlue() << 8) | m.greenToRed();
    }

    /**
     * Favor low entropy, locally and globally. Favor small absolute values for PredictionCostSpatial.
     *
     * @libwebp src/enc/predictor_enc.c PredictionCostCrossColor
     */
    private static long predictionCostCrossColor(int[] accumulated, int[] counts) {
        final long kExpValue = 240;
        return Entropy.combinedShannonEntropy(counts, 0, accumulated, 0) + PredictorTransform.predictionCostBias(counts, 0, 3, kExpValue);
    }

    /**
     * A tile of the image: offset of its first pixel, stride, width and height.
     */
    private record Tile(int[] argb, int offset, int stride, int width, int height) {
    }

    /**
     * @libwebp src/enc/predictor_enc.c GetPredictionCostCrossColorRed
     */
    private static long predictionCostCrossColorRed(Tile tile, Multipliers prevX, Multipliers prevY, int greenToRed,
            int[] accumulatedRedHisto) {
        final var histo = new int[256];
        ColorTransformDsp.collectColorRedTransforms(tile.argb(), tile.offset(), tile.stride(), tile.width(), tile.height(), greenToRed,
                histo);
        long curDiff = predictionCostCrossColor(accumulatedRedHisto, histo);
        if ((greenToRed & 0xff) == prevX.greenToRed()) {
            // favor keeping the areas locally similar
            curDiff -= LOCAL_SIMILARITY_BONUS;
        }
        if ((greenToRed & 0xff) == prevY.greenToRed()) {
            // favor keeping the areas locally similar
            curDiff -= LOCAL_SIMILARITY_BONUS;
        }
        if (greenToRed == 0) {
            curDiff -= LOCAL_SIMILARITY_BONUS;
        }
        return curDiff;
    }

    /**
     * @libwebp src/enc/predictor_enc.c GetBestGreenToRed
     */
    private static void bestGreenToRed(Tile tile, Multipliers prevX, Multipliers prevY, int quality, int[] accumulatedRedHisto,
            Multipliers bestTx) {
        final int kMaxIters = 4 + ((7 * quality) >> 8);  // in range [4..6]
        int greenToRedBest = 0;
        long bestDiff = predictionCostCrossColorRed(tile, prevX, prevY, greenToRedBest, accumulatedRedHisto);
        for (int iter = 0; iter < kMaxIters; ++iter) {
            // ColorTransformDelta is a 3.5 bit fixed point, so 32 is equal to one in color computation. Having initial
            // delta here as 1 is sufficient to explore the range of (-2, 2).
            final int delta = 32 >> iter;
            // Try a negative and a positive delta from the best known value.
            for (int offset = -delta; offset <= delta; offset += 2 * delta) {
                final int greenToRedCur = offset + greenToRedBest;
                final long curDiff = predictionCostCrossColorRed(tile, prevX, prevY, greenToRedCur, accumulatedRedHisto);
                if (curDiff < bestDiff) {
                    bestDiff = curDiff;
                    greenToRedBest = greenToRedCur;
                }
            }
        }
        bestTx.greenToRed(greenToRedBest & 0xff);
    }

    /**
     * @libwebp src/enc/predictor_enc.c GetPredictionCostCrossColorBlue
     */
    private static long predictionCostCrossColorBlue(Tile tile, Multipliers prevX, Multipliers prevY, int greenToBlue, int redToBlue,
            int[] accumulatedBlueHisto) {
        final var histo = new int[256];
        ColorTransformDsp.collectColorBlueTransforms(tile.argb(), tile.offset(), tile.stride(), tile.width(), tile.height(), greenToBlue,
                redToBlue, histo);
        long curDiff = predictionCostCrossColor(accumulatedBlueHisto, histo);
        // favor keeping the areas locally similar
        curDiff -= similarityBonus(greenToBlue, prevX.greenToBlue(), prevY.greenToBlue());
        curDiff -= similarityBonus(redToBlue, prevX.redToBlue(), prevY.redToBlue());
        return curDiff;
    }

    /**
     * @return the bonus of a multiplier equal to its left or top neighbour, or 0
     * @libwebp src/enc/predictor_enc.c part of GetPredictionCostCrossColorBlue
     */
    private static long similarityBonus(int value, int prevX, int prevY) {
        long bonus = 0;
        if ((value & 0xff) == prevX) {
            bonus += LOCAL_SIMILARITY_BONUS;
        }
        if ((value & 0xff) == prevY) {
            bonus += LOCAL_SIMILARITY_BONUS;
        }
        if (value == 0) {
            bonus += LOCAL_SIMILARITY_BONUS;
        }
        return bonus;
    }

    /**
     * @libwebp src/enc/predictor_enc.c GetBestGreenRedToBlue
     */
    private static void bestGreenRedToBlue(Tile tile, Multipliers prevX, Multipliers prevY, int quality, int[] accumulatedBlueHisto,
            Multipliers bestTx) {
        // Only axis aligned diffs for lower quality.
        int iters = 4;
        if (quality < 25) {
            iters = 1;
        } else if (quality > 50) {
            iters = K_GREEN_RED_TO_BLUE_MAX_ITERS;
        }
        int greenToBlueBest = 0;
        int redToBlueBest = 0;
        // The delta that just found nothing, if any: repeating it would re-probe the same eight points around the same
        // centre for the same result.
        int skipDelta = -1;
        // Initial value at origin:
        long bestDiff = predictionCostCrossColorBlue(tile, prevX, prevY, greenToBlueBest, redToBlueBest, accumulatedBlueHisto);
        for (int iter = 0; iter < iters; ++iter) {
            final int delta = K_DELTA_LUT[iter];
            if (delta != skipDelta) {
                skipDelta = delta;
                for (int axis = 0; axis < K_GREEN_RED_TO_BLUE_NUM_AXIS; ++axis) {
                    final int greenToBlueCur = K_OFFSET[axis][0] * delta + greenToBlueBest;
                    final int redToBlueCur = K_OFFSET[axis][1] * delta + redToBlueBest;
                    final long curDiff = predictionCostCrossColorBlue(tile, prevX, prevY, greenToBlueCur, redToBlueCur,
                            accumulatedBlueHisto);
                    if (curDiff < bestDiff) {
                        bestDiff = curDiff;
                        greenToBlueBest = greenToBlueCur;
                        redToBlueBest = redToBlueCur;
                        skipDelta = -1;
                    }
                }
                if (delta == 2 && greenToBlueBest == 0 && redToBlueBest == 0) {
                    // Further iterations would not help.
                    break;  // out of iter-loop.
                }
            }
        }
        bestTx.greenToBlue(greenToBlueBest & 0xff);
        bestTx.redToBlue(redToBlueBest & 0xff);
    }

    /**
     * @libwebp src/enc/predictor_enc.c GetBestColorTransformForTile
     */
    private static Multipliers bestColorTransformForTile(int tileX, int tileY, int bits, Multipliers prevX, Multipliers prevY,
            int quality, int xsize, int ysize, int[] accumulatedRedHisto, int[] accumulatedBlueHisto, int[] argb) {
        final int maxTileSize = 1 << bits;
        final int tileYOffset = tileY * maxTileSize;
        final int tileXOffset = tileX * maxTileSize;
        final int allXMax = Math.min(tileXOffset + maxTileSize, xsize);
        final int allYMax = Math.min(tileYOffset + maxTileSize, ysize);
        final var tile = new Tile(argb, tileYOffset * xsize + tileXOffset, xsize, allXMax - tileXOffset, allYMax - tileYOffset);
        final var bestTx = new Multipliers();
        multipliersClear(bestTx);
        bestGreenToRed(tile, prevX, prevY, quality, accumulatedRedHisto, bestTx);
        bestGreenRedToBlue(tile, prevX, prevY, quality, accumulatedBlueHisto, bestTx);
        return bestTx;
    }

    /**
     * @libwebp src/enc/predictor_enc.c CopyTileWithColorTransform
     */
    private static void copyTileWithColorTransform(int xsize, int ysize, int tileX, int tileY, int maxTileSize,
            Multipliers colorTransform, int[] argb) {
        final int xscan = Math.min(maxTileSize, xsize - tileX);
        final int yscan = Math.min(maxTileSize, ysize - tileY);
        int row = tileY * xsize + tileX;
        for (int y = 0; y < yscan; ++y) {
            ColorTransformDsp.transformColor(colorTransform, argb, row, xscan);
            row += xsize;
        }
    }

    /**
     * Gather accumulated histogram data; repeated pixels are skipped, as they are handled by backward references.
     *
     * @libwebp src/enc/predictor_enc.c part of VP8LColorSpaceTransform
     */
    private static void accumulateTile(int[] argb, int width, int tileXOffset, int tileYOffset, int allXMax, int allYMax,
            int[] accumulatedRedHisto, int[] accumulatedBlueHisto) {
        for (int y = tileYOffset; y < allYMax; ++y) {
            final int ixEnd = y * width + allXMax;
            for (int ix = y * width + tileXOffset; ix < ixEnd; ++ix) {
                final int pix = argb[ix];
                final boolean repeatedLeft = ix >= 2 && pix == argb[ix - 2] && pix == argb[ix - 1];
                final boolean repeatedUp = ix >= width + 2 && argb[ix - 2] == argb[ix - width - 2]
                        && argb[ix - 1] == argb[ix - width - 1] && pix == argb[ix - width];
                if (!repeatedLeft && !repeatedUp) {
                    ++accumulatedRedHisto[(pix >> 16) & 0xff];
                    ++accumulatedBlueHisto[pix & 0xff];
                }
            }
        }
    }

    /**
     * @param image receives the color transform image
     * @return the best bits of the color transform image
     * @libwebp src/enc/predictor_enc.c VP8LColorSpaceTransform
     */
    public static int colorSpaceTransform(int width, int height, int bits, int quality, int[] argb, int[] image, Progress progress,
            int percentRange) throws WebPEncodingException {
        final int maxTileSize = 1 << bits;
        final int tileXsize = subSampleSize(width, bits);
        final int tileYsize = subSampleSize(height, bits);
        final int percentStart = progress.percent();
        final var accumulatedRedHisto = new int[256];
        final var accumulatedBlueHisto = new int[256];
        final var prevY = new Multipliers();
        Multipliers prevX = new Multipliers();
        multipliersClear(prevY);
        multipliersClear(prevX);
        for (int tileY = 0; tileY < tileYsize; ++tileY) {
            for (int tileX = 0; tileX < tileXsize; ++tileX) {
                final int tileXOffset = tileX * maxTileSize;
                final int tileYOffset = tileY * maxTileSize;
                final int allXMax = Math.min(tileXOffset + maxTileSize, width);
                final int allYMax = Math.min(tileYOffset + maxTileSize, height);
                final int offset = tileY * tileXsize + tileX;
                if (tileY != 0) {
                    colorCodeToMultipliers(image[offset - tileXsize], prevY);
                }
                prevX = bestColorTransformForTile(tileX, tileY, bits, prevX, prevY, quality, width, height, accumulatedRedHisto,
                        accumulatedBlueHisto, argb);
                image[offset] = multipliersToColorCode(prevX);
                copyTileWithColorTransform(width, height, tileXOffset, tileYOffset, maxTileSize, prevX, argb);
                accumulateTile(argb, width, tileXOffset, tileYOffset, allXMax, allYMax, accumulatedRedHisto, accumulatedBlueHisto);
            }
            progress.report(percentStart + percentRange * tileY / tileYsize);
        }
        return PredictorTransform.optimizeSampling(image, width, height, bits, MAX_TRANSFORM_BITS);
    }
}
