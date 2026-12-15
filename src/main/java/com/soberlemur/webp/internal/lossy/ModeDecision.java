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

import com.soberlemur.webp.internal.lossy.dsp.BlockCopy;
import com.soberlemur.webp.internal.lossy.dsp.Distortion;
import com.soberlemur.webp.internal.lossy.dsp.QuantizeDsp;

import static com.soberlemur.webp.internal.lossy.Reconstruction.i16ModeOffset;
import static com.soberlemur.webp.internal.lossy.Reconstruction.i4ModeOffset;
import static com.soberlemur.webp.internal.lossy.Reconstruction.makeChroma8Preds;
import static com.soberlemur.webp.internal.lossy.Reconstruction.makeIntra4Preds;
import static com.soberlemur.webp.internal.lossy.Reconstruction.makeLuma16Preds;
import static com.soberlemur.webp.internal.lossy.Reconstruction.reconstructIntra16;
import static com.soberlemur.webp.internal.lossy.Reconstruction.reconstructIntra4;
import static com.soberlemur.webp.internal.lossy.Reconstruction.reconstructUv;
import static com.soberlemur.webp.internal.lossy.Reconstruction.scan;
import static com.soberlemur.webp.internal.lossy.Reconstruction.uvModeOffset;
import static com.soberlemur.webp.internal.lossy.Trellis.TYPE_I4_AC;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.MAX_COST;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_BMODES;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_PRED_MODES;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.RD_OPT_NONE;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.RD_OPT_TRELLIS;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.RD_OPT_TRELLIS_ALL;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.U_OFF_ENC;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.Y_OFF_ENC;
import static com.soberlemur.webp.internal.lossy.Vp8ModeScore.RD_DISTO_MULT;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4TMP;

/**
 * RD-opt decision. Reconstruct each modes, evaluate distortion and bit-cost. Pick the mode with lower RD-cost = Rate +
 * lambda * Distortion.
 */
final class ModeDecision {

    // number of non-zero coeffs below which we consider the block very flat (and apply a penalty to complex
    // predictions)
    private static final int FLATNESS_LIMIT_I16 = 0;  // I16 mode (special case)
    private static final int FLATNESS_LIMIT_I4 = 3;  // I4 mode
    private static final int FLATNESS_LIMIT_UV = 2;  // UV mode
    private static final int FLATNESS_PENALTY = 140;  // roughly ~1bit per block

    private static final int[] K_WEIGHT_Y = { 38, 32, 20, 9, 32, 28, 17, 7, 20, 17, 10, 4, 9, 7, 4, 2 };

    private ModeDecision() {
        // static functions only
    }

    /**
     * @libwebp src/enc/quant_enc.c MULT_8B
     */
    private static int mult8b(int a, int b) {
        return (a * b + 128) >> 8;
    }

    /**
     * We look at the first three AC coefficients to determine what is the average delta between each sub-4x4 block.
     *
     * @libwebp src/enc/quant_enc.c StoreMaxDelta
     */
    private static void storeMaxDelta(Vp8SegmentInfo dqm, short[] dcs) {
        final int v0 = Math.abs(dcs[1]);
        final int v1 = Math.abs(dcs[2]);
        final int v2 = Math.abs(dcs[4]);
        int maxV = Math.max(v1, v0);
        maxV = Math.max(v2, maxV);
        if (maxV > dqm.maxEdge()) {
            dqm.maxEdge(maxV);
        }
    }

