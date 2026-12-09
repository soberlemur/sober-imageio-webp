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
 * Ported from libwebp src/enc/quant_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy;

import java.util.Arrays;

import com.soberlemur.webp.internal.lossy.dsp.Vp8Matrix;

import static com.soberlemur.webp.internal.lossy.Costs.bitCost;
import static com.soberlemur.webp.internal.lossy.Costs.encBand;
import static com.soberlemur.webp.internal.lossy.Costs.levelCost;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.MAX_COST;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.bias;
import static com.soberlemur.webp.internal.lossy.Vp8ModeScore.RD_DISTO_MULT;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.MAX_LEVEL;
import static com.soberlemur.webp.internal.lossy.dsp.QuantizeDsp.quantDiv;

/**
 * Trellis-optimized quantization. C's {@code Node nodes[16][NUM_NODES]} is three parallel arrays indexed by
 * {@code NUM_NODES * n + (l + MIN_DELTA)}; {@code ScoreState score_states[2][NUM_NODES]} is two parallel arrays, the
 * {@code costs} pointer being the index of a level-cost row ({@code -1} for {@code NULL}), and {@code ss_cur} /
 * {@code ss_prev} are the indices of their rows. These arrays, on C's stack, are fields here, reused by every block of
 * an encode: each call writes the entries it reads, as C must with its uninitialized arrays.
 */
final class Trellis {

    // Coefficient type.
    static final int TYPE_I16_AC = 0;
    static final int TYPE_I16_DC = 1;
    static final int TYPE_CHROMA_A = 2;
    static final int TYPE_I4_AC = 3;

    // If a coefficient was quantized to a value Q (using a neutral bias), we test all alternate possibilities between
    // [Q-MIN_DELTA, Q+MAX_DELTA]. We don't test negative values though.
    private static final int MIN_DELTA = 0;  // how much lower level to try
    private static final int MAX_DELTA = 1;  // how much higher
    private static final int NUM_NODES = MIN_DELTA + 1 + MAX_DELTA;

    /**
     * @libwebp src/enc/quant_enc.c kZigzag
     */
    private static final int[] K_ZIGZAG = { 0, 1, 4, 8, 5, 2, 3, 6, 9, 12, 13, 10, 7, 11, 14, 15 };

    private static final int[] K_WEIGHT_TRELLIS = { 30, 27, 19, 11, 27, 24, 17, 10, 19, 17, 12, 8, 11, 10, 8, 6 };  // USE_TDISTO

    private final int[] nodePrev = new int[16 * NUM_NODES];  // best previous node
    private final int[] nodeSign = new int[16 * NUM_NODES];  // sign of coeff_i
    private final int[] nodeLevel = new int[16 * NUM_NODES];  // level
    private final long[][] stateScore = new long[2][NUM_NODES];  // partial RD score
    private final int[][] stateCosts = new int[2][NUM_NODES];  // shortcut to cost tables

    /**
     * @libwebp src/enc/quant_enc.c RDScoreTrellis
     */
    private static long rdScoreTrellis(int lambda, long rate, long distortion) {
        return rate * lambda + RD_DISTO_MULT * distortion;
    }

    /**
     * @libwebp src/enc/quant_enc.c NODE
     */
    private static int node(int n, int l) {
        return NUM_NODES * n + l + MIN_DELTA;
    }

