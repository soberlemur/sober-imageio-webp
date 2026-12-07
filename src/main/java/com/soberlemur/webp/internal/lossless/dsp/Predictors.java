/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2012, 2015 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/dsp/lossless.c, src/dsp/lossless_enc.c, src/dsp/lossless_common.h. In this repository
 * libwebp's COPYING, PATENTS and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed
 * under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless.dsp;

import static com.soberlemur.webp.internal.FormatConstants.ARGB_BLACK;

/**
 * The 14 spatial predictors of the VP8L predictor transform. C dispatches through the function tables
 * {@code VP8LPredictors[16]} and {@code VP8LPredictorsSub[16]}, whose entries 14 and 15 are padding sentinels mapped to
 * predictor 0; {@link #predict} and {@link #predictorSub} switch on the mode the same way.
 * <p>
 * C passes {@code left} and {@code top} pointers; here each is an array and an index. {@code top[-1]} and
 * {@code top[1]} are the neighbours of {@code top[topPos]} in the same array.
 */
public final class Predictors {

    private Predictors() {
        // static kernels only
    }

    /**
     * @libwebp src/dsp/lossless.c Average2
     */
    static int average2(int a0, int a1) {
        return (((a0 ^ a1) & 0xfefefefe) >>> 1) + (a0 & a1);
    }

    /**
     * @libwebp src/dsp/lossless.c Average3
     */
    static int average3(int a0, int a1, int a2) {
        return average2(average2(a0, a2), a1);
    }

    /**
     * @libwebp src/dsp/lossless.c Average4
     */
    static int average4(int a0, int a1, int a2, int a3) {
        return average2(average2(a0, a1), average2(a2, a3));
    }

    /**
     * @param a an unsigned 32-bit value
     * @libwebp src/dsp/lossless.c Clip255
     */
    static int clip255(int a) {
        // return 0, when a is a negative integer. return 255, when a is positive.
        return Integer.compareUnsigned(a, 256) < 0 ? a : (~a) >>> 24;
    }

    /**
     * @libwebp src/dsp/lossless.c AddSubtractComponentFull
     */
    static int addSubtractComponentFull(int a, int b, int c) {
        return clip255(a + b - c);
    }

