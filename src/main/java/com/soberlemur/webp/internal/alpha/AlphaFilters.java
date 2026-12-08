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
 * Ported from libwebp src/dsp/dsp.h, src/dsp/filters.c, src/utils/filters_utils.c. In this repository libwebp's
 * COPYING, PATENTS and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the
 * BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.alpha;

/**
 * Spatial prediction using various filters, and the quick estimate of a potentially interesting filter mode to try.
 * Only the filters are ported: the unfilters are decoder-only.
 */
final class AlphaFilters {

    /**
     * Filter types: the values of WEBP_FILTER_TYPE, used as indices and in bit arithmetic.
     *
     * @libwebp src/dsp/dsp.h WEBP_FILTER_TYPE
     */
    static final int WEBP_FILTER_NONE = 0;
    static final int WEBP_FILTER_HORIZONTAL = 1;
    static final int WEBP_FILTER_VERTICAL = 2;
    static final int WEBP_FILTER_GRADIENT = 3;
    static final int WEBP_FILTER_LAST = WEBP_FILTER_GRADIENT + 1;  // end marker
    static final int WEBP_FILTER_BEST = 5;  // meta-types
    static final int WEBP_FILTER_FAST = 6;

    private static final int SMAX = 16;

    private AlphaFilters() {
        // static kernels only
    }

    /**
     * @libwebp src/dsp/filters.c PredictLine_C
     */
    private static void predictLine(byte[] src, int srcPos, byte[] pred, int predPos, byte[] dst, int dstPos, int length) {
        for (int i = 0; i < length; ++i) {
            dst[dstPos + i] = (byte) (src[srcPos + i] - pred[predPos + i]);
        }
    }

    //------------------------------------------------------------------------------
    // Horizontal filter.

    /**
     * @libwebp src/dsp/filters.c DoHorizontalFilter_C
     */
    private static void doHorizontalFilter(byte[] in, int width, int height, int stride, byte[] out) {
        int preds = 0;
        int inPos = 0;
        int outPos = 0;

        // Leftmost pixel is the same as input for topmost scanline.
        out[0] = in[0];
        predictLine(in, inPos + 1, in, preds, out, outPos + 1, width - 1);
        preds += stride;
        inPos += stride;
        outPos += stride;

        // Filter line-by-line.
        for (int row = 1; row < height; ++row) {
            // Leftmost pixel is predicted from above.
            predictLine(in, inPos, in, preds - stride, out, outPos, 1);
            predictLine(in, inPos + 1, in, preds, out, outPos + 1, width - 1);
            preds += stride;
            inPos += stride;
            outPos += stride;
        }
    }

    //------------------------------------------------------------------------------
    // Vertical filter.

    /**
     * @libwebp src/dsp/filters.c DoVerticalFilter_C
     */
    private static void doVerticalFilter(byte[] in, int width, int height, int stride, byte[] out) {
        int preds = 0;
        int inPos = 0;
        int outPos = 0;

        // Very first top-left pixel is copied.
        out[0] = in[0];
        // Rest of top scan-line is left-predicted.
        predictLine(in, inPos + 1, in, preds, out, outPos + 1, width - 1);
        inPos += stride;
        outPos += stride;

        // Filter line-by-line.
        for (int row = 1; row < height; ++row) {
            predictLine(in, inPos, in, preds, out, outPos, width);
            preds += stride;
            inPos += stride;
            outPos += stride;
        }
    }

    //------------------------------------------------------------------------------
    // Gradient filter.

    /**
     * Clips {@code a + b - c} to 8 bits. The two C functions are identical.
     *
     * @libwebp src/dsp/filters.c GradientPredictor_C
     * @libwebp src/utils/filters_utils.c GradientPredictor
     */
    static int gradientPredictor(int a, int b, int c) {
        final int g = a + b - c;
        return ((g & ~0xff) == 0) ? g : (g < 0) ? 0 : 255;  // clip to 8bit
    }

    /**
     * @libwebp src/dsp/filters.c DoGradientFilter_C
     */
    private static void doGradientFilter(byte[] in, int width, int height, int stride, byte[] out) {
        int preds = 0;
        int inPos = 0;
        int outPos = 0;

        // left prediction for top scan-line
        out[0] = in[0];
        predictLine(in, inPos + 1, in, preds, out, outPos + 1, width - 1);
        preds += stride;
        inPos += stride;
        outPos += stride;

        // Filter line-by-line.
        for (int row = 1; row < height; ++row) {
            // leftmost pixel: predict from above.
            predictLine(in, inPos, in, preds - stride, out, outPos, 1);
            for (int w = 1; w < width; ++w) {
                final int pred = gradientPredictor(in[preds + w - 1] & 0xff, in[preds + w - stride] & 0xff, in[preds + w - stride - 1] & 0xff);
                out[outPos + w] = (byte) (in[inPos + w] - pred);
            }
            preds += stride;
            inPos += stride;
            outPos += stride;
        }
    }

