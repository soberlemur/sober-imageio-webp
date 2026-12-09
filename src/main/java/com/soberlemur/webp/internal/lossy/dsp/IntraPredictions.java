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
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.C8DC8;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.C8HE8;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.C8TM8;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.C8VE8;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I16DC16;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I16HE16;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I16TM16;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I16VE16;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4DC4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4HD4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4HE4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4HU4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4LD4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4RD4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4TM4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4VE4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4VL4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4VR4;

/**
 * Intra predictions: every 16x16 luma, 8x8 chroma and 4x4 luma mode, written into the prediction buffer at the
 * offsets of {@link DspConstants} ({@code I16DC16}, {@code C8DC8}, {@code I4DC4}, ...). A C {@code NULL} {@code left}
 * or {@code top} (samples outside the picture) is a {@code null} array. {@code left[-1]} is the top-left sample, read at
 * {@code leftOff - 1}.
 */
public final class IntraPredictions {

    private IntraPredictions() {
        // static kernels only
    }

    /**
     * @libwebp src/dsp/enc.c Fill
     */
    static void fill(byte[] dst, int dstOff, int value, int size) {
        for (int j = 0; j < size; ++j) {
            fillRow(dst, dstOff + j * BPS, size, (byte) value);
        }
    }

    /**
     * The {@code memset} of a row of 8 or 16 samples, as a loop: faster than {@code Arrays.fill} on rows this short.
     */
    private static void fillRow(byte[] dst, int dstOff, int size, byte value) {
        for (int i = 0; i < size; ++i) {
            dst[dstOff + i] = value;
        }
    }

    /**
     * @libwebp src/dsp/enc.c VerticalPred
     */
    private static void verticalPred(byte[] dst, int dstOff, byte[] top, int topOff, int size) {
        if (top == null) {
            fill(dst, dstOff, 127, size);
        } else {
            for (int j = 0; j < size; ++j) {
                System.arraycopy(top, topOff, dst, dstOff + j * BPS, size);
            }
        }
    }

    /**
     * @libwebp src/dsp/enc.c HorizontalPred
     */
    private static void horizontalPred(byte[] dst, int dstOff, byte[] left, int leftOff, int size) {
        if (left == null) {
            fill(dst, dstOff, 129, size);
        } else {
            for (int j = 0; j < size; ++j) {
                fillRow(dst, dstOff + j * BPS, size, left[leftOff + j]);
            }
        }
    }

    /**
     * @libwebp src/dsp/enc.c TrueMotion
     */
    private static void trueMotion(byte[] dst, int dstOff, byte[] left, int leftOff, byte[] top, int topOff, int size) {
        if (left == null) {
            // true motion without left samples (hence: with default 129 value)
            // is equivalent to VE prediction where you just copy the top samples.
            // Note that if top samples are not available, the default value is
            // then 129, and not 127 as in the VerticalPred case.
            if (top == null) {
                fill(dst, dstOff, 129, size);
            } else {
                verticalPred(dst, dstOff, top, topOff, size);
            }
        } else if (top == null) {
            horizontalPred(dst, dstOff, left, leftOff, size);
        } else {
            // clip and clipTable are offsets into the clip1[] table of InitTables()
            final int clip = 255 - (left[leftOff - 1] & 0xff);
            int dstPos = dstOff;
            for (int y = 0; y < size; ++y) {
                final int clipTable = clip + (left[leftOff + y] & 0xff);
                for (int x = 0; x < size; ++x) {
                    dst[dstPos + x] = (byte) EncClipTables.clip1(clipTable + (top[topOff + x] & 0xff));
                }
                dstPos += BPS;
            }
        }
    }