    /**
     * @libwebp src/dsp/lossless.c ClampedAddSubtractFull
     */
    static int clampedAddSubtractFull(int c0, int c1, int c2) {
        final int a = addSubtractComponentFull(c0 >>> 24, c1 >>> 24, c2 >>> 24);
        final int r = addSubtractComponentFull((c0 >> 16) & 0xff, (c1 >> 16) & 0xff, (c2 >> 16) & 0xff);
        final int g = addSubtractComponentFull((c0 >> 8) & 0xff, (c1 >> 8) & 0xff, (c2 >> 8) & 0xff);
        final int b = addSubtractComponentFull(c0 & 0xff, c1 & 0xff, c2 & 0xff);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /**
     * @libwebp src/dsp/lossless.c AddSubtractComponentHalf
     */
    static int addSubtractComponentHalf(int a, int b) {
        return clip255(a + (a - b) / 2);
    }

    /**
     * @libwebp src/dsp/lossless.c ClampedAddSubtractHalf
     */
    static int clampedAddSubtractHalf(int c0, int c1, int c2) {
        final int ave = average2(c0, c1);
        final int a = addSubtractComponentHalf(ave >>> 24, c2 >>> 24);
        final int r = addSubtractComponentHalf((ave >> 16) & 0xff, (c2 >> 16) & 0xff);
        final int g = addSubtractComponentHalf((ave >> 8) & 0xff, (c2 >> 8) & 0xff);
        final int b = addSubtractComponentHalf(ave & 0xff, c2 & 0xff);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /**
     * @libwebp src/dsp/lossless.c Sub3
     */
    static int sub3(int a, int b, int c) {
        final int pb = b - c;
        final int pa = a - c;
        return Math.abs(pb) - Math.abs(pa);
    }

    /**
     * @libwebp src/dsp/lossless.c Select
     */
    static int select(int a, int b, int c) {
        final int paMinusPb = sub3(a >>> 24, b >>> 24, c >>> 24) + sub3((a >> 16) & 0xff, (b >> 16) & 0xff, (c >> 16) & 0xff)
                + sub3((a >> 8) & 0xff, (b >> 8) & 0xff, (c >> 8) & 0xff) + sub3(a & 0xff, b & 0xff, c & 0xff);
        return (paMinusPb <= 0) ? a : b;
    }

    /**
     * The predictors {@code VP8LPredictor0_C} to {@code VP8LPredictor13_C}, dispatched as {@code VP8LPredictors[mode]}.
     *
     * @param left the array holding the left pixel
     * @param top  the array holding the top-left, top and top-right pixels
     * @libwebp src/dsp/lossless.c VP8LPredictors
     */
    public static int predict(int mode, int[] left, int leftPos, int[] top, int topPos) {
        return switch (mode) {
            case 1 -> left[leftPos];
            case 2 -> top[topPos];
            case 3 -> top[topPos + 1];
            case 4 -> top[topPos - 1];
            case 5 -> average3(left[leftPos], top[topPos], top[topPos + 1]);
            case 6 -> average2(left[leftPos], top[topPos - 1]);
            case 7 -> average2(left[leftPos], top[topPos]);
            case 8 -> average2(top[topPos - 1], top[topPos]);
            case 9 -> average2(top[topPos], top[topPos + 1]);
            case 10 -> average4(left[leftPos], top[topPos - 1], top[topPos], top[topPos + 1]);
            case 11 -> select(top[topPos], left[leftPos], top[topPos - 1]);
            case 12 -> clampedAddSubtractFull(left[leftPos], top[topPos], top[topPos - 1]);
            case 13 -> clampedAddSubtractHalf(left[leftPos], top[topPos], top[topPos - 1]);
            default -> ARGB_BLACK;  // 0, and the padding security sentinels 14 and 15
        };
    }

    /**
     * Difference of each component, mod 256.
     *
     * @libwebp src/dsp/lossless_common.h VP8LSubPixels
     */
    public static int subPixels(int a, int b) {
        final int alphaAndGreen = 0x00ff00ff + (a & 0xff00ff00) - (b & 0xff00ff00);
        final int redAndBlue = 0xff00ff00 + (a & 0x00ff00ff) - (b & 0x00ff00ff);
        return (alphaAndGreen & 0xff00ff00) | (redAndBlue & 0x00ff00ff);
    }

    /**
     * Sum of each component, mod 256.
     *
     * @libwebp src/dsp/lossless_common.h VP8LAddPixels
     */
    public static int addPixels(int a, int b) {
        final int alphaAndGreen = (a & 0xff00ff00) + (b & 0xff00ff00);
        final int redAndBlue = (a & 0x00ff00ff) + (b & 0x00ff00ff);
        return (alphaAndGreen & 0xff00ff00) | (redAndBlue & 0x00ff00ff);
    }

    /**
     * Subtracts the prediction from the input pixels and stores the residuals in {@code out}: the functions
     * {@code PredictorSub0_C} to {@code PredictorSub13_C}, dispatched as {@code VP8LPredictorsSub[mode]}. The left
     * neighbour of {@code in[inPos]} is {@code in[inPos - 1]}.
     *
     * @libwebp src/dsp/lossless_enc.c VP8LPredictorsSub
     */
    public static void predictorSub(int mode, int[] in, int inPos, int[] upper, int upperPos, int numPixels, int[] out, int outPos) {
        switch (mode) {
            case 0, 14, 15 -> {
                for (int i = 0; i < numPixels; ++i) {
                    out[outPos + i] = subPixels(in[inPos + i], ARGB_BLACK);
                }
            }
            case 1 -> {
                for (int i = 0; i < numPixels; ++i) {
                    out[outPos + i] = subPixels(in[inPos + i], in[inPos + i - 1]);
                }
            }
            default -> {
                for (int x = 0; x < numPixels; ++x) {
                    final int pred = predict(mode, in, inPos + x - 1, upper, upperPos + x);
                    out[outPos + x] = subPixels(in[inPos + x], pred);
                }
            }
        }
    }
}
