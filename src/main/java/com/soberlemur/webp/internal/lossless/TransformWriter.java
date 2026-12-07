/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2012 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/vp8l_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.Vp8lBitWriter;
import com.soberlemur.webp.internal.encode.Progress;
import com.soberlemur.webp.internal.lossless.dsp.ColorTransformDsp;

import static com.soberlemur.webp.internal.FormatConstants.CROSS_COLOR_TRANSFORM;
import static com.soberlemur.webp.internal.FormatConstants.MIN_TRANSFORM_BITS;
import static com.soberlemur.webp.internal.FormatConstants.NUM_TRANSFORM_BITS;
import static com.soberlemur.webp.internal.FormatConstants.PREDICTOR_TRANSFORM;
import static com.soberlemur.webp.internal.FormatConstants.SUBTRACT_GREEN_TRANSFORM;
import static com.soberlemur.webp.internal.FormatConstants.TRANSFORM_PRESENT;
import static com.soberlemur.webp.internal.lossless.HistogramClustering.subSampleSize;
import static com.soberlemur.webp.internal.lossless.PredictorTransform.MAX_TRANSFORM_BITS;

/**
 * Applies the subtract green, predictor and cross color transforms and writes them.
 */
final class TransformWriter {

    // Empirical value for which it becomes too computationally expensive to compute the best predictor image.
    private static final int MAX_PREDICTOR_IMAGE_SIZE = 1 << 14;

    private TransformWriter() {
        // static algorithms only
    }

    /**
     * @libwebp src/enc/vp8l_enc.c ApplySubtractGreen
     */
    static void applySubtractGreen(Vp8lEncoder enc, int width, int height, Vp8lBitWriter bw) {
        bw.putBits(TRANSFORM_PRESENT, 1);
        bw.putBits(SUBTRACT_GREEN_TRANSFORM, 2);
        ColorTransformDsp.subtractGreenFromBlueAndRed(enc.argb(), 0, width * height);
    }

    /**
     * @return the bits of the predictor image
     * @libwebp src/enc/vp8l_enc.c ApplyPredictFilter
     */
    static int applyPredictFilter(Vp8lEncoder enc, int width, int height, int quality, boolean lowEffort, boolean usedSubtractGreen,
            Vp8lBitWriter bw, int percentRange, Progress progress) throws WebPEncodingException {
        final int nearLosslessStrength = enc.usePalette() ? 100 : enc.config().nearLossless();
        final int method = enc.config().method();
        final int maxBits = EncoderAnalysis.clampBits(width, height, enc.predictorTransformBits(), MIN_TRANSFORM_BITS,
                MAX_TRANSFORM_BITS, MAX_PREDICTOR_IMAGE_SIZE);
        final int minBits = EncoderAnalysis.clampBits(width, height, maxBits - 2 * (method > 4 ? method - 4 : 0), MIN_TRANSFORM_BITS,
                MAX_TRANSFORM_BITS, MAX_PREDICTOR_IMAGE_SIZE);

        final int bestBits = PredictorTransform.residualImage(width, height, minBits, maxBits, lowEffort, enc.argb(), enc.argbScratch(),
                enc.transformData(), nearLosslessStrength, enc.config().exact(), usedSubtractGreen, progress, percentRange / 2);
        bw.putBits(TRANSFORM_PRESENT, 1);
        bw.putBits(PREDICTOR_TRANSFORM, 2);
        bw.putBits(bestBits - MIN_TRANSFORM_BITS, NUM_TRANSFORM_BITS);
        ImageEncoder.encodeImageNoHuffman(bw, enc.transformData(), enc.hashChain(), enc.refs(), subSampleSize(width, bestBits),
                subSampleSize(height, bestBits), quality, lowEffort, progress, percentRange - percentRange / 2);
        return bestBits;
    }

    /**
     * @return the bits of the cross color image
     * @libwebp src/enc/vp8l_enc.c ApplyCrossColorFilter
     */
    static int applyCrossColorFilter(Vp8lEncoder enc, int width, int height, int quality, boolean lowEffort, Vp8lBitWriter bw,
            int percentRange, Progress progress) throws WebPEncodingException {
        final int minBits = enc.crossColorTransformBits();
        final int bestBits = CrossColorTransform.colorSpaceTransform(width, height, minBits, quality, enc.argb(), enc.transformData(),
                progress, percentRange / 2);
        bw.putBits(TRANSFORM_PRESENT, 1);
        bw.putBits(CROSS_COLOR_TRANSFORM, 2);
        bw.putBits(bestBits - MIN_TRANSFORM_BITS, NUM_TRANSFORM_BITS);
        ImageEncoder.encodeImageNoHuffman(bw, enc.transformData(), enc.hashChain(), enc.refs(), subSampleSize(width, bestBits),
                subSampleSize(height, bestBits), quality, lowEffort, progress, percentRange - percentRange / 2);
        return bestBits;
    }
}
