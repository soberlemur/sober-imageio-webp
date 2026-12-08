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
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.MAX_COEFF_THRESH;
import static com.soberlemur.webp.internal.lossy.dsp.EncClipTables.clipMax;

/**
 * Compute susceptibility based on DCT-coeff histograms: the higher, the "easier" the macroblock is to compress.
 */
public final class Histograms {

    /**
     * Offsets of the 16 luma, then 4 U and 4 V, 4x4 blocks in a buffer of stride {@link DspConstants#BPS}.
     *
     * @libwebp src/dsp/enc.c VP8DspScan
     */
    private static final int[] VP8_DSP_SCAN = {
            // Luma
            0 + 0 * BPS, 4 + 0 * BPS, 8 + 0 * BPS, 12 + 0 * BPS,
            0 + 4 * BPS, 4 + 4 * BPS, 8 + 4 * BPS, 12 + 4 * BPS,
            0 + 8 * BPS, 4 + 8 * BPS, 8 + 8 * BPS, 12 + 8 * BPS,
            0 + 12 * BPS, 4 + 12 * BPS, 8 + 12 * BPS, 12 + 12 * BPS,

            0 + 0 * BPS, 4 + 0 * BPS, 0 + 4 * BPS, 4 + 4 * BPS,  // U
            8 + 0 * BPS, 12 + 0 * BPS, 8 + 4 * BPS, 12 + 4 * BPS  // V
    };

    private Histograms() {
        // static kernels only
    }

    /**
     * general-purpose util function
     *
     * @param distribution the {@code MAX_COEFF_THRESH + 1} bins
     * @libwebp src/dsp/enc.c VP8SetHistogramData
     */
    public static void setHistogramData(int[] distribution, Vp8Histogram histo) {
        int maxValue = 0;
        int lastNonZero = 1;
        for (int k = 0; k <= MAX_COEFF_THRESH; ++k) {
            final int value = distribution[k];
            if (value > 0) {
                if (value > maxValue) {
                    maxValue = value;
                }
                lastNonZero = k;
            }
        }
        histo.maxValue(maxValue);
        histo.lastNonZero(lastNonZero);
    }

    /**
     * Collects the histogram of the forward-transformed differences between {@code ref} and {@code pred} for the 4x4
     * blocks {@code startBlock} (inclusive) to {@code endBlock} (exclusive) of {@code VP8DspScan}.
     *
     * @libwebp src/dsp/enc.c CollectHistogram_C
     */
    public static void collectHistogram(byte[] ref, int refOff, byte[] pred, int predOff, int startBlock, int endBlock, Vp8Histogram histo) {
        final int[] distribution = new int[MAX_COEFF_THRESH + 1];
        final short[] out = new short[16];
        for (int j = startBlock; j < endBlock; ++j) {
            Transforms.fTransform(ref, refOff + VP8_DSP_SCAN[j], pred, predOff + VP8_DSP_SCAN[j], out, 0);

            // Convert coefficients to bin.
            for (int k = 0; k < 16; ++k) {
                final int v = Math.abs(out[k]) >> 3;
                final int clippedValue = clipMax(v, MAX_COEFF_THRESH);
                ++distribution[clippedValue];
            }
        }
        setHistogramData(distribution, histo);
    }
}
