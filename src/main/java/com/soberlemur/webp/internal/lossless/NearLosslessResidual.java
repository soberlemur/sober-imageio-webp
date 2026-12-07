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

import com.soberlemur.webp.internal.lossless.dsp.Predictors;

import static com.soberlemur.webp.internal.FormatConstants.ARGB_BLACK;

/**
 * The residual of a pixel with respect to its prediction, with the near lossless quantization of the residual and the
 * cleanup of the RGB of transparent pixels. Rows are slices of the scratch buffer {@code rows}: the width of upper_row
 * and current_row is one pixel larger than image width to allow the top right pixel to point to the leftmost pixel of
 * the next row when at the right edge.
 */
final class NearLosslessResidual {

    private static final int K_MASK_ALPHA = 0xff000000;

    private NearLosslessResidual() {
        // static kernels only
    }

    /**
     * @libwebp src/enc/predictor_enc.c MaxDiffBetweenPixels
     */
    static int maxDiffBetweenPixels(int p1, int p2) {
        final int diffA = Math.abs((p1 >>> 24) - (p2 >>> 24));
        final int diffR = Math.abs(((p1 >> 16) & 0xff) - ((p2 >> 16) & 0xff));
        final int diffG = Math.abs(((p1 >> 8) & 0xff) - ((p2 >> 8) & 0xff));
        final int diffB = Math.abs((p1 & 0xff) - (p2 & 0xff));
        return Math.max(Math.max(diffA, diffR), Math.max(diffG, diffB));
    }

    /**
     * @libwebp src/enc/predictor_enc.c MaxDiffAroundPixel
     */
    static int maxDiffAroundPixel(int current, int up, int down, int left, int right) {
        final int diffUp = maxDiffBetweenPixels(current, up);
        final int diffDown = maxDiffBetweenPixels(current, down);
        final int diffLeft = maxDiffBetweenPixels(current, left);
        final int diffRight = maxDiffBetweenPixels(current, right);
        return Math.max(Math.max(diffUp, diffDown), Math.max(diffLeft, diffRight));
    }

    /**
     * @libwebp src/enc/predictor_enc.c AddGreenToBlueAndRed
     */
    static int addGreenToBlueAndRed(int argb) {
        final int green = (argb >> 8) & 0xff;
        int redBlue = argb & 0x00ff00ff;
        redBlue += (green << 16) | green;
        redBlue &= 0x00ff00ff;
        return (argb & 0xff00ff00) | redBlue;
    }

    /**
     * @param argb the image, the row starting at {@code argbOffset}
     * @libwebp src/enc/predictor_enc.c MaxDiffsForRow
     */
    static void maxDiffsForRow(int width, int stride, int[] argb, int argbOffset, byte[] maxDiffs, int maxDiffsOffset,
            boolean usedSubtractGreen) {
        if (width > 2) {
            int current = argb[argbOffset];
            int right = argb[argbOffset + 1];
            if (usedSubtractGreen) {
                current = addGreenToBlueAndRed(current);
                right = addGreenToBlueAndRed(right);
            }
            // max_diffs[0] and max_diffs[width - 1] are never used.
            for (int x = 1; x < width - 1; ++x) {
                int up = argb[argbOffset - stride + x];
                int down = argb[argbOffset + stride + x];
                final int left = current;
                current = right;
                right = argb[argbOffset + x + 1];
                if (usedSubtractGreen) {
                    up = addGreenToBlueAndRed(up);
                    down = addGreenToBlueAndRed(down);
                    right = addGreenToBlueAndRed(right);
                }
                maxDiffs[maxDiffsOffset + x] = (byte) maxDiffAroundPixel(current, up, down, left, right);
            }
        }
    }

    /**
     * Quantize the difference between the actual component value and its prediction to a multiple of quantization,
     * working modulo 256, taking care not to cross a boundary (inclusive upper limit). The first three arguments are
     * uint8_t.
     *
     * @libwebp src/enc/predictor_enc.c NearLosslessComponent
     */
    static int nearLosslessComponent(int value, int predict, int boundary, int quantization) {
        final int residual = (value - predict) & 0xff;
        final int boundaryResidual = (boundary - predict) & 0xff;
        final int lower = residual & ~(quantization - 1);
        final int upper = lower + quantization;
        // Resolve ties towards a value closer to the prediction (i.e. towards lower if value comes after prediction and
        // towards upper otherwise).
        final int bias = ((boundary - value) & 0xff) < boundaryResidual ? 1 : 0;
        int result;
        if (residual - lower < upper - residual + bias) {
            // lower is closer to residual than upper.
            if (residual > boundaryResidual && lower <= boundaryResidual) {
                // Halve quantization step to avoid crossing boundary. This midpoint is on the same side of boundary as
                // residual because midpoint >= residual (since lower is closer than upper) and residual is above the
                // boundary.
                result = lower + (quantization >> 1);
            } else {
                result = lower;
            }
        } else if (residual <= boundaryResidual && upper > boundaryResidual) {
            // upper is closer to residual than lower. Halve quantization step to avoid crossing boundary. This midpoint is
            // on the same side of boundary as residual because midpoint <= residual (since upper is closer than lower)
            // and residual is below the boundary.
            result = lower + (quantization >> 1);
        } else {
            result = upper & 0xff;
        }
        return result & 0xff;
    }