    /**
     * Quantizes the 16 coefficients of {@code in} into {@code out}, both rewritten (the first coefficient of a
     * {@link #TYPE_I16_AC} block is kept).
     *
     * @return true if a level is non-zero
     * @libwebp src/enc/quant_enc.c TrellisQuantizeBlock
     */
    boolean trellisQuantizeBlock(Vp8Encoder enc, short[] in, int inOffset, short[] out, int outOffset, int ctx0, int coeffType,
            Vp8Matrix mtx, int lambda) {
        final Vp8EncProba proba = enc.proba();
        final int[] probas = proba.coeffs();
        final int[] levelCosts = proba.levelCost();
        final int first = (coeffType == TYPE_I16_AC) ? 1 : 0;
        int ssCur = 0;
        int ssPrev = 1;
        final int[] bestPath = { -1, -1, -1 };  // store best-last/best-level/best-previous
        long bestScore;
        int last;
        {
            final int thresh = mtx.q()[1] * mtx.q()[1] / 4;
            final int lastProba = probas[Vp8EncProba.probaIndex(coeffType, encBand(first), ctx0)];
            // compute the position of the last interesting coefficient
            last = first - 1;
            for (int n = 15; n >= first && last < first; --n) {
                final int j = K_ZIGZAG[n];
                final int err = in[inOffset + j] * in[inOffset + j];
                if (err > thresh) {
                    last = n;
                }
            }
            // we don't need to go inspect up to n = 16 coeffs. We can just go up to last + 1 (inclusive) without losing
            // much.
            if (last < 15) {
                ++last;
            }
            // compute 'skip' score. This is the max score one can do.
            final long cost = bitCost(0, lastProba);
            bestScore = rdScoreTrellis(lambda, cost, 0);
            // initialize source node.
            for (int m = -MIN_DELTA; m <= MAX_DELTA; ++m) {
                final long rate = (ctx0 == 0) ? bitCost(1, lastProba) : 0;
                stateScore[ssCur][m + MIN_DELTA] = rdScoreTrellis(lambda, rate, 0);
                stateCosts[ssCur][m + MIN_DELTA] = costsRow(proba, coeffType, first, ctx0);
            }
        }
        // traverse trellis.
        for (int n = first; n <= last; ++n) {
            final int j = K_ZIGZAG[n];
            final int q = mtx.q()[j];
            final int iQ = mtx.iq()[j];
            final int b = bias(0x00);  // neutral bias
            // note: it's important to take sign of the _original_ coeff, so we don't have to consider level < 0
            // afterward.
            final int sign = (in[inOffset + j] < 0) ? 1 : 0;
            // Math.abs for C's (sign ? -in[j] : in[j]), see QuantizeDsp.quantizeBlock
            final int coeff0 = Math.abs(in[inOffset + j]) + mtx.sharpen()[j];
            int level0 = quantDiv(coeff0, iQ, b);
            int threshLevel = quantDiv(coeff0, iQ, bias(0x80));
            // the MAX_LEVEL clamps never apply: coeff0 is at most about 2100 and the step at least 4
            if (threshLevel > MAX_LEVEL) {
                threshLevel = MAX_LEVEL;
            }
            if (level0 > MAX_LEVEL) {
                level0 = MAX_LEVEL;
            }
            {  // Swap current and previous score states
                final int tmp = ssCur;
                ssCur = ssPrev;
                ssPrev = tmp;
            }
            // test all alternate level values around level0.
            for (int m = -MIN_DELTA; m <= MAX_DELTA; ++m) {
                final int cur = node(n, m);
                final int level = level0 + m;
                final int ctx = (level > 2) ? 2 : level;
                final int band = encBand(n + 1);
                // costs is [16][NUM_CTX == 3] but ss_cur[m].costs is only read after being swapped with ss_prev: the
                // last value can be NULL.
                stateCosts[ssCur][m + MIN_DELTA] = (n + 1 < 16) ? costsRow(proba, coeffType, n + 1, ctx) : -1;
                if (level < 0 || level > threshLevel) {  // level is never negative: MIN_DELTA is 0
                    stateScore[ssCur][m + MIN_DELTA] = MAX_COST;
                    // Node is dead.
                } else {
                    final long baseScore;
                    {
                        // Compute delta_error = how much coding this level will subtract to max_error as distortion.
                        // Here, distortion = sum of (|coeff_i| - level_i * Q_i)^2
                        final int newError = coeff0 - level * q;
                        final int deltaError = K_WEIGHT_TRELLIS[j] * (newError * newError - coeff0 * coeff0);
                        baseScore = rdScoreTrellis(lambda, 0, deltaError);
                    }
                    // Inspect all possible non-dead predecessors. Retain only the best one. The base_score is added to
                    // all scores so it is only added for the final value after the loop.
                    long cost = levelCost(levelCosts, stateCosts[ssPrev][0], level);
                    long bestCurScore = stateScore[ssPrev][0] + rdScoreTrellis(lambda, cost, 0);
                    int bestPrev = -MIN_DELTA;
                    for (int p = -MIN_DELTA + 1; p <= MAX_DELTA; ++p) {
                        // Dead nodes (with ss_prev[p].score >= MAX_COST) are automatically eliminated since their score
                        // can't be better than the current best.
                        cost = levelCost(levelCosts, stateCosts[ssPrev][p + MIN_DELTA], level);
                        // Examine node assuming it's a non-terminal one.
                        final long score = stateScore[ssPrev][p + MIN_DELTA] + rdScoreTrellis(lambda, cost, 0);
                        if (score < bestCurScore) {
                            bestCurScore = score;
                            bestPrev = p;
                        }
                    }
                    bestCurScore += baseScore;
                    // Store best finding in current node.
                    nodeSign[cur] = sign;
                    nodeLevel[cur] = level;
                    nodePrev[cur] = bestPrev;
                    stateScore[ssCur][m + MIN_DELTA] = bestCurScore;
                    // Now, record best terminal node (and thus best entry in the graph).
                    if (level != 0 && bestCurScore < bestScore) {
                        final long lastPosCost = (n < 15) ? bitCost(0, probas[Vp8EncProba.probaIndex(coeffType, band, ctx)]) : 0;
                        final long lastPosScore = rdScoreTrellis(lambda, lastPosCost, 0);
                        final long score = bestCurScore + lastPosScore;
                        if (score < bestScore) {
                            bestScore = score;
                            bestPath[0] = n;  // best eob position
                            bestPath[1] = m;  // best node index
                            bestPath[2] = bestPrev;  // best predecessor
                        }
                    }
                }
            }
        }
        // Fresh start
        // Beware! We must preserve in[0]/out[0] value for TYPE_I16_AC case.
        if (coeffType == TYPE_I16_AC) {
            Arrays.fill(in, inOffset + 1, inOffset + 16, (short) 0);
            Arrays.fill(out, outOffset + 1, outOffset + 16, (short) 0);
        } else {
            Arrays.fill(in, inOffset, inOffset + 16, (short) 0);
            Arrays.fill(out, outOffset, outOffset + 16, (short) 0);
        }
        return bestPath[0] != -1 && unwind(bestPath, nodePrev, nodeSign, nodeLevel, first, in, inOffset, out, outOffset, mtx);
    }

