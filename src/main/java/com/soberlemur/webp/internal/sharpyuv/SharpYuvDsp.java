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
 * Ported from libwebp sharpyuv/sharpyuv_dsp.c, sharpyuv/sharpyuv_dsp.h. In this repository libwebp's COPYING,
 * PATENTS and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the
 * BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.sharpyuv;

/**
 * Speed-critical functions for Sharp YUV, plain-C versions. The {@code uint16_t} ({@code fixed_y_t}) and
 * {@code int16_t} ({@code fixed_t}) buffers are {@code short[]}: {@code uint16_t} values are read with
 * {@code & 0xffff}. Only the BT.709 transfer function and 8-bit output are reachable from libwebp.
 */
final class SharpYuvDsp {

    // Shared fixed-point building blocks, reused by the C fallback and SIMD tails
    static final int SHARPYUV_YUV_FIX = 16;  // fixed-point precision for RGB->YUV

    private SharpYuvDsp() {
        // static kernels only
    }

    /**
     * Clamps v to [0, max].
     *
     * @libwebp sharpyuv/sharpyuv_dsp.h SharpYuvClip16
     */
    static int clip16(int v, int max) {
        return (v < 0) ? 0 : (v > max) ? max : v;
    }

    /**
     * Clamps v to [-32768, 32767].
     *
     * @libwebp sharpyuv/sharpyuv_dsp.h SharpYuvClipS16
     */
    static short clipS16(int v) {
        return (short) ((v < -32768) ? -32768 : (v > 32767) ? 32767 : v);
    }

    /**
     * (13933*r + 46871*g + 4732*b + 32768) &gt;&gt; 16, in exact int64 precision.
     *
     * @libwebp sharpyuv/sharpyuv_dsp.h SharpYuvRGBToGray
     */
    static int rgbToGray(long r, long g, long b) {
        final long luma = 13933 * r + 46871 * g + 4732 * b + (1L << (SHARPYUV_YUV_FIX - 1));
        return (int) (luma >> SHARPYUV_YUV_FIX);
    }

    /**
     * round((coeffs[0]*r + coeffs[1]*g + coeffs[2]*b + coeffs[3]) &gt;&gt; (SHARPYUV_YUV_FIX + sfix)), fit in int64's
     *
     * @libwebp sharpyuv/sharpyuv_dsp.h SharpYuvConvertComponent
     */
    static int convertComponent(int r, int g, int b, int[] coeffs, int sfix) {
        final long srounder = 1L << (SHARPYUV_YUV_FIX + sfix - 1);
        final long luma = (long) coeffs[0] * r + (long) coeffs[1] * g + (long) coeffs[2] * b + coeffs[3] + srounder;
        return (int) (luma >> (SHARPYUV_YUV_FIX + sfix));
    }

    /**
     * @libwebp sharpyuv/sharpyuv_dsp.c SharpYuvUpdateY_C
     */
    static long updateY(short[] ref, int refOff, short[] src, int srcOff, short[] dst, int dstOff, int len, int bitDepth) {
        long diff = 0;
        final int maxY = (1 << bitDepth) - 1;
        for (int i = 0; i < len; ++i) {
            final int diffY = (ref[refOff + i] & 0xffff) - (src[srcOff + i] & 0xffff);
            final int newY = (dst[dstOff + i] & 0xffff) + diffY;
            dst[dstOff + i] = (short) clip16(newY, maxY);
            diff += Math.abs(diffY);
        }
        return diff;
    }

    /**
     * @libwebp sharpyuv/sharpyuv_dsp.c SharpYuvUpdateRGB_C
     */
    static void updateRgb(short[] ref, int refOff, short[] src, int srcOff, short[] dst, int dstOff, int len) {
        for (int i = 0; i < len; ++i) {
            final int diffUv = ref[refOff + i] - src[srcOff + i];
            dst[dstOff + i] = clipS16(dst[dstOff + i] + diffUv);
        }
    }

    /**
     * @libwebp sharpyuv/sharpyuv_dsp.c SharpYuvFilterRow_C
     */
    static void filterRow(short[] a, int aOff, short[] b, int bOff, int len, short[] bestY, int bestYOff, short[] out, int outOff,
            int bitDepth) {
        final int maxY = (1 << bitDepth) - 1;
        for (int i = 0; i < len; ++i, ++aOff, ++bOff) {
            final int v0 = (a[aOff] * 9 + a[aOff + 1] * 3 + b[bOff] * 3 + b[bOff + 1] + 8) >> 4;
            final int v1 = (a[aOff + 1] * 9 + a[aOff] * 3 + b[bOff + 1] * 3 + b[bOff] + 8) >> 4;
            out[outOff + 2 * i + 0] = (short) clip16((bestY[bestYOff + 2 * i + 0] & 0xffff) + v0, maxY);
            out[outOff + 2 * i + 1] = (short) clip16((bestY[bestYOff + 2 * i + 1] & 0xffff) + v1, maxY);
        }
    }

