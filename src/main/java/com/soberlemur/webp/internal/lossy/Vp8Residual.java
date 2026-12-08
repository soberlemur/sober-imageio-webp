/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011, 2014 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/cost_enc.h, src/enc/cost_enc.c, src/dsp/cost.c. In this repository libwebp's COPYING,
 * PATENTS and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause
 * license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy;

import static com.soberlemur.webp.internal.lossy.Vp8Constants.MAX_VARIABLE_LEVEL;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_BANDS;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_CTX;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_PROBAS;

/**
 * On-the-fly info about the current set of residuals. Handy to avoid passing zillions of params. The C pointers
 * {@code prob}, {@code stats} and {@code costs} to the tables of one coefficient type are the encoder's arrays plus
 * the index of the type's first entry.
 *
 * @libwebp src/enc/cost_enc.h VP8Residual
 */
final class Vp8Residual {

    private int first;
    private int last;
    private short[] coeffs;
    private int coeffsIndex;
    private int coeffType;
    private int[] prob;
    private int probBase;
    private int[] stats;
    private int statsBase;
    private int[] costs;
    private int costsBase;
    private int[] levelCost;

    /**
     * @libwebp src/enc/cost_enc.c VP8InitResidual
     */
    void init(int first, int coeffType, Vp8EncProba proba) {
        this.coeffType = coeffType;
        this.prob = proba.coeffs();
        this.probBase = Vp8EncProba.probaIndex(coeffType, 0, 0);
        this.stats = proba.stats();
        this.statsBase = Vp8EncProba.probaIndex(coeffType, 0, 0);
        this.costs = proba.remappedCosts();
        this.costsBase = Vp8EncProba.remappedIndex(coeffType, 0, 0);
        this.levelCost = proba.levelCost();
        this.first = first;
    }

    /**
     * @libwebp src/dsp/cost.c SetResidualCoeffs_C
     */
    void setCoeffs(short[] coeffs, int coeffsIndex) {
        last = -1;
        assert first == 0 || coeffs[coeffsIndex] == 0;
        for (int n = 15; n >= 0 && last < 0; --n) {
            if (coeffs[coeffsIndex + n] != 0) {
                last = n;
            }
        }
        this.coeffs = coeffs;
        this.coeffsIndex = coeffsIndex;
    }

    /**
     * @return the index of {@code prob[band][ctx][0]}
     */
    private int prob(int band, int ctx) {
        return probBase + (band * NUM_CTX + ctx) * NUM_PROBAS;
    }

    /**
     * @return the index of {@code stats[band][ctx][0]}
     */
    private int stats(int band, int ctx) {
        return statsBase + (band * NUM_CTX + ctx) * NUM_PROBAS;
    }

    /**
     * @return the index in the level-cost array of the row {@code costs[n][ctx]}
     */
    private int costs(int n, int ctx) {
        return costs[costsBase + n * NUM_CTX + ctx];
    }

    /**
     * Mode costs.
     *
     * @libwebp src/dsp/cost.c GetResidualCost_C
     */
    int cost(int ctx0) {
        int n = first;
        // should be prob[VP8EncBands[n]], but it's equivalent for n=0 or 1
        final int p0 = prob[prob(n, ctx0)];
        int t = costs(n, ctx0);
        // bit_cost(1, p0) is already incorporated in t[] tables, but only if ctx != 0
        // (as required by the syntax). For ctx0 == 0, we need to add it here or it'll
        // be missing during the loop.
        int cost = (ctx0 == 0) ? Costs.bitCost(1, p0) : 0;
        if (last < 0) {
            return Costs.bitCost(0, p0);
        }
        for (; n < last; ++n) {
            final int v = Math.abs(coeffs[coeffsIndex + n]);
            final int ctx = (v >= 2) ? 2 : v;
            cost += Costs.levelCost(levelCost, t, v);
            t = costs(n + 1, ctx);
        }
        // Last coefficient is always non-zero
        final int v = Math.abs(coeffs[coeffsIndex + n]);
        assert v != 0;
        cost += Costs.levelCost(levelCost, t, v);
        if (n < 15) {
            final int b = Costs.encBand(n + 1);
            final int ctx = (v == 1) ? 1 : 2;
            final int lastP0 = prob[prob(b, ctx)];
            cost += Costs.bitCost(0, lastP0);
        }
        return cost;
    }

    /**
     * Simulate block coding, but only record statistics. Note: no need to record the fixed probas.
     *
     * @return 0 if the block has no non-zero coefficient, 1 otherwise
     * @libwebp src/enc/cost_enc.c VP8RecordCoeffs
     */
    int recordCoeffs(int ctx) {
        int n = first;
        // should be stats[VP8EncBands[n]], but it's equivalent for n=0 or 1
        int s = stats(n, ctx);
        if (last < 0) {
            Costs.recordStats(0, stats, s);
            return 0;
        }
        while (n <= last) {
            int v;
            Costs.recordStats(1, stats, s);  // order of record doesn't matter
            while ((v = coeffs[coeffsIndex + n++]) == 0) {
                Costs.recordStats(0, stats, s + 1);
                s = stats(Costs.encBand(n), 0);
            }
            Costs.recordStats(1, stats, s + 1);
            if (Costs.recordStats(Integer.compareUnsigned(2, v + 1) < 0 ? 1 : 0, stats, s + 2) == 0) {  // v = -1 or 1
                s = stats(Costs.encBand(n), 1);
            } else {
                v = Math.abs(v);
                if (v > MAX_VARIABLE_LEVEL) {
                    v = MAX_VARIABLE_LEVEL;
                }
                final int bits = Costs.levelCode(v, 1);
                int pattern = Costs.levelCode(v, 0);
                for (int i = 0; (pattern >>= 1) != 0; ++i) {
                    final int mask = 2 << i;
                    if ((pattern & 1) != 0) {
                        Costs.recordStats((bits & mask) != 0 ? 1 : 0, stats, s + 3 + i);
                    }
                }
                s = stats(Costs.encBand(n), 2);
            }
        }
        if (n < 16) {
            Costs.recordStats(0, stats, s);
        }
        return 1;
    }

    int first() {
        return first;
    }

    int last() {
        return last;
    }

    short[] coeffs() {
        return coeffs;
    }

    int coeffsIndex() {
        return coeffsIndex;
    }

    int coeffType() {
        return coeffType;
    }

    /**
     * @return the coefficient probabilities of the encoder, see {@link #probIndex}
     */
    int[] prob() {
        return prob;
    }

    /**
     * @return the index of {@code prob[band][ctx][0]} in {@link #prob()}
     */
    int probIndex(int band, int ctx) {
        assert band < NUM_BANDS;
        return prob(band, ctx);
    }

    /**
     * @return the token statistics of the encoder, see {@link #statsIndex}
     */
    int[] stats() {
        return stats;
    }

    /**
     * @return the index of {@code stats[band][ctx][0]} in {@link #stats()}
     */
    int statsIndex(int band, int ctx) {
        assert band < NUM_BANDS;
        return stats(band, ctx);
    }
}