    /**
     * @libwebp src/enc/quant_enc.c PickBestIntra16
     */
    private static void pickBestIntra16(Vp8EncIterator it, Vp8ModeScore rd) {
        final int kNumBlocks = 16;
        final Vp8SegmentInfo dqm = it.enc().dqm(it.mbSegment());
        final int lambda = dqm.lambdaI16();
        final int tlambda = dqm.tlambda();
        final byte[] mem = it.yuvMem();
        final int src = it.yuvIn() + Y_OFF_ENC;
        Vp8ModeScore rdCur = new Vp8ModeScore();
        Vp8ModeScore rdBest = rd;
        boolean isFlat = QuantizeDsp.isFlatSource16(mem, it.yuvIn() + Y_OFF_ENC);
        rd.modeI16(-1);
        for (int mode = 0; mode < NUM_PRED_MODES; ++mode) {
            final int tmpDst = it.yuvOut2() + Y_OFF_ENC;  // scratch buffer
            rdCur.modeI16(mode);
            // Reconstruct
            rdCur.nz(reconstructIntra16(it, rdCur, tmpDst, mode));
            // Measure RD-score
            rdCur.d(Distortion.sse16x16(mem, src, mem, tmpDst));
            // tlambda is at least 1 (CheckLambdaValue), here and in PickBestIntra4
            rdCur.sd((tlambda != 0) ? mult8b(tlambda, Distortion.tDisto16x16(mem, src, mem, tmpDst, K_WEIGHT_Y)) : 0);
            rdCur.h(Costs.fixedCostI16(mode));
            rdCur.r(ModeCosts.costLuma16(it, rdCur));
            if (isFlat) {
                // refine the first impression (which was in pixel space)
                isFlat = QuantizeDsp.isFlat(rdCur.yAcLevels(), 0, kNumBlocks, FLATNESS_LIMIT_I16);
                if (isFlat) {
                    // Block is very flat. We put emphasis on the distortion being very low!
                    rdCur.d(rdCur.d() * 2);
                    rdCur.sd(rdCur.sd() * 2);
                }
            }
            // Since we always examine Intra16 first, we can overwrite *rd directly.
            rdCur.setRdScore(lambda);
            if (mode == 0 || rdCur.score() < rdBest.score()) {
                final Vp8ModeScore tmp = rdCur;
                rdCur = rdBest;
                rdBest = tmp;
                it.swapOut();
            }
        }
        if (rdBest != rd) {
            rd.copyFrom(rdBest);
        }
        rd.setRdScore(dqm.lambdaMode());  // finalize score for mode decision.
        it.setIntra16Mode(rd.modeI16());
        // we have a blocky macroblock (only DCs are non-zero) with fairly high distortion, record max delta so we can
        // later adjust the minimal filtering strength needed to smooth these blocks out.
        if ((rd.nz() & 0x100ffff) == 0x1000000 && rd.d() > dqm.minDisto()) {
            storeMaxDelta(dqm, rd.yDcLevels());
        }
    }

    /**
     * Return the cost array corresponding to the surrounding prediction modes.
     *
     * @return the [top][left] row of the fixed I4 costs, as {@code top * NUM_BMODES + left}
     * @libwebp src/enc/quant_enc.c GetCostModeI4
     */
    private static int getCostModeI4(Vp8EncIterator it, int[] modes) {
        final int predsW = it.enc().predsW();
        final int x = (it.i4() & 3);
        final int y = it.i4() >> 2;
        final int left = (x == 0) ? it.pred(y * predsW - 1) : modes[it.i4() - 1];
        final int top = (y == 0) ? it.pred(-predsW + x) : modes[it.i4() - 4];
        return top * NUM_BMODES + left;
    }

    private static int modeCost(int modeCosts, int mode) {
        return Costs.fixedCostI4(modeCosts / NUM_BMODES, modeCosts % NUM_BMODES, mode);
    }

    /**
     * @return the cheapest possible residual rate of the sub-block {@code it.i4()}
     * @libwebp src/enc/quant_enc.c part of PickBestIntra4
     */
    private static long minIntra4Rate(Vp8EncIterator it) {
        final int ctx = it.topNz()[it.i4() & 3] + it.leftNz()[it.i4() >> 2];
        final int p0 = it.enc().proba().coeffs()[Vp8EncProba.probaIndex(TYPE_I4_AC, 0, ctx)];
        final int rZero = Costs.bitCost(0, p0);
        // Non-zero blocks always pay VP8BitCost(1, p0) plus >= 256 fixed sign cost.
        final int rNz = Costs.bitCost(1, p0) + 256;
        return Math.min(rZero, rNz);
    }

