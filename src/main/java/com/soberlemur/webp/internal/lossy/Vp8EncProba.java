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
 * Ported from libwebp src/enc/vp8i_enc.h, src/enc/cost_enc.c. In this repository libwebp's COPYING, PATENTS and
 * AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.lossy;

import static com.soberlemur.webp.internal.lossy.Vp8Constants.MAX_VARIABLE_LEVEL;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_BANDS;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_CTX;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_PROBAS;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_TYPES;

/**
 * Struct collecting all frame-persistent probabilities. The C multi-dimensional arrays are flattened in row-major
 * order: see {@link #probaIndex}, {@link #levelCostIndex} and {@link #remappedIndex}. {@code remapped_costs} holds
 * pointers into {@code level_cost}; here it holds the indices of the rows.
 *
 * @libwebp src/enc/vp8i_enc.h VP8EncProba
 */
public final class Vp8EncProba {

    /** Length of one level-cost row ({@code CostArray}). */
    static final int LEVEL_COST_ROW = MAX_VARIABLE_LEVEL + 1;
    private static final int NUM_PROBA_ENTRIES = NUM_TYPES * NUM_BANDS * NUM_CTX * NUM_PROBAS;

    private final int[] segments = new int[3];  // probabilities for segment tree
    private int skipProba;  // final probability of being skipped.
    private final int[] coeffs = new int[NUM_PROBA_ENTRIES];  // 1056 bytes
    private final int[] stats = new int[NUM_PROBA_ENTRIES];  // 4224 bytes
    private final int[] levelCost = new int[NUM_TYPES * NUM_BANDS * NUM_CTX * LEVEL_COST_ROW];  // 13056 bytes
    private final int[] remappedCosts = new int[NUM_TYPES * 16 * NUM_CTX];  // 1536 bytes
    private boolean dirty;  // if true, need to call VP8CalculateLevelCosts()
    private boolean useSkipProba;  // Note: we always use skip_proba for now.
    private int nbSkip;  // number of skipped blocks

    /**
     * @return the index of {@code coeffs[type][band][ctx][0]} and {@code stats[type][band][ctx][0]}
     */
    static int probaIndex(int type, int band, int ctx) {
        return ((type * NUM_BANDS + band) * NUM_CTX + ctx) * NUM_PROBAS;
    }

    /**
     * @return the index of {@code level_cost[type][band][ctx][0]}
     */
    static int levelCostIndex(int type, int band, int ctx) {
        return ((type * NUM_BANDS + band) * NUM_CTX + ctx) * LEVEL_COST_ROW;
    }

    /**
     * @return the index of {@code remapped_costs[type][n][ctx]}
     */
    static int remappedIndex(int type, int n, int ctx) {
        return (type * 16 + n) * NUM_CTX + ctx;
    }

    /**
     * Pre-calc level costs once for all.
     *
     * @libwebp src/enc/cost_enc.c VP8CalculateLevelCosts
     */
    void calculateLevelCosts() {
        if (!dirty) {
            return;  // nothing to do.
        }
        for (int ctype = 0; ctype < NUM_TYPES; ++ctype) {
            for (int band = 0; band < NUM_BANDS; ++band) {
                for (int ctx = 0; ctx < NUM_CTX; ++ctx) {
                    final int p = probaIndex(ctype, band, ctx);
                    final int table = levelCostIndex(ctype, band, ctx);
                    final int cost0 = (ctx > 0) ? Costs.bitCost(1, coeffs[p]) : 0;
                    final int costBase = Costs.bitCost(1, coeffs[p + 1]) + cost0;
                    levelCost[table] = Costs.bitCost(0, coeffs[p + 1]) + cost0;
                    for (int v = 1; v <= MAX_VARIABLE_LEVEL; ++v) {
                        levelCost[table + v] = costBase + Costs.variableLevelCost(v, coeffs, p);
                    }
                    // Starting at level 67 and up, the variable part of the cost is
                    // actually constant.
                }
            }
            for (int n = 0; n < 16; ++n) {  // replicate bands. We don't need to sentinel.
                for (int ctx = 0; ctx < NUM_CTX; ++ctx) {
                    remappedCosts[remappedIndex(ctype, n, ctx)] = levelCostIndex(ctype, Costs.encBand(n), ctx);
                }
            }
        }
        dirty = false;
    }

    int[] segments() {
        return segments;
    }

    int skipProba() {
        return skipProba;
    }

    void skipProba(int skipProba) {
        this.skipProba = skipProba;
    }

    /**
     * @return the coefficient probabilities, uint8_t values, see {@link #probaIndex}
     */
    int[] coeffs() {
        return coeffs;
    }

    /**
     * @return the {@code proba_t} statistics, see {@link #probaIndex}
     */
    int[] stats() {
        return stats;
    }

    int[] levelCost() {
        return levelCost;
    }

    int[] remappedCosts() {
        return remappedCosts;
    }

    boolean dirty() {
        return dirty;
    }

    void dirty(boolean dirty) {
        this.dirty = dirty;
    }

    boolean useSkipProba() {
        return useSkipProba;
    }

    void useSkipProba(boolean useSkipProba) {
        this.useSkipProba = useSkipProba;
    }

    int nbSkip() {
        return nbSkip;
    }

    void nbSkip(int nbSkip) {
        this.nbSkip = nbSkip;
    }
}
