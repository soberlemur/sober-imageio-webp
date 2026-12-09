/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011, 2018 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/dsp/enc.c, src/dsp/quant.h, src/enc/vp8i_enc.h. In this repository libwebp's COPYING, PATENTS
 * and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.lossy.dsp;

import com.soberlemur.webp.internal.lossy.dsp.Vp8Matrix;

import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.BPS;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.MAX_LEVEL;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.QFIX;

/**
 * Simple quantization of coefficient blocks ({@code int16_t[16]}, in zigzag order on output) and the flatness tests
 * of quant.h.
 */
public final class QuantizeDsp {

    /**
     * @libwebp src/dsp/enc.c kZigzag
     */
    private static final int[] K_ZIGZAG = { 0, 1, 4, 8, 5, 2, 3, 6, 9, 12, 13, 10, 7, 11, 14, 15 };

    private QuantizeDsp() {
        // static kernels only
    }

    /**
     * Fun fact: this is the _only_ line where we're actually being lossy and discarding bits. The arguments and the
     * arithmetic are {@code uint32_t}.
     *
     * @libwebp src/enc/vp8i_enc.h QUANTDIV
     */
    public static int quantDiv(int n, int iQ, int b) {
        return (n * iQ + b) >>> QFIX;
    }

    /**
     * Simple quantization. Quantizes {@code in} in place (dequantized values) and writes the levels to {@code out} in
     * zigzag order.
     *
     * @return 1 if any level is non-zero, 0 otherwise
     * @libwebp src/dsp/enc.c QuantizeBlock_C
     */
    public static int quantizeBlock(short[] in, int inOff, short[] out, int outOff, Vp8Matrix mtx) {
        int last = -1;
        for (int n = 0; n < 16; ++n) {
            final int j = K_ZIGZAG[n];
            final int v = in[inOff + j];
            final boolean sign = (v < 0);
            // Math.abs where C has (sign ? -in[j] : in[j]): C2 compiles the ternary to a branch, which the random signs
            // of the coefficients make unpredictable, and Math.abs without one
            final int coeff = Math.abs(v) + mtx.sharpen()[j];
            if (Integer.compareUnsigned(coeff, mtx.zthresh()[j]) > 0) {
                final int q = mtx.q()[j];
                final int iQ = mtx.iq()[j];
                final int b = mtx.bias()[j];
                int level = quantDiv(coeff, iQ, b);
                if (level > MAX_LEVEL) {
                    level = MAX_LEVEL;
                }
                if (sign) {
                    level = -level;
                }
                in[inOff + j] = (short) (level * q);
                out[outOff + n] = (short) level;
                last = n;  // C tests level != 0, always true: a coefficient above zthresh quantizes to at least 1
            } else {
                out[outOff + n] = 0;
                in[inOff + j] = 0;
            }
        }
        return (last >= 0) ? 1 : 0;
    }

    /**
     * Quantizes the two blocks {@code in[0..15]} and {@code in[16..31]}.
     *
     * @return bit 0 and bit 1 set for a non-zero first and second block
     * @libwebp src/dsp/enc.c Quantize2Blocks_C
     */
    public static int quantize2Blocks(short[] in, int inOff, short[] out, int outOff, Vp8Matrix mtx) {
        int nz;
        nz = quantizeBlock(in, inOff + 0 * 16, out, outOff + 0 * 16, mtx) << 0;
        nz |= quantizeBlock(in, inOff + 1 * 16, out, outOff + 1 * 16, mtx) << 1;
        return nz;
    }

    /**
     * Quantization of the luma DC (WHT) coefficients: {@code VP8EncQuantizeBlockWHT}, which {@code VP8EncDspInit()} points
     * to {@code QuantizeBlock_C}.
     *
     * @return 1 if any level is non-zero, 0 otherwise
     */
    public static int quantizeBlockWht(short[] in, int inOff, short[] out, int outOff, Vp8Matrix mtx) {
        return quantizeBlock(in, inOff, out, outOff, mtx);
    }

    /**
     * @return true if the {@code numBlocks} blocks of levels have at most {@code thresh} non-zero AC coefficients
     * @libwebp src/dsp/quant.h IsFlat
     */
    public static boolean isFlat(short[] levels, int levelsOff, int numBlocks, int thresh) {
        int score = 0;
        boolean flat = true;
        int levelsPos = levelsOff;
        for (int block = numBlocks; flat && block > 0; --block) {  // TODO(skal): refine positional scoring?
            for (int i = 1; flat && i < 16; ++i) {  // omit DC, we're only interested in AC
                score += (levels[levelsPos + i] != 0) ? 1 : 0;
                flat = score <= thresh;
            }
            levelsPos += 16;
        }
        return flat;
    }

    /**
     * C compares each row with four {@code memcmp} calls against {@code src[0] * 0x01010101u}, which is a byte by byte
     * comparison of the 16 samples with {@code src[0]}.
     *
     * @return true if the 16x16 block has a single value
     * @libwebp src/dsp/quant.h IsFlatSource16
     */
    public static boolean isFlatSource16(byte[] src, int srcOff) {
        final byte v = src[srcOff];
        boolean flat = true;
        int srcPos = srcOff;
        for (int i = 0; flat && i < 16; ++i) {
            for (int x = 0; flat && x < 16; ++x) {
                flat = src[srcPos + x] == v;
            }
            srcPos += BPS;
        }
        return flat;
    }
}
