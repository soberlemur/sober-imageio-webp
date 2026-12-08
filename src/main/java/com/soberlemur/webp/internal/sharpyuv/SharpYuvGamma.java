/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2022 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp sharpyuv/sharpyuv_gamma.c, sharpyuv/sharpyuv.c. In this repository libwebp's COPYING, PATENTS
 * and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause
 * license in LICENSE.
 */
package com.soberlemur.webp.internal.sharpyuv;

/**
 * Gamma correction utilities, for the BT.709 transfer function only: {@code SharpYuvConvert} always uses
 * {@code kSharpYuvTransferFunctionBt709} (its default from {@code SharpYuvOptionsInit}), so the sRGB tables and the
 * other transfer functions can't be reached from libwebp. The tables are built with {@link StrictMath#pow}, which gives
 * the same values as glibc's {@code pow()} (docs/DESIGN.md §3.6).
 */
final class SharpYuvGamma {

    // Gamma correction compensates loss of resolution during chroma subsampling.
    // Size of pre-computed table for converting from gamma to linear.
    private static final int GAMMA_TO_LINEAR_TAB_BITS = 10;
    private static final int GAMMA_TO_LINEAR_TAB_SIZE = 1 << GAMMA_TO_LINEAR_TAB_BITS;
    private static final int LINEAR_TO_GAMMA_TAB_BITS = 9;
    private static final int LINEAR_TO_GAMMA_TAB_SIZE = 1 << LINEAR_TO_GAMMA_TAB_BITS;
    private static final double K_GAMMA_F = 1. / 0.45;
    private static final int GAMMA_TO_LINEAR_BITS = 16;

    /**
     * BT.709 gamma to linear, in 16.16 fixed point. The C {@code uint32_t} values fit in 17 bits.
     *
     * @libwebp sharpyuv/sharpyuv_gamma.c kSharpYuvGammaToLinearTabS
     */
    static final int[] K_GAMMA_TO_LINEAR_TAB_S = new int[GAMMA_TO_LINEAR_TAB_SIZE + 2];
    /**
     * BT.709 linear to gamma, in 16.16 fixed point.
     *
     * @libwebp sharpyuv/sharpyuv_gamma.c kSharpYuvLinearToGammaTabS
     */
    static final int[] K_LINEAR_TO_GAMMA_TAB_S = new int[LINEAR_TO_GAMMA_TAB_SIZE + 2];

    static {
        initGammaTables();
    }

    private SharpYuvGamma() {
        // static kernels only
    }

    /**
     * Precomputes the BT.709 tables. Class initialization replaces C's {@code kGammaTablesSOk} flag.
     *
     * @libwebp sharpyuv/sharpyuv_gamma.c part of SharpYuvInitGammaTables
     */
    private static void initGammaTables() {
        final double a = 0.09929682680944;
        final double thresh = 0.018053968510807;
        final double finalScale = 1 << GAMMA_TO_LINEAR_BITS;
        // Precompute BT.709 gamma to linear table.
        final double norm = 1. / GAMMA_TO_LINEAR_TAB_SIZE;
        final double aRec = 1. / (1. + a);
        for (int v = 0; v <= GAMMA_TO_LINEAR_TAB_SIZE; ++v) {
            final double g = norm * v;
            final double value;
            if (g <= thresh * 4.5) {
                value = g / 4.5;
            } else {
                value = StrictMath.pow(aRec * (g + a), K_GAMMA_F);
            }
            K_GAMMA_TO_LINEAR_TAB_S[v] = (int) (long) (value * finalScale + .5);
        }
        // to prevent small rounding errors to cause read-overflow:
        K_GAMMA_TO_LINEAR_TAB_S[GAMMA_TO_LINEAR_TAB_SIZE + 1] = K_GAMMA_TO_LINEAR_TAB_S[GAMMA_TO_LINEAR_TAB_SIZE];
        // Precompute BT.709 linear to gamma table.
        final double scale = 1. / LINEAR_TO_GAMMA_TAB_SIZE;
        for (int v = 0; v <= LINEAR_TO_GAMMA_TAB_SIZE; ++v) {
            final double g = scale * v;
            final double value;
            if (g <= thresh) {
                value = 4.5 * g;
            } else {
                value = (1. + a) * StrictMath.pow(g, 1. / K_GAMMA_F) - a;
            }
            K_LINEAR_TO_GAMMA_TAB_S[v] = (int) (long) (finalScale * value + 0.5);
        }
        // to prevent small rounding errors to cause read-overflow:
        K_LINEAR_TO_GAMMA_TAB_S[LINEAR_TO_GAMMA_TAB_SIZE + 1] = K_LINEAR_TO_GAMMA_TAB_S[LINEAR_TO_GAMMA_TAB_SIZE];
    }

