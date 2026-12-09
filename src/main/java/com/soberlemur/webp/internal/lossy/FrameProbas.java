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
 * Ported from libwebp src/enc/frame_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy;

import java.util.Arrays;

import static com.soberlemur.webp.internal.lossy.Costs.bitCost;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_MB_SEGMENTS;

/**
 * The probabilities of a frame deduced from the statistics of a pass: skip, token and segment probabilities.
 */
final class FrameProbas {

    private static final int SKIP_PROBA_THRESHOLD = 250;  // value below which using skip_proba is OK.

    private FrameProbas() {
        // static functions only
    }

    /**
     * Reset the statistics about: number of skips, token proba, level cost,...
     *
     * @libwebp src/enc/frame_enc.c ResetStats
     */
    static void resetStats(Vp8Encoder enc) {
        final Vp8EncProba proba = enc.proba();
        proba.calculateLevelCosts();
        proba.nbSkip(0);
    }

    /**
     * Skip decision probability.
     *
     * @libwebp src/enc/frame_enc.c CalcSkipProba
     */
    private static int calcSkipProba(long nb, long total) {
        // total, the macroblock count, is never 0
        return (int) ((total != 0) ? (total - nb) * 255 / total : 255);
    }

    /**
     * @return the bit-cost for coding the skip probability.
     * @libwebp src/enc/frame_enc.c FinalizeSkipProba
     */
    static int finalizeSkipProba(Vp8Encoder enc) {
        final Vp8EncProba proba = enc.proba();
        final int nbMbs = enc.mbW() * enc.mbH();
        final int nbEvents = proba.nbSkip();
        proba.skipProba(calcSkipProba(nbEvents, nbMbs));
        proba.useSkipProba(proba.skipProba() < SKIP_PROBA_THRESHOLD);
        int size = 256;  // 'use_skip_proba' bit
        if (proba.useSkipProba()) {
            size += nbEvents * bitCost(1, proba.skipProba()) + (nbMbs - nbEvents) * bitCost(0, proba.skipProba());
            size += 8 * 256;  // cost of signaling the 'skip_proba' itself.
        }
        return size;
    }

    /**
     * @libwebp src/enc/frame_enc.c CalcTokenProba
     */
    private static int calcTokenProba(int nb, int total) {
        assert nb <= total;
        return (nb != 0) ? (255 - nb * 255 / total) : 255;
    }

    /**
     * Cost of coding 'nb' 1's and 'total-nb' 0's using 'proba' probability.
     *
     * @libwebp src/enc/frame_enc.c BranchCost
     */
    private static int branchCost(int nb, int total, int proba) {
        return nb * bitCost(1, proba) + (total - nb) * bitCost(0, proba);
    }

    /**
     * @libwebp src/enc/frame_enc.c ResetTokenStats
     */
    static void resetTokenStats(Vp8Encoder enc) {
        Arrays.fill(enc.proba().stats(), 0);
    }

    /**
     * Collect statistics and deduce probabilities for next coding pass.
     *
     * @return the total bit-cost for coding the probability updates.
     * @libwebp src/enc/frame_enc.c FinalizeTokenProbas
     */
    static int finalizeTokenProbas(Vp8EncProba proba) {
        boolean hasChanged = false;
        int size = 0;
        final int[] stats = proba.stats();
        final int[] coeffs = proba.coeffs();
        for (int i = 0; i < coeffs.length; ++i) {
            final int nb = stats[i] & 0xffff;
            final int total = (stats[i] >>> 16) & 0xffff;
            final int updateProba = Tree.coeffsUpdateProba(i);
            final int oldP = Tree.coeffsProba0(i);
            final int newP = calcTokenProba(nb, total);
            final int oldCost = branchCost(nb, total, oldP) + bitCost(0, updateProba);
            final int newCost = branchCost(nb, total, newP) + bitCost(1, updateProba) + 8 * 256;
            final boolean useNewP = (oldCost > newCost);
            size += bitCost(useNewP ? 1 : 0, updateProba);
            if (useNewP) {  // only use proba that seem meaningful enough.
                coeffs[i] = newP;
                hasChanged |= (newP != oldP);  // always true: an unchanged probability never pays for its 8 bits
                size += 8 * 256;
            } else {
                coeffs[i] = oldP;
            }
        }
        proba.dirty(hasChanged);
        return size;
    }

    /**
     * Finalize Segment probability based on the coding tree.
     *
     * @libwebp src/enc/frame_enc.c GetProba
     */
    private static int getProba(int a, int b) {
        final int total = a + b;
        return (total == 0) ? 255  // that's the default probability.
                : (255 * a + total / 2) / total;  // rounded proba
    }

    /**
     * @libwebp src/enc/frame_enc.c ResetSegments
     */
    private static void resetSegments(Vp8Encoder enc) {
        Arrays.fill(enc.mbSegment(), 0, enc.mbW() * enc.mbH(), (byte) 0);
    }

    /**
     * @libwebp src/enc/frame_enc.c SetSegmentProbas
     */
    static void setSegmentProbas(Vp8Encoder enc) {
        final int[] p = new int[NUM_MB_SEGMENTS];
        final byte[] segments = enc.mbSegment();
        for (int n = 0; n < enc.mbW() * enc.mbH(); ++n) {
            ++p[segments[n]];
        }
        if (enc.stats() != null) {
            System.arraycopy(p, 0, enc.stats().segmentSize(), 0, NUM_MB_SEGMENTS);
        }
        if (enc.numSegments() > 1) {
            final int[] probas = enc.proba().segments();
            probas[0] = getProba(p[0] + p[1], p[2] + p[3]);
            probas[1] = getProba(p[0], p[1]);
            probas[2] = getProba(p[2], p[3]);

            // never all 255: with several segments, macroblocks are in more than one
            enc.updateMap((probas[0] != 255) || (probas[1] != 255) || (probas[2] != 255));
            if (!enc.updateMap()) {
                resetSegments(enc);
            }
            enc.segmentHdrSize(p[0] * (bitCost(0, probas[0]) + bitCost(0, probas[1]))
                    + p[1] * (bitCost(0, probas[0]) + bitCost(1, probas[1]))
                    + p[2] * (bitCost(1, probas[0]) + bitCost(0, probas[2]))
                    + p[3] * (bitCost(1, probas[0]) + bitCost(1, probas[2])));
        } else {
            enc.updateMap(false);
            enc.segmentHdrSize(0);
        }
    }
}
