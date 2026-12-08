/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/dsp/enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy.dsp;

import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.BPS;

/**
 * Metrics between two sample blocks of stride {@link DspConstants#BPS}: the sum of squared errors, the block means and
 * the texture distortion, which tries to match the spectral content (weighted) between source and reconstructed
 * samples.
 */
public final class Distortion {

    private Distortion() {
        // static kernels only
    }

    /**
     * @libwebp src/dsp/enc.c GetSSE
     */
    private static int getSse(byte[] a, int aOff, byte[] b, int bOff, int w, int h) {
        int count = 0;
        int aPos = aOff;
        int bPos = bOff;
        for (int y = 0; y < h; ++y) {
            for (int x = 0; x < w; ++x) {
                final int diff = (a[aPos + x] & 0xff) - (b[bPos + x] & 0xff);
                count += diff * diff;
            }
            aPos += BPS;
            bPos += BPS;
        }
        return count;
    }

    /**
     * @libwebp src/dsp/enc.c SSE16x16_C
     */
    public static int sse16x16(byte[] a, int aOff, byte[] b, int bOff) {
        return getSse(a, aOff, b, bOff, 16, 16);
    }

    /**
     * @libwebp src/dsp/enc.c SSE16x8_C
     */
    public static int sse16x8(byte[] a, int aOff, byte[] b, int bOff) {
        return getSse(a, aOff, b, bOff, 16, 8);
    }

    /**
     * @libwebp src/dsp/enc.c SSE8x8_C
     */
    public static int sse8x8(byte[] a, int aOff, byte[] b, int bOff) {
        return getSse(a, aOff, b, bOff, 8, 8);
    }

    /**
     * @libwebp src/dsp/enc.c SSE4x4_C
     */
    public static int sse4x4(byte[] a, int aOff, byte[] b, int bOff) {
        return getSse(a, aOff, b, bOff, 4, 4);
    }

    /**
     * Sums of the four 4x4 blocks of a 16x4 strip.
     *
     * @param dc the C {@code uint32_t dc[4]}, at {@code dcOff}
     * @libwebp src/dsp/enc.c Mean16x4_C
     */
    public static void mean16x4(byte[] ref, int refOff, int[] dc, int dcOff) {
        int refPos = refOff;
        for (int k = 0; k < 4; ++k) {
            int avg = 0;
            for (int y = 0; y < 4; ++y) {
                for (int x = 0; x < 4; ++x) {
                    avg += ref[refPos + x + y * BPS] & 0xff;
                }
            }
            dc[dcOff + k] = avg;
            refPos += 4;  // go to next 4x4 block.
        }
    }

    /**
     * Hadamard transform. Returns the weighted sum of the absolute value of transformed coefficients. w[] contains a
     * row-major 4 by 4 symmetric matrix.
     *
     * @param w the C {@code uint16_t w[16]}
     * @libwebp src/dsp/enc.c TTransform
     */
    private static int tTransform(byte[] in, int inOff, int[] w) {
        int sum = 0;
        final int[] tmp = new int[16];
        int inPos = inOff;
        // horizontal pass
        for (int i = 0; i < 4; ++i, inPos += BPS) {
            final int a0 = (in[inPos] & 0xff) + (in[inPos + 2] & 0xff);
            final int a1 = (in[inPos + 1] & 0xff) + (in[inPos + 3] & 0xff);
            final int a2 = (in[inPos + 1] & 0xff) - (in[inPos + 3] & 0xff);
            final int a3 = (in[inPos] & 0xff) - (in[inPos + 2] & 0xff);
            tmp[0 + i * 4] = a0 + a1;
            tmp[1 + i * 4] = a3 + a2;
            tmp[2 + i * 4] = a3 - a2;
            tmp[3 + i * 4] = a0 - a1;
        }
        // vertical pass
        for (int i = 0, wPos = 0; i < 4; ++i, ++wPos) {
            final int a0 = tmp[0 + i] + tmp[8 + i];
            final int a1 = tmp[4 + i] + tmp[12 + i];
            final int a2 = tmp[4 + i] - tmp[12 + i];
            final int a3 = tmp[0 + i] - tmp[8 + i];
            final int b0 = a0 + a1;
            final int b1 = a3 + a2;
            final int b2 = a3 - a2;
            final int b3 = a0 - a1;

            sum += w[wPos] * Math.abs(b0);
            sum += w[wPos + 4] * Math.abs(b1);
            sum += w[wPos + 8] * Math.abs(b2);
            sum += w[wPos + 12] * Math.abs(b3);
        }
        return sum;
    }

    /**
     * @param w the C {@code uint16_t w[16]} weights
     * @libwebp src/dsp/enc.c Disto4x4_C
     */
    public static int tDisto4x4(byte[] a, int aOff, byte[] b, int bOff, int[] w) {
        final int sum1 = tTransform(a, aOff, w);
        final int sum2 = tTransform(b, bOff, w);
        return Math.abs(sum2 - sum1) >> 5;
    }

    /**
     * @param w the C {@code uint16_t w[16]} weights
     * @libwebp src/dsp/enc.c Disto16x16_C
     */
    public static int tDisto16x16(byte[] a, int aOff, byte[] b, int bOff, int[] w) {
        int d = 0;
        for (int y = 0; y < 16 * BPS; y += 4 * BPS) {
            for (int x = 0; x < 16; x += 4) {
                d += tDisto4x4(a, aOff + x + y, b, bOff + x + y, w);
            }
        }
        return d;
    }
}