    /**
     * Kept whole to mirror PickBestIntra4(): its steps share most of its locals.
     *
     * @return true to select intra4x4 over intra16x16
     *
     * @libwebp src/enc/quant_enc.c PickBestIntra4
     */
    private static boolean pickBestIntra4(Vp8EncIterator it, Vp8ModeScore rd) {
        final Vp8Encoder enc = it.enc();
        final Vp8SegmentInfo dqm = enc.dqm(it.mbSegment());
        final int lambda = dqm.lambdaI4();
        final int tlambda = dqm.tlambda();
        final byte[] mem = it.yuvMem();
        final int src0 = it.yuvIn() + Y_OFF_ENC;
        final int bestBlocks = it.yuvOut2() + Y_OFF_ENC;
        int totalHeaderBits = 0;
        final Vp8ModeScore rdBest = new Vp8ModeScore();
        boolean selected = enc.maxI4HeaderBits() != 0;
        if (selected) {
            rdBest.initScore();
            rdBest.h(211);  // '211' is the value of VP8BitCost(0, 145)
            rdBest.setRdScore(dqm.lambdaMode());
            it.startI4();
            final Vp8ModeScore rdI4 = new Vp8ModeScore();
            final Vp8ModeScore rdTmp = new Vp8ModeScore();
            final short[] tmpLevels = new short[16];
            do {
                final int kNumBlocks = 1;
                int bestMode = -1;
                final int src = src0 + scan(it.i4());
                final int modeCosts = getCostModeI4(it, rd.modesI4());
                int bestBlock = bestBlocks + scan(it.i4());
                int tmpDst = it.yuvP() + I4TMP;  // scratch buffer.
                final long minR = minIntra4Rate(it);
                rdI4.initScore();
                makeIntra4Preds(it);
                for (int mode = 0; mode < NUM_BMODES; ++mode) {
                    rdTmp.h(modeCost(modeCosts, mode));
                    if ((rdTmp.h() + minR) * lambda < rdI4.score()) {
                        // Reconstruct
                        rdTmp.nz(reconstructIntra4(it, tmpLevels, 0, src, tmpDst, mode) << it.i4());
                        // Compute RD-score
                        rdTmp.d(Distortion.sse4x4(mem, src, mem, tmpDst));
                        rdTmp.sd((tlambda != 0) ? mult8b(tlambda, Distortion.tDisto4x4(mem, src, mem, tmpDst, K_WEIGHT_Y)) : 0);
                        // Add flatness penalty, to avoid flat area to be mispredicted by a complex mode.
                        if (mode > 0 && QuantizeDsp.isFlat(tmpLevels, 0, kNumBlocks, FLATNESS_LIMIT_I4)) {
                            rdTmp.r(FLATNESS_PENALTY * kNumBlocks);
                        } else {
                            rdTmp.r(0);
                        }
                        // early-out check
                        rdTmp.setRdScore(lambda);
                        if (bestMode < 0 || rdTmp.score() < rdI4.score()) {
                            // finish computing score
                            rdTmp.r(rdTmp.r() + ModeCosts.costLuma4(it, tmpLevels, 0));
                            rdTmp.setRdScore(lambda);
                            if (bestMode < 0 || rdTmp.score() < rdI4.score()) {
                                rdI4.copyScore(rdTmp);
                                bestMode = mode;
                                final int swap = tmpDst;
                                tmpDst = bestBlock;
                                bestBlock = swap;
                                System.arraycopy(tmpLevels, 0, rdBest.yAcLevels(), 16 * it.i4(), 16);
                            }
                        }
                    }
                }
                rdI4.setRdScore(dqm.lambdaMode());
                rdBest.addScore(rdI4);
                if (rdBest.score() >= rd.score()) {
                    selected = false;
                } else {
                    totalHeaderBits += (int) rdI4.h();  // <- equal to mode_costs[best_mode];
                    selected = totalHeaderBits <= enc.maxI4HeaderBits();
                }
                if (selected) {
                    // Copy selected samples if not in the right place already.
                    if (bestBlock != bestBlocks + scan(it.i4())) {
                        BlockCopy.copy4x4(mem, bestBlock, mem, bestBlocks + scan(it.i4()));
                    }
                    rd.modesI4()[it.i4()] = bestMode;
                    final int nonZero = (rdI4.nz() != 0) ? 1 : 0;
                    it.topNz()[it.i4() & 3] = nonZero;
                    it.leftNz()[it.i4() >> 2] = nonZero;
                }
            } while (selected && it.rotateI4(bestBlocks));
        }
        if (selected) {
            // finalize state
            rd.copyScore(rdBest);
            it.setIntra4Mode(rd.modesI4());
            it.swapOut();
            System.arraycopy(rdBest.yAcLevels(), 0, rd.yAcLevels(), 0, rd.yAcLevels().length);
        }
        return selected;
    }