    //------------------------------------------------------------------------------

    /**
     * @libwebp src/dsp/filters.c HorizontalFilter_C
     */
    private static void horizontalFilter(byte[] data, int width, int height, int stride, byte[] filteredData) {
        doHorizontalFilter(data, width, height, stride, filteredData);
    }

    /**
     * @libwebp src/dsp/filters.c VerticalFilter_C
     */
    private static void verticalFilter(byte[] data, int width, int height, int stride, byte[] filteredData) {
        doVerticalFilter(data, width, height, stride, filteredData);
    }

    /**
     * @libwebp src/dsp/filters.c GradientFilter_C
     */
    private static void gradientFilter(byte[] data, int width, int height, int stride, byte[] filteredData) {
        doGradientFilter(data, width, height, stride, filteredData);
    }

    /**
     * Filter the given data using the given predictor, as {@code WebPFilters[filter]}. 'data' corresponds to a
     * 2-dimensional pixel array of size (stride * height) in raster order. 'stride' is number of bytes per scan line
     * (with possible padding). 'filteredData' should be pre-allocated.
     *
     * @param filter WEBP_FILTER_HORIZONTAL, WEBP_FILTER_VERTICAL or WEBP_FILTER_GRADIENT
     * @throws IllegalArgumentException for WEBP_FILTER_NONE, whose entry is NULL, and any other value
     * @libwebp src/dsp/filters.c WebPFilters
     */
    static void webPFilters(int filter, byte[] data, int width, int height, int stride, byte[] filteredData) {
        switch (filter) {
            case WEBP_FILTER_HORIZONTAL -> horizontalFilter(data, width, height, stride, filteredData);
            case WEBP_FILTER_VERTICAL -> verticalFilter(data, width, height, stride, filteredData);
            case WEBP_FILTER_GRADIENT -> gradientFilter(data, width, height, stride, filteredData);
            default -> throw new IllegalArgumentException("No filter function for filter " + filter);
        }
    }

    // -----------------------------------------------------------------------------
    // Quick estimate of a potentially interesting filter mode to try.

    /**
     * @return the scoring diff, in [0..SMAX)
     * @libwebp src/utils/filters_utils.c SDIFF
     */
    private static int sdiff(int a, int b) {
        return Math.abs(a - b) >> 4;
    }

    /**
     * Fast estimate of a potentially good filter.
     *
     * @param data the {@code width x height} plane, without padding
     * @return a filter in [WEBP_FILTER_NONE, WEBP_FILTER_GRADIENT]
     * @libwebp src/utils/filters_utils.c WebPEstimateBestFilter
     */
    static int estimateBestFilter(byte[] data, int width, int height) {
        final int[] bins = new int[WEBP_FILTER_LAST * SMAX];  // int bins[WEBP_FILTER_LAST][SMAX]

        // We only sample every other pixels. That's enough.
        for (int j = 2; j < height - 1; j += 2) {
            final int p = j * width;
            int mean = data[p] & 0xff;
            for (int i = 2; i < width - 1; i += 2) {
                final int pi = data[p + i] & 0xff;
                final int diff0 = sdiff(pi, mean);
                final int diff1 = sdiff(pi, data[p + i - 1] & 0xff);
                final int diff2 = sdiff(pi, data[p + i - width] & 0xff);
                final int gradPred = gradientPredictor(data[p + i - 1] & 0xff, data[p + i - width] & 0xff, data[p + i - width - 1] & 0xff);
                final int diff3 = sdiff(pi, gradPred);
                bins[WEBP_FILTER_NONE * SMAX + diff0] = 1;
                bins[WEBP_FILTER_HORIZONTAL * SMAX + diff1] = 1;
                bins[WEBP_FILTER_VERTICAL * SMAX + diff2] = 1;
                bins[WEBP_FILTER_GRADIENT * SMAX + diff3] = 1;
                mean = (3 * mean + pi + 2) >> 2;
            }
        }
        int bestFilter = WEBP_FILTER_NONE;
        int bestScore = 0x7fffffff;
        for (int filter = WEBP_FILTER_NONE; filter < WEBP_FILTER_LAST; ++filter) {
            int score = 0;
            for (int i = 0; i < SMAX; ++i) {
                if (bins[filter * SMAX + i] > 0) {
                    score += i;
                }
            }
            if (score < bestScore) {
                bestScore = score;
                bestFilter = filter;
            }
        }
        return bestFilter;
    }
}