    /**
     * Reconstructs one row of the final Y plane from the W (luma proxy) row and the corresponding (2x subsampled)
     * RGB-offset row, for {@code yuv_bit_depth <= 8}, the only output depth of libwebp.
     *
     * @libwebp sharpyuv/sharpyuv_dsp.c part of SharpYuvConvertRowY_C
     */
    static void convertRowY(short[] bestY, int bestYOff, short[] bestUv, int bestUvOff, int width, int uvW, int[] coeffs, int sfix,
            byte[] yOut, int yOutOff) {
        for (int i = 0; i < width; ++i) {
            final int off = i >> 1;
            final int w = bestY[bestYOff + i] & 0xffff;
            final int r = bestUv[bestUvOff + off + 0 * uvW] + w;
            final int g = bestUv[bestUvOff + off + 1 * uvW] + w;
            final int b = bestUv[bestUvOff + off + 2 * uvW] + w;
            final int y = convertComponent(r, g, b, coeffs, sfix);
            yOut[yOutOff + i] = (byte) clip16(y, 255);
        }
    }

    /**
     * Same, for one row of the U/V planes (no upsampling involved).
     *
     * @libwebp sharpyuv/sharpyuv_dsp.c part of SharpYuvConvertRowUV_C
     */
    static void convertRowUv(short[] bestUv, int bestUvOff, int uvW, int[] coeffsU, int[] coeffsV, int sfix, byte[] uOut, int uOutOff,
            byte[] vOut, int vOutOff) {
        for (int i = 0; i < uvW; ++i) {
            final int r = bestUv[bestUvOff + i + 0 * uvW];
            final int g = bestUv[bestUvOff + i + 1 * uvW];
            final int b = bestUv[bestUvOff + i + 2 * uvW];
            final int u = convertComponent(r, g, b, coeffsU, sfix);
            final int v = convertComponent(r, g, b, coeffsV, sfix);
            uOut[uOutOff + i] = (byte) clip16(u, 255);
            vOut[vOutOff + i] = (byte) clip16(v, 255);
        }
    }

    /**
     * Fast path for the BT.709 transfer function, used by UpdateW in sharpyuv.c.
     *
     * @libwebp sharpyuv/sharpyuv_dsp.c SharpYuvUpdateW709_C
     * @libwebp sharpyuv/sharpyuv_dsp.c UpdateW_C
     */
    static void updateW709(short[] src, int srcOff, short[] dst, int dstOff, int w, int bitDepth) {
        int i = 0;
        do {
            final int r = SharpYuvGamma.gammaToLinear(src[srcOff + 0 * w + i] & 0xffff, bitDepth);
            final int g = SharpYuvGamma.gammaToLinear(src[srcOff + 1 * w + i] & 0xffff, bitDepth);
            final int b = SharpYuvGamma.gammaToLinear(src[srcOff + 2 * w + i] & 0xffff, bitDepth);
            final int y = rgbToGray(r, g, b);
            dst[dstOff + i] = (short) SharpYuvGamma.linearToGamma(y, bitDepth);
        } while (++i < w);
    }

    /**
     * @libwebp sharpyuv/sharpyuv_dsp.c ScaleDown_C
     */
    private static int scaleDown(int a, int b, int c, int d, int bitDepth) {
        final int linearA = SharpYuvGamma.gammaToLinear(a, bitDepth);
        final int linearB = SharpYuvGamma.gammaToLinear(b, bitDepth);
        final int linearC = SharpYuvGamma.gammaToLinear(c, bitDepth);
        final int linearD = SharpYuvGamma.gammaToLinear(d, bitDepth);
        return SharpYuvGamma.linearToGamma((linearA + linearB + linearC + linearD + 2) >>> 2, bitDepth);
    }

    /**
     * Fast path for the BT.709 transfer function, used by UpdateChroma in sharpyuv.c.
     *
     * @libwebp sharpyuv/sharpyuv_dsp.c SharpYuvUpdateChroma709_C
     * @libwebp sharpyuv/sharpyuv_dsp.c UpdateChroma_C
     */
    static void updateChroma709(short[] src1, int src1Off, short[] src2, int src2Off, short[] dst, int dstOff, int uvW, int bitDepth) {
        int i = 0;
        do {
            final int r = scaleDown(src1[src1Off + 0 * uvW] & 0xffff, src1[src1Off + 0 * uvW + 1] & 0xffff, src2[src2Off + 0 * uvW] & 0xffff,
                    src2[src2Off + 0 * uvW + 1] & 0xffff, bitDepth);
            final int g = scaleDown(src1[src1Off + 2 * uvW] & 0xffff, src1[src1Off + 2 * uvW + 1] & 0xffff, src2[src2Off + 2 * uvW] & 0xffff,
                    src2[src2Off + 2 * uvW + 1] & 0xffff, bitDepth);
            final int b = scaleDown(src1[src1Off + 4 * uvW] & 0xffff, src1[src1Off + 4 * uvW + 1] & 0xffff, src2[src2Off + 4 * uvW] & 0xffff,
                    src2[src2Off + 4 * uvW + 1] & 0xffff, bitDepth);
            final int w = rgbToGray(r, g, b);
            dst[dstOff + 0 * uvW] = (short) (r - w);
            dst[dstOff + 1 * uvW] = (short) (g - w);
            dst[dstOff + 2 * uvW] = (short) (b - w);
            dstOff += 1;
            src1Off += 2;
            src2Off += 2;
        } while (++i < uvW);
    }
}