    /**
     * @libwebp src/enc/quant_enc.c PickBestUV
     */
    private static void pickBestUv(Vp8EncIterator it, Vp8ModeScore rd) {
        final int kNumBlocks = 8;
        final Vp8SegmentInfo dqm = it.enc().dqm(it.mbSegment());
        final int lambda = dqm.lambdaUv();
        final byte[] mem = it.yuvMem();
        final int src = it.yuvIn() + U_OFF_ENC;
        int tmpDst = it.yuvOut2() + U_OFF_ENC;  // scratch buffer
        final int dst0 = it.yuvOut() + U_OFF_ENC;
        int dst = dst0;
        final Vp8ModeScore rdBest = new Vp8ModeScore();
        final Vp8ModeScore rdUv = new Vp8ModeScore();
        rd.modeUv(-1);
        rdBest.initScore();
        for (int mode = 0; mode < NUM_PRED_MODES; ++mode) {
            // Reconstruct
            rdUv.nz(reconstructUv(it, rdUv, tmpDst, mode));
            // Compute RD-score
            rdUv.d(Distortion.sse16x8(mem, src, mem, tmpDst));
            rdUv.sd(0);  // not calling TDisto here: it tends to flatten areas.
            rdUv.h(Costs.fixedCostUv(mode));
            rdUv.r(ModeCosts.costUv(it, rdUv));
            if (mode > 0 && QuantizeDsp.isFlat(rdUv.uvLevels(), 0, kNumBlocks, FLATNESS_LIMIT_UV)) {
                rdUv.r(rdUv.r() + FLATNESS_PENALTY * kNumBlocks);
            }
            rdUv.setRdScore(lambda);
            if (mode == 0 || rdUv.score() < rdBest.score()) {
                rdBest.copyScore(rdUv);
                rd.modeUv(mode);
                System.arraycopy(rdUv.uvLevels(), 0, rd.uvLevels(), 0, rd.uvLevels().length);
                if (it.topDerr() != null) {
                    System.arraycopy(rdUv.derr(), 0, rd.derr(), 0, rd.derr().length);
                }
                final int swap = dst;
                dst = tmpDst;
                tmpDst = swap;
            }
        }
        it.setIntraUvMode(rd.modeUv());
        rd.addScore(rdBest);
        if (dst != dst0) {  // copy 16x8 block if needed
            BlockCopy.copy16x8(mem, dst, mem, dst0);
        }
        if (it.topDerr() != null) {  // store diffusion errors for next block
            Reconstruction.storeDiffusionErrors(it, rd);
        }
    }