    /**
     * Unwind the best path. Note: best-prev on terminal node is not necessarily equal to the best_prev for
     * non-terminal. So we patch best_path[2] in.
     *
     * @return true if a level is non-zero
     * @libwebp src/enc/quant_enc.c part of TrellisQuantizeBlock
     */
    private static boolean unwind(int[] bestPath, int[] nodePrev, int[] nodeSign, int[] nodeLevel, int first, short[] in, int inOffset,
            short[] out, int outOffset, Vp8Matrix mtx) {
        int nz = 0;
        int bestNode = bestPath[1];
        int n = bestPath[0];
        nodePrev[node(n, bestNode)] = bestPath[2];  // force best-prev for terminal
        for (; n >= first; --n) {
            final int node = node(n, bestNode);
            final int j = K_ZIGZAG[n];
            out[outOffset + n] = (short) ((nodeSign[node] != 0) ? -nodeLevel[node] : nodeLevel[node]);
            nz |= nodeLevel[node];
            in[inOffset + j] = (short) (out[outOffset + n] * mtx.q()[j]);
            bestNode = nodePrev[node];
        }
        return nz != 0;  // always true: the best path ends on a non-zero level
    }

    /**
     * @return the index of the level-cost row {@code remapped_costs[coeff_type][n][ctx]}
     */
    private static int costsRow(Vp8EncProba proba, int coeffType, int n, int ctx) {
        return proba.remappedCosts()[Vp8EncProba.remappedIndex(coeffType, n, ctx)];
    }
}
