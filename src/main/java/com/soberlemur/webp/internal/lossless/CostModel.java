/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2017 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/backward_references_cost_enc.c. In this repository libwebp's COPYING, PATENTS and
 * AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

import com.soberlemur.webp.internal.lossless.dsp.FastLog;
import com.soberlemur.webp.internal.lossless.dsp.PrefixCodes;

import java.util.Arrays;

import static com.soberlemur.webp.internal.FormatConstants.NUM_DISTANCE_CODES;
import static com.soberlemur.webp.internal.FormatConstants.NUM_LENGTH_CODES;
import static com.soberlemur.webp.internal.lossless.dsp.FastLog.LOG_2_PRECISION_BITS;

/**
 * Bit cost estimates of the symbols, built from the population counts of a set of backward references.
 *
 * @libwebp src/enc/backward_references_cost_enc.c CostModel
 */
final class CostModel {

    static final int VALUES_IN_BYTE = 256;

    private final int[] alpha = new int[VALUES_IN_BYTE];
    private final int[] red = new int[VALUES_IN_BYTE];
    private final int[] blue = new int[VALUES_IN_BYTE];
    private final int[] distance = new int[NUM_DISTANCE_CODES];
    private final int[] literal;

    CostModel(int cacheBits) {
        this.literal = new int[Histogram.numCodes(cacheBits)];
    }

    /**
     * @libwebp src/enc/backward_references_cost_enc.c ConvertPopulationCountTableToBitEstimates
     */
    static void convertPopulationCountTableToBitEstimates(int numSymbols, int[] populationCounts, int[] output) {
        int sum = 0;
        int nonzeros = 0;
        for (int i = 0; i < numSymbols; ++i) {
            sum += populationCounts[i];
            if (populationCounts[i] > 0) {
                ++nonzeros;
            }
        }
        if (nonzeros <= 1) {
            Arrays.fill(output, 0, numSymbols, 0);
        } else {
            final int logsum = FastLog.fastLog2(sum);
            for (int i = 0; i < numSymbols; ++i) {
                output[i] = logsum - FastLog.fastLog2(populationCounts[i]);
            }
        }
    }

    /**
     * @libwebp src/enc/backward_references_cost_enc.c CostModelBuild
     */
    void build(int xsize, int cacheBits, BackwardRefs refs) {
        final var histo = new Histogram(cacheBits);
        // The following code is similar to VP8LHistogramCreate but converts the distance to plane code.
        histo.init(cacheBits, true);
        histo.storeRefs(refs, true, xsize);
        convertPopulationCountTableToBitEstimates(Histogram.numCodes(histo.paletteCodeBits()), histo.literal(), literal);
        convertPopulationCountTableToBitEstimates(VALUES_IN_BYTE, histo.red(), red);
        convertPopulationCountTableToBitEstimates(VALUES_IN_BYTE, histo.blue(), blue);
        convertPopulationCountTableToBitEstimates(VALUES_IN_BYTE, histo.alpha(), alpha);
        convertPopulationCountTableToBitEstimates(NUM_DISTANCE_CODES, histo.distance(), distance);
    }

    /**
     * @libwebp src/enc/backward_references_cost_enc.c GetLiteralCost
     */
    long literalCost(int v) {
        return (long) alpha[v >>> 24] + red[(v >> 16) & 0xff] + literal[(v >> 8) & 0xff] + blue[v & 0xff];
    }

    /**
     * @libwebp src/enc/backward_references_cost_enc.c GetCacheCost
     */
    long cacheCost(int idx) {
        final int literalIdx = VALUES_IN_BYTE + NUM_LENGTH_CODES + idx;
        return literal[literalIdx];
    }

    /**
     * @libwebp src/enc/backward_references_cost_enc.c GetLengthCost
     */
    long lengthCost(int length) {
        return (long) literal[VALUES_IN_BYTE + PrefixCodes.code(length)] + ((long) PrefixCodes.extraBits(length) << LOG_2_PRECISION_BITS);
    }

    /**
     * @libwebp src/enc/backward_references_cost_enc.c GetDistanceCost
     */
    long distanceCost(int distance) {
        return (long) this.distance[PrefixCodes.code(distance)] + ((long) PrefixCodes.extraBits(distance) << LOG_2_PRECISION_BITS);
    }
}