    /**
     * Final reconstruction and quantization.
     *
     * @libwebp src/enc/quant_enc.c SimpleQuantize
     */
    private static void simpleQuantize(Vp8EncIterator it, Vp8ModeScore rd) {
        final Vp8Encoder enc = it.enc();
        final boolean isI16 = (it.mbType() == 1);
        int nz = 0;
        if (isI16) {
            nz = reconstructIntra16(it, rd, it.yuvOut() + Y_OFF_ENC, it.pred(0));
        } else {
            it.startI4();
            do {
                final int mode = it.pred((it.i4() & 3) + (it.i4() >> 2) * enc.predsW());
                final int src = it.yuvIn() + Y_OFF_ENC + scan(it.i4());
                final int dst = it.yuvOut() + Y_OFF_ENC + scan(it.i4());
                makeIntra4Preds(it);
                nz |= reconstructIntra4(it, rd.yAcLevels(), 16 * it.i4(), src, dst, mode) << it.i4();
            } while (it.rotateI4(it.yuvOut() + Y_OFF_ENC));
        }
        nz |= reconstructUv(it, rd, it.yuvOut() + U_OFF_ENC, it.mbUvMode());
        rd.nz(nz);
    }

    /**
     * Refine intra16/intra4 sub-modes based on distortion only (not rate).
     * <p>
     * Kept whole to mirror RefineUsingDistortion(): its steps share most of its locals.
     *
     * @libwebp src/enc/quant_enc.c RefineUsingDistortion
     */
    private static void refineUsingDistortion(Vp8EncIterator it, boolean tryBothModes, boolean refineUvMode, Vp8ModeScore rd) {
        boolean tryBoth = tryBothModes;
        long bestScore = MAX_COST;
        int nz = 0;
        boolean isI16 = tryBoth || (it.mbType() == 1);
        final Vp8SegmentInfo dqm = it.enc().dqm(it.mbSegment());
        final byte[] mem = it.yuvMem();
        // Some empiric constants, of approximate order of magnitude.
        final int lambdaDI16 = 106;
        final int lambdaDI4 = 11;
        final int lambdaDUv = 120;
        long scoreI4 = dqm.i4Penalty();
        long i4BitSum = 0;
        final long bitLimit = tryBoth ? it.enc().mbHeaderLimit() : MAX_COST;  // no early-out allowed

        if (isI16) {  // First, evaluate Intra16 distortion
            int bestMode = -1;
            final int src = it.yuvIn() + Y_OFF_ENC;
            for (int mode = 0; mode < NUM_PRED_MODES; ++mode) {
                final int ref = it.yuvP() + i16ModeOffset(mode);
                final long score = (long) Distortion.sse16x16(mem, src, mem, ref) * RD_DISTO_MULT + Costs.fixedCostI16(mode) * lambdaDI16;
                // always within bitLimit: the mode costs are at most 919, mb_header_limit at least 1020 (16383x16383)
                if ((mode == 0 || Costs.fixedCostI16(mode) <= bitLimit) && score < bestScore) {
                    bestMode = mode;
                    bestScore = score;
                }
            }
            if ((it.x() == 0 || it.y() == 0) && QuantizeDsp.isFlatSource16(mem, src)) {
                // avoid starting a checkerboard resonance from the border. See bug #432.
                bestMode = (it.x() == 0) ? 0 : 2;
                tryBoth = false;  // stick to i16
            }
            it.setIntra16Mode(bestMode);
            // we'll reconstruct later, if i16 mode actually gets selected
        }

        // Next, evaluate Intra4
        if (tryBoth || !isI16) {
            // We don't evaluate the rate here, but just account for it through a constant penalty (i4 mode usually
            // needs more bits compared to i16).
            isI16 = false;
            it.startI4();
            do {
                int bestI4Mode = -1;
                long bestI4Score = MAX_COST;
                final int src = it.yuvIn() + Y_OFF_ENC + scan(it.i4());
                final int modeCosts = getCostModeI4(it, rd.modesI4());
                makeIntra4Preds(it);
                for (int mode = 0; mode < NUM_BMODES; ++mode) {
                    final int ref = it.yuvP() + i4ModeOffset(mode);
                    final long score = Distortion.sse4x4(mem, src, mem, ref) * RD_DISTO_MULT + modeCost(modeCosts, mode) * lambdaDI4;
                    if (score < bestI4Score) {
                        bestI4Mode = mode;
                        bestI4Score = score;
                    }
                }
                i4BitSum += modeCost(modeCosts, bestI4Mode);
                rd.modesI4()[it.i4()] = bestI4Mode;
                scoreI4 += bestI4Score;
                // i4BitSum passes bitLimit only on pictures of hundreds of thousands of macroblocks
                if (scoreI4 >= bestScore || i4BitSum > bitLimit) {
                    // Intra4 won't be better than Intra16. Bail out and pick Intra16.
                    isI16 = true;
                } else {  // reconstruct partial block inside yuv_out2 buffer
                    final int tmpDst = it.yuvOut2() + Y_OFF_ENC + scan(it.i4());
                    nz |= reconstructIntra4(it, rd.yAcLevels(), 16 * it.i4(), src, tmpDst, bestI4Mode) << it.i4();
                }
            } while (!isI16 && it.rotateI4(it.yuvOut2() + Y_OFF_ENC));
        }

        // Final reconstruction, depending on which mode is selected.
        if (isI16) {
            nz = reconstructIntra16(it, rd, it.yuvOut() + Y_OFF_ENC, it.pred(0));
        } else {
            it.setIntra4Mode(rd.modesI4());
            it.swapOut();
            bestScore = scoreI4;
        }

        // ... and UV!
        if (refineUvMode) {
            refineUvMode(it, lambdaDUv);
        }
        nz |= reconstructUv(it, rd, it.yuvOut() + U_OFF_ENC, it.mbUvMode());

        rd.nz(nz);
        rd.score(bestScore);
    }