    /**
     * The two C functions are identical.
     *
     * @libwebp sharpyuv/sharpyuv_gamma.c Shift
     * @libwebp sharpyuv/sharpyuv.c Shift
     */
    static int shift(int v, int shift) {
        return (shift >= 0) ? (v << shift) : (v >> -shift);
    }

    /**
     * @libwebp sharpyuv/sharpyuv_gamma.c FixedPointInterpolation
     */
    private static int fixedPointInterpolation(int v, int[] tab, int tabPosShiftRight, int tabValueShift) {
        final int tabPos = shift(v, -tabPosShiftRight);
        // fractional part, in 'tab_pos_shift' fixed-point precision
        final int x = v - (tabPos << tabPosShiftRight);  // fractional part
        // v0 / v1 are in kGammaToLinearBits fixed-point precision (range [0..1])
        final int v0 = shift(tab[tabPos + 0], tabValueShift);
        final int v1 = shift(tab[tabPos + 1], tabValueShift);
        // Final interpolation.
        final int v2 = (v1 - v0) * x;  // note: v1 >= v0.
        final int half = (tabPosShiftRight > 0) ? 1 << (tabPosShiftRight - 1) : 0;
        return v0 + ((v2 + half) >>> tabPosShiftRight);
    }

    /**
     * @libwebp sharpyuv/sharpyuv_gamma.c ToLinear
     */
    private static int toLinear(int v, int bitDepth, int[] tab) {
        final int shift = GAMMA_TO_LINEAR_TAB_BITS - bitDepth;
        final int linear;
        if (shift >= 0) {
            // shift == 0 is a direct lookup, no need for interpolation
            linear = tab[v << shift];
        } else {
            linear = fixedPointInterpolation(v, tab, -shift, 0);
        }
        return linear;
    }

    /**
     * @libwebp sharpyuv/sharpyuv_gamma.c FromLinear
     */
    private static int fromLinear(int value, int bitDepth, int[] tab) {
        final int max = (1 << bitDepth) - 1;
        final int v = fixedPointInterpolation(value, tab, GAMMA_TO_LINEAR_BITS - LINEAR_TO_GAMMA_TAB_BITS, bitDepth - GAMMA_TO_LINEAR_BITS);
        return Integer.compareUnsigned(v, max) > 0 ? max : v;
    }

    /**
     * Converts a 'bit_depth'-bit gamma color value to a 16-bit linear value.
     *
     * @libwebp sharpyuv/sharpyuv_gamma.c part of SharpYuvGammaToLinear
     */
    static int gammaToLinear(int v, int bitDepth) {
        return toLinear(v, bitDepth, K_GAMMA_TO_LINEAR_TAB_S);
    }

    /**
     * Converts a 16-bit linear color value to a 'bit_depth'-bit gamma value.
     *
     * @libwebp sharpyuv/sharpyuv_gamma.c part of SharpYuvLinearToGamma
     */
    static int linearToGamma(int value, int bitDepth) {
        return fromLinear(value, bitDepth, K_LINEAR_TO_GAMMA_TAB_S);
    }
}