    /**
     * @libwebp src/dsp/enc.c DCMode
     */
    private static void dcMode(byte[] dst, int dstOff, byte[] left, int leftOff, byte[] top, int topOff, int size, int round, int shift) {
        int dc = 0;
        if (top == null) {
            if (left == null) {  // no top, no left, nothing.
                dc = 0x80;
            } else {  // left but no top
                for (int j = 0; j < size; ++j) {
                    dc += left[leftOff + j] & 0xff;
                }
                dc += dc;
                dc = (dc + round) >> shift;
            }
        } else {
            for (int j = 0; j < size; ++j) {
                dc += top[topOff + j] & 0xff;
            }
            if (left == null) {  // top, but no left
                dc += dc;
            } else {  // top and left present
                for (int j = 0; j < size; ++j) {
                    dc += left[leftOff + j] & 0xff;
                }
            }
            dc = (dc + round) >> shift;
        }
        fill(dst, dstOff, dc, size);
    }

    /**
     * Chroma 8x8 prediction (paragraph 12.2). The U samples are {@code left[0..7]} and {@code top[0..7]}, the V samples
     * {@code left[16..23]} and {@code top[8..15]}.
     *
     * @libwebp src/dsp/enc.c IntraChromaPreds_C
     */
    public static void encPredChroma8(byte[] dst, int dstOff, byte[] left, int leftOff, byte[] top, int topOff) {
        int dstPos = dstOff;
        int leftPos = leftOff;
        int topPos = topOff;
        // U block
        dcMode(dst, C8DC8 + dstPos, left, leftPos, top, topPos, 8, 8, 4);
        verticalPred(dst, C8VE8 + dstPos, top, topPos, 8);
        horizontalPred(dst, C8HE8 + dstPos, left, leftPos, 8);
        trueMotion(dst, C8TM8 + dstPos, left, leftPos, top, topPos, 8);
        // V block
        dstPos += 8;
        if (top != null) {
            topPos += 8;
        }
        if (left != null) {
            leftPos += 16;
        }
        dcMode(dst, C8DC8 + dstPos, left, leftPos, top, topPos, 8, 8, 4);
        verticalPred(dst, C8VE8 + dstPos, top, topPos, 8);
        horizontalPred(dst, C8HE8 + dstPos, left, leftPos, 8);
        trueMotion(dst, C8TM8 + dstPos, left, leftPos, top, topPos, 8);
    }

    /**
     * Luma 16x16 prediction (paragraph 12.3).
     *
     * @libwebp src/dsp/enc.c Intra16Preds_C
     */
    public static void encPredLuma16(byte[] dst, int dstOff, byte[] left, int leftOff, byte[] top, int topOff) {
        dcMode(dst, I16DC16 + dstOff, left, leftOff, top, topOff, 16, 16, 5);
        verticalPred(dst, I16VE16 + dstOff, top, topOff, 16);
        horizontalPred(dst, I16HE16 + dstOff, left, leftOff, 16);
        trueMotion(dst, I16TM16 + dstOff, left, leftOff, top, topOff, 16);
    }

    /**
     * Luma 4x4 prediction. Left samples are top[-5 .. -2], top_left is top[-1], top are located at top[0..3], and top
     * right is top[4..7].
     *
     * @libwebp src/dsp/enc.c Intra4Preds_C
     */
    public static void encPredLuma4(byte[] dst, int dstOff, byte[] top, int topOff) {
        Intra4Predictions.dc4(dst, I4DC4 + dstOff, top, topOff);
        Intra4Predictions.tm4(dst, I4TM4 + dstOff, top, topOff);
        Intra4Predictions.ve4(dst, I4VE4 + dstOff, top, topOff);
        Intra4Predictions.he4(dst, I4HE4 + dstOff, top, topOff);
        Intra4Predictions.rd4(dst, I4RD4 + dstOff, top, topOff);
        Intra4Predictions.vr4(dst, I4VR4 + dstOff, top, topOff);
        Intra4Predictions.ld4(dst, I4LD4 + dstOff, top, topOff);
        Intra4Predictions.vl4(dst, I4VL4 + dstOff, top, topOff);
        Intra4Predictions.hd4(dst, I4HD4 + dstOff, top, topOff);
        Intra4Predictions.hu4(dst, I4HU4 + dstOff, top, topOff);
    }
}
