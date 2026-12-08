/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2010, 2011 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/dsp/enc.c, src/dsp/dec.c, src/dsp/dsp.h. In this repository libwebp's COPYING, PATENTS and
 * AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.lossy.dsp;

import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.BPS;
import static com.soberlemur.webp.internal.lossy.dsp.EncClipTables.clip8b;

/**
 * Transforms (Paragraph 14.4): the forward and inverse 4x4 DCT and the Walsh-Hadamard transforms of the luma DC
 * coefficients. Sample blocks have the stride {@link DspConstants#BPS}; coefficient blocks are {@code int16_t[16]}.
 */
public final class Transforms {

    private static final int WEBP_TRANSFORM_AC3_C1 = 20091;
    private static final int WEBP_TRANSFORM_AC3_C2 = 35468;

    private Transforms() {
        // static kernels only
    }

    /**
     * C multiplies in {@code uint32_t} and shifts the result as {@code int32_t}; Java's wrapping {@code int} arithmetic
     * gives the same bits.
     *
     * @libwebp src/dsp/dsp.h WEBP_TRANSFORM_AC3_MUL1
     */
    static int transformAc3Mul1(int a) {
        return ((a * WEBP_TRANSFORM_AC3_C1) >> 16) + a;
    }

    /**
     * @libwebp src/dsp/dsp.h WEBP_TRANSFORM_AC3_MUL2
     */
    static int transformAc3Mul2(int a) {
        return (a * WEBP_TRANSFORM_AC3_C2) >> 16;
    }

    /**
     * The {@code STORE(x, y, v)} macro of enc.c.
     */
    private static void store(byte[] ref, int refOff, byte[] dst, int dstOff, int x, int y, int v) {
        dst[dstOff + x + y * BPS] = (byte) clip8b((ref[refOff + x + y * BPS] & 0xff) + (v >> 3));
    }

    /**
     * @libwebp src/dsp/enc.c ITransformOne
     */
    private static void iTransformOne(byte[] ref, int refOff, short[] in, int inOff, byte[] dst, int dstOff) {
        final int[] cBuf = new int[4 * 4];  // C[4 * 4]
        int tmp = 0;
        int inPos = inOff;
        for (int i = 0; i < 4; ++i) {  // vertical pass
            final int a = in[inPos] + in[inPos + 8];
            final int b = in[inPos] - in[inPos + 8];
            final int c = transformAc3Mul2(in[inPos + 4]) - transformAc3Mul1(in[inPos + 12]);
            final int d = transformAc3Mul1(in[inPos + 4]) + transformAc3Mul2(in[inPos + 12]);
            cBuf[tmp] = a + d;
            cBuf[tmp + 1] = b + c;
            cBuf[tmp + 2] = b - c;
            cBuf[tmp + 3] = a - d;
            tmp += 4;
            inPos++;
        }

        tmp = 0;
        for (int i = 0; i < 4; ++i) {  // horizontal pass
            final int dc = cBuf[tmp] + 4;
            final int a = dc + cBuf[tmp + 8];
            final int b = dc - cBuf[tmp + 8];
            final int c = transformAc3Mul2(cBuf[tmp + 4]) - transformAc3Mul1(cBuf[tmp + 12]);
            final int d = transformAc3Mul1(cBuf[tmp + 4]) + transformAc3Mul2(cBuf[tmp + 12]);
            store(ref, refOff, dst, dstOff, 0, i, a + d);
            store(ref, refOff, dst, dstOff, 1, i, b + c);
            store(ref, refOff, dst, dstOff, 2, i, b - c);
            store(ref, refOff, dst, dstOff, 3, i, a - d);
            tmp++;
        }
    }

    /**
     * Inverse transform of one 4x4 block, or of two side by side ({@code in} then holds two coefficient blocks), added
     * to the prediction {@code ref}.
     *
     * @libwebp src/dsp/enc.c ITransform_C
     */
    public static void iTransform(byte[] ref, int refOff, short[] in, int inOff, byte[] dst, int dstOff, boolean doTwo) {
        iTransformOne(ref, refOff, in, inOff, dst, dstOff);
        if (doTwo) {
            iTransformOne(ref, refOff + 4, in, inOff + 16, dst, dstOff + 4);
        }
    }

