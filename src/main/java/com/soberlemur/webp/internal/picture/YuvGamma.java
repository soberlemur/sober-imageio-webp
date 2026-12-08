/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2010 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/dsp/yuv.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.picture;

import static com.soberlemur.webp.internal.sharpyuv.ArgbBytes.byteAt;

/**
 * Code for gamma correction ({@code USE_GAMMA_COMPRESSION}, always defined): gamma correction compensates loss of
 * resolution during chroma subsampling. The tables are built at class initialization with {@link StrictMath#pow},
 * which gives the same values as glibc's {@code pow()} (docs/DESIGN.md §3.6).
 */
final class YuvGamma {

    // Gamma correction compensates loss of resolution during chroma subsampling.
    private static final int GAMMA_FIX = 12;  // fixed-point precision for linear values
    private static final int GAMMA_TAB_FIX = 7;  // fixed-point fractional bits precision
    private static final int GAMMA_TAB_SIZE = 1 << (GAMMA_FIX - GAMMA_TAB_FIX);
    private static final double K_GAMMA = 0.80;
    private static final int K_GAMMA_SCALE = (1 << GAMMA_FIX) - 1;
    private static final int K_GAMMA_TAB_SCALE = 1 << GAMMA_TAB_FIX;
    private static final int K_GAMMA_TAB_ROUNDER = 1 << GAMMA_TAB_FIX >> 1;

    /**
     * @libwebp src/dsp/yuv.c kLinearToGammaTab
     */
    static final int[] K_LINEAR_TO_GAMMA_TAB = new int[GAMMA_TAB_SIZE + 1];
    /**
     * The C {@code uint16_t} values are in [0, kGammaScale].
     *
     * @libwebp src/dsp/yuv.c kGammaToLinearTab
     */
    static final int[] K_GAMMA_TO_LINEAR_TAB = new int[256];

    static {
        initGammaTables();
    }

    private YuvGamma() {
        // static kernels only
    }

    /**
     * Class initialization replaces C's {@code kGammaTablesOk} flag.
     *
     * @libwebp src/dsp/yuv.c WebPInitGammaTables
     */
    private static void initGammaTables() {
        final double scale = (double) (1 << GAMMA_TAB_FIX) / K_GAMMA_SCALE;
        final double norm = 1. / 255.;
        for (int v = 0; v <= 255; ++v) {
            K_GAMMA_TO_LINEAR_TAB[v] = (int) (StrictMath.pow(norm * v, K_GAMMA) * K_GAMMA_SCALE + .5);
        }
        for (int v = 0; v <= GAMMA_TAB_SIZE; ++v) {
            K_LINEAR_TO_GAMMA_TAB[v] = (int) (255. * StrictMath.pow(scale * v, 1. / K_GAMMA) + .5);
        }
    }

    /**
     * @libwebp src/dsp/yuv.c GammaToLinear
     */
    static int gammaToLinear(int v) {
        return K_GAMMA_TO_LINEAR_TAB[v];
    }

    /**
     * @libwebp src/dsp/yuv.c Interpolate
     */
    private static int interpolate(int v) {
        final int tabPos = v >> (GAMMA_TAB_FIX + 2);  // integer part
        final int x = v & ((K_GAMMA_TAB_SCALE << 2) - 1);  // fractional part
        final int v0 = K_LINEAR_TO_GAMMA_TAB[tabPos];
        final int v1 = K_LINEAR_TO_GAMMA_TAB[tabPos + 1];
        return v1 * x + v0 * ((K_GAMMA_TAB_SCALE << 2) - x);  // interpolate
    }

    /**
     * Convert a linear value 'v' to YUV_FIX+2 fixed-point precision U/V value, suitable for RGBToU/V calls.
     *
     * @libwebp src/dsp/yuv.c LinearToGamma
     */
    static int linearToGamma(int baseValue, int shift) {
        final int y = interpolate(baseValue << shift);  // final uplifted value
        return (y + K_GAMMA_TAB_ROUNDER) >> GAMMA_TAB_FIX;  // descale
    }

    /**
     * The gamma-compressed average of a 2x2 block of samples {@code step} bytes apart horizontally and
     * {@code rgbStride} bytes apart vertically, times 4.
     *
     * @libwebp src/dsp/yuv.c SUM4
     */
    static int sum4(int[] rgb, int ptr, int step, int rgbStride) {
        return linearToGamma(gammaToLinear(byteAt(rgb, ptr)) + gammaToLinear(byteAt(rgb, ptr + step)) + gammaToLinear(byteAt(rgb, ptr + rgbStride))
                + gammaToLinear(byteAt(rgb, ptr + rgbStride + step)), 0);
    }

    /**
     * The gamma-compressed average of a 1x2 block (the last odd column), times 4.
     *
     * @libwebp src/dsp/yuv.c SUM2
     */
    static int sum2(int[] rgb, int ptr, int rgbStride) {
        return linearToGamma(gammaToLinear(byteAt(rgb, ptr)) + gammaToLinear(byteAt(rgb, ptr + rgbStride)), 1);
    }
}