    /**
     * @libwebp src/enc/quant_enc.c part of RefineUsingDistortion
     */
    private static void refineUvMode(Vp8EncIterator it, int lambdaDUv) {
        final byte[] mem = it.yuvMem();
        int bestMode = -1;
        long bestUvScore = MAX_COST;
        final int src = it.yuvIn() + U_OFF_ENC;
        for (int mode = 0; mode < NUM_PRED_MODES; ++mode) {
            final int ref = it.yuvP() + uvModeOffset(mode);
            final long score = Distortion.sse16x8(mem, src, mem, ref) * RD_DISTO_MULT + Costs.fixedCostUv(mode) * lambdaDUv;
            if (score < bestUvScore) {
                bestMode = mode;
                bestUvScore = score;
            }
        }
        it.setIntraUvMode(bestMode);
    }

    /**
     * Pick best modes and fills the levels.
     *
     * @return true if skipped
     * @libwebp src/enc/quant_enc.c VP8Decimate
     */
    static boolean decimate(Vp8EncIterator it, Vp8ModeScore rd, int rdOpt) {
        final int method = it.enc().method();
        rd.initScore();

        // We can perform predictions for Luma16x16 and Chroma8x8 already. Luma4x4 predictions needs to be done
        // as-we-go.
        makeLuma16Preds(it);
        makeChroma8Preds(it);

        if (rdOpt > RD_OPT_NONE) {
            it.doTrellis(rdOpt >= RD_OPT_TRELLIS_ALL);
            pickBestIntra16(it, rd);
            if (method >= 2) {
                pickBestIntra4(it, rd);
            }
            pickBestUv(it, rd);
            if (rdOpt == RD_OPT_TRELLIS) {  // finish off with trellis-optim now
                it.doTrellis(true);
                simpleQuantize(it, rd);
            }
        } else {
            // At this point we have heuristically decided intra16 / intra4. For method >= 2, pick the best
            // intra4/intra16 based on SSE (~tad slower). For method <= 1, we don't re-examine the decision but just go
            // ahead with quantization/reconstruction.
            refineUsingDistortion(it, (method >= 2), (method >= 1), rd);
        }
        final boolean isSkipped = (rd.nz() == 0);
        it.setSkip(isSkipped);
        return isSkipped;
    }
}