    /**
     * Forward transform of the difference between the 4x4 blocks {@code src} and {@code ref}.
     *
     * @libwebp src/dsp/enc.c FTransform_C
     */
    public static void fTransform(byte[] src, int srcOff, byte[] ref, int refOff, short[] out, int outOff) {
        final int[] tmp = new int[16];
        int srcPos = srcOff;
        int refPos = refOff;
        for (int i = 0; i < 4; ++i, srcPos += BPS, refPos += BPS) {
            final int d0 = (src[srcPos] & 0xff) - (ref[refPos] & 0xff);  // 9bit dynamic range ([-255,255])
            final int d1 = (src[srcPos + 1] & 0xff) - (ref[refPos + 1] & 0xff);
            final int d2 = (src[srcPos + 2] & 0xff) - (ref[refPos + 2] & 0xff);
            final int d3 = (src[srcPos + 3] & 0xff) - (ref[refPos + 3] & 0xff);
            final int a0 = (d0 + d3);  // 10b [-510,510]
            final int a1 = (d1 + d2);
            final int a2 = (d1 - d2);
            final int a3 = (d0 - d3);
            tmp[0 + i * 4] = (a0 + a1) * 8;                        // 14b [-8160,8160]
            tmp[1 + i * 4] = (a2 * 2217 + a3 * 5352 + 1812) >> 9;  // [-7536,7542]
            tmp[2 + i * 4] = (a0 - a1) * 8;
            tmp[3 + i * 4] = (a3 * 2217 - a2 * 5352 + 937) >> 9;
        }
        for (int i = 0; i < 4; ++i) {
            final int a0 = (tmp[0 + i] + tmp[12 + i]);  // 15b
            final int a1 = (tmp[4 + i] + tmp[8 + i]);
            final int a2 = (tmp[4 + i] - tmp[8 + i]);
            final int a3 = (tmp[0 + i] - tmp[12 + i]);
            out[outOff + 0 + i] = (short) ((a0 + a1 + 7) >> 4);  // 12b
            out[outOff + 4 + i] = (short) (((a2 * 2217 + a3 * 5352 + 12000) >> 16) + ((a3 != 0) ? 1 : 0));
            out[outOff + 8 + i] = (short) ((a0 - a1 + 7) >> 4);
            out[outOff + 12 + i] = (short) ((a3 * 2217 - a2 * 5352 + 51000) >> 16);
        }
    }

    /**
     * Forward transform of two 4x4 blocks side by side.
     *
     * @libwebp src/dsp/enc.c FTransform2_C
     */
    public static void fTransform2(byte[] src, int srcOff, byte[] ref, int refOff, short[] out, int outOff) {
        fTransform(src, srcOff, ref, refOff, out, outOff);
        fTransform(src, srcOff + 4, ref, refOff + 4, out, outOff + 16);
    }

    /**
     * Forward Walsh-Hadamard transform of the 16 DC coefficients {@code in[0], in[16], ..., in[240]}.
     *
     * @libwebp src/dsp/enc.c FTransformWHT_C
     */
    public static void fTransformWht(short[] in, int inOff, short[] out, int outOff) {
        // input is 12b signed
        final int[] tmp = new int[16];
        int inPos = inOff;
        for (int i = 0; i < 4; ++i, inPos += 64) {
            final int a0 = (in[inPos + 0 * 16] + in[inPos + 2 * 16]);  // 13b
            final int a1 = (in[inPos + 1 * 16] + in[inPos + 3 * 16]);
            final int a2 = (in[inPos + 1 * 16] - in[inPos + 3 * 16]);
            final int a3 = (in[inPos + 0 * 16] - in[inPos + 2 * 16]);
            tmp[0 + i * 4] = a0 + a1;  // 14b
            tmp[1 + i * 4] = a3 + a2;
            tmp[2 + i * 4] = a3 - a2;
            tmp[3 + i * 4] = a0 - a1;
        }
        for (int i = 0; i < 4; ++i) {
            final int a0 = (tmp[0 + i] + tmp[8 + i]);  // 15b
            final int a1 = (tmp[4 + i] + tmp[12 + i]);
            final int a2 = (tmp[4 + i] - tmp[12 + i]);
            final int a3 = (tmp[0 + i] - tmp[8 + i]);
            final int b0 = a0 + a1;  // 16b
            final int b1 = a3 + a2;
            final int b2 = a3 - a2;
            final int b3 = a0 - a1;
            out[outOff + 0 + i] = (short) (b0 >> 1);  // 15b
            out[outOff + 4 + i] = (short) (b1 >> 1);
            out[outOff + 8 + i] = (short) (b2 >> 1);
            out[outOff + 12 + i] = (short) (b3 >> 1);
        }
    }

    /**
     * Inverse Walsh-Hadamard transform (Paragraph 14.3): writes the 16 DC coefficients to {@code out[0], out[16], ...,
     * out[240]} and leaves the other entries untouched.
     *
     * @libwebp src/dsp/dec.c TransformWHT_C
     */
    public static void transformWht(short[] in, int inOff, short[] out, int outOff) {
        final int[] tmp = new int[16];
        for (int i = 0; i < 4; ++i) {
            final int a0 = in[inOff + 0 + i] + in[inOff + 12 + i];
            final int a1 = in[inOff + 4 + i] + in[inOff + 8 + i];
            final int a2 = in[inOff + 4 + i] - in[inOff + 8 + i];
            final int a3 = in[inOff + 0 + i] - in[inOff + 12 + i];
            tmp[0 + i] = a0 + a1;
            tmp[8 + i] = a0 - a1;
            tmp[4 + i] = a3 + a2;
            tmp[12 + i] = a3 - a2;
        }
        int outPos = outOff;
        for (int i = 0; i < 4; ++i) {
            final int dc = tmp[0 + i * 4] + 3;  // w/ rounder
            final int a0 = dc + tmp[3 + i * 4];
            final int a1 = tmp[1 + i * 4] + tmp[2 + i * 4];
            final int a2 = tmp[1 + i * 4] - tmp[2 + i * 4];
            final int a3 = dc - tmp[3 + i * 4];
            out[outPos] = (short) ((a0 + a1) >> 3);
            out[outPos + 16] = (short) ((a3 + a2) >> 3);
            out[outPos + 32] = (short) ((a0 - a1) >> 3);
            out[outPos + 48] = (short) ((a3 - a2) >> 3);
            outPos += 64;
        }
    }
}