    /**
     * @libwebp src/enc/predictor_enc.c NearLosslessDiff
     */
    static int nearLosslessDiff(int a, int b) {
        return (a - b) & 0xff;
    }

    /**
     * Quantize every component of the difference between the actual pixel value and its prediction to a multiple of a
     * quantization (a power of 2, not larger than max_quantization which is a power of 2, smaller than max_diff). Take
     * care if value and predict have undergone subtract green, which means that red and blue are represented as offsets
     * from green.
     *
     * @libwebp src/enc/predictor_enc.c NearLossless
     */
    static int nearLossless(int value, int predict, int maxQuantization, int maxDiff, boolean usedSubtractGreen) {
        int result;
        if (maxDiff <= 2) {
            result = Predictors.subPixels(value, predict);
        } else {
            int quantization = maxQuantization;
            while (quantization >= maxDiff) {
                quantization >>= 1;
            }
            int a;
            if ((value >>> 24) == 0 || (value >>> 24) == 0xff) {
                // Preserve transparency of fully transparent or fully opaque pixels.
                a = nearLosslessDiff(value >>> 24, predict >>> 24);
            } else {
                a = nearLosslessComponent(value >>> 24, predict >>> 24, 0xff, quantization);
            }
            final int g = nearLosslessComponent((value >> 8) & 0xff, (predict >> 8) & 0xff, 0xff, quantization);
            int newGreen = 0;
            int greenDiff = 0;
            if (usedSubtractGreen) {
                // The green offset will be added to red and blue components during decoding to obtain the actual red and
                // blue values.
                newGreen = ((predict >>> 8) + g) & 0xff;
                // The amount by which green has been adjusted during quantization. It is subtracted from red and blue for
                // compensation, to avoid accumulating two quantization errors in them.
                greenDiff = nearLosslessDiff(newGreen, (value >> 8) & 0xff);
            }
            final int r = nearLosslessComponent(nearLosslessDiff((value >> 16) & 0xff, greenDiff), (predict >> 16) & 0xff,
                    (0xff - newGreen) & 0xff, quantization);
            final int b = nearLosslessComponent(nearLosslessDiff(value & 0xff, greenDiff), predict & 0xff, (0xff - newGreen) & 0xff,
                    quantization);
            result = (a << 24) | (r << 16) | (g << 8) | b;
        }
        return result;
    }

    /**
     * Stores the difference between the pixel and its prediction in "out". In case of a lossy encoding, updates the
     * source image to avoid propagating the deviation further to pixels which depend on the current pixel for their
     * predictions.
     *
     * @param rows      the scratch rows; upper_row starts at {@code upperRow}, current_row at {@code currentRow}
     * @param maxDiffs  max_diffs, indexed by x from {@code maxDiffsOffset}
     * @libwebp src/enc/predictor_enc.c GetResidual
     */
    static void residual(int width, int height, int[] rows, int upperRow, int currentRow, byte[] maxDiffs, int maxDiffsOffset,
            int mode, int xStart, int xEnd, int y, int maxQuantization, boolean exact, boolean usedSubtractGreen, int[] out,
            int outOffset) {
        if (exact) {
            PredictorTransform.predictBatch(mode, xStart, y, xEnd - xStart, rows, currentRow, upperRow, out, outOffset);
        } else {
            for (int x = xStart; x < xEnd; ++x) {
                int predict;
                if (y == 0) {
                    predict = (x == 0) ? ARGB_BLACK : rows[currentRow + x - 1];  // Left.
                } else if (x == 0) {
                    predict = rows[upperRow + x];  // Top.
                } else {
                    predict = Predictors.predict(mode, rows, currentRow + x - 1, rows, upperRow + x);
                }
                int residual;
                if (maxQuantization == 1 || mode == 0 || y == 0 || y == height - 1 || x == 0 || x == width - 1) {
                    residual = Predictors.subPixels(rows[currentRow + x], predict);
                } else {
                    residual = nearLossless(rows[currentRow + x], predict, maxQuantization, maxDiffs[maxDiffsOffset + x] & 0xff,
                            usedSubtractGreen);
                    // Update the source image.
                    rows[currentRow + x] = Predictors.addPixels(predict, residual);
                    // x is never 0 here so we do not need to update upper_row like below.
                }
                if ((rows[currentRow + x] & K_MASK_ALPHA) == 0) {
                    // If alpha is 0, cleanup RGB. We can choose the RGB values of the residual for best compression. The
                    // prediction of alpha itself can be non-zero and must be kept though. We choose RGB of the residual
                    // to be 0.
                    residual &= K_MASK_ALPHA;
                    // Update the source image.
                    rows[currentRow + x] = predict & ~K_MASK_ALPHA;
                    // The prediction for the rightmost pixel in a row uses the leftmost pixel in that row as its
                    // top-right context pixel. Hence if we change the leftmost pixel of current_row, the corresponding
                    // change must be applied to upper_row as well where top-right context is being read from.
                    if (x == 0 && y != 0) {
                        rows[upperRow + width] = rows[currentRow];
                    }
                }
                out[outOffset + x - xStart] = residual;
            }
        }
    }
}
