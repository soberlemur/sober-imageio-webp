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

import com.soberlemur.webp.WebPEncodingError;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.lossy.dsp.Distortion;

import static com.soberlemur.webp.internal.FormatConstants.CHUNK_HEADER_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.RIFF_HEADER_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.VP8_FRAME_HEADER_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.VP8_MAX_PARTITION0_SIZE;
import static com.soberlemur.webp.internal.lossy.FrameProbas.finalizeSkipProba;
import static com.soberlemur.webp.internal.lossy.FrameProbas.finalizeTokenProbas;
import static com.soberlemur.webp.internal.lossy.FrameProbas.resetTokenStats;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_MB_SEGMENTS;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.RD_OPT_BASIC;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.RD_OPT_NONE;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.U_OFF_ENC;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.V_OFF_ENC;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.Y_OFF_ENC;

/**
 * The main loops of the VP8 encoder: the statistics passes that settle the probabilities (and the quantizer for a
 * target size or PSNR), then the final coding of the partitions, directly or through the token buffer.
 */
final class FrameLoop {

    // multi-pass convergence
    private static final int HEADER_SIZE_ESTIMATE = RIFF_HEADER_SIZE + CHUNK_HEADER_SIZE + VP8_FRAME_HEADER_SIZE;
    private static final double DQ_LIMIT = 0.4;  // convergence is considered reached if dq < DQ_LIMIT
    // we allow 2k of extra head-room in PARTITION0 limit.
    private static final long PARTITION0_SIZE_LIMIT = (VP8_MAX_PARTITION0_SIZE - 2048L) << 11;

    private static final int[] K_AVERAGE_BYTES_PER_MB = { 50, 24, 16, 9, 7, 5, 3, 2 };

    private static final int MIN_COUNT = 96;  // minimum number of macroblocks before updating stats

    private FrameLoop() {
        // static functions only
    }

    /**
     * @libwebp src/enc/frame_enc.c Clamp
     */
    private static float clamp(float v, float min, float max) {
        final float clamped;
        if (v < min) {
            clamped = min;
        } else {
            clamped = (v > max) ? max : v;
        }
        return clamped;
    }

    /**
     * Struct for organizing convergence in either size or PSNR.
     *
     * @libwebp src/enc/frame_enc.c PassStats
     */
    private static final class PassStats {
        private boolean isFirst;
        private float dq;
        private float q;
        private float lastQ;
        private float qmin;
        private float qmax;
        private double value;  // PSNR or size
        private double lastValue;
        private double target;
        private boolean doSizeSearch;

        /**
         * @libwebp src/enc/frame_enc.c InitPassStats
         */
        PassStats(Vp8Encoder enc) {
            final long targetSize = enc.config().targetSize();
            final float targetPsnr = enc.config().targetPsnr();
            doSizeSearch = (targetSize != 0);
            isFirst = true;
            dq = 10.f;
            qmin = 1.f * enc.config().qmin();
            qmax = 1.f * enc.config().qmax();
            q = clamp(enc.config().quality(), qmin, qmax);
            lastQ = q;
            if (doSizeSearch) {
                target = (double) targetSize;
            } else {
                target = (targetPsnr > 0.) ? targetPsnr : 40.;  // default, just in case
            }
            value = 0.;
            lastValue = 0.;
        }

        /**
         * @libwebp src/enc/frame_enc.c ComputeNextQ
         */
        float computeNextQ() {
            final float nextDq;
            if (isFirst) {
                nextDq = (value > target) ? -dq : dq;
                isFirst = false;
            } else if (value != lastValue) {
                final double slope = (target - value) / (lastValue - value);
                nextDq = (float) (slope * (lastQ - q));
            } else {
                nextDq = 0.f;  // we're done?!
            }
            // Limit variable to avoid large swings.
            dq = clamp(nextDq, -30.f, 30.f);
            lastQ = q;
            lastValue = value;
            q = clamp(q + dq, qmin, qmax);
            return q;
        }
    }

    /**
     * @libwebp src/enc/frame_enc.c ResetSSE
     */
    private static void resetSse(Vp8Encoder enc) {
        enc.sse()[0] = 0;
        enc.sse()[1] = 0;
        enc.sse()[2] = 0;
        // Note: enc->sse[3] is managed by alpha.c
        enc.sseCount(0);
    }

    /**
     * @libwebp src/enc/frame_enc.c StoreSSE
     */
    private static void storeSse(Vp8EncIterator it) {
        final Vp8Encoder enc = it.enc();
        final byte[] mem = it.yuvMem();
        final int in = it.yuvIn();
        final int out = it.yuvOut();
        // Note: not totally accurate at boundary. And doesn't include in-loop filter.
        enc.sse()[0] += Distortion.sse16x16(mem, in + Y_OFF_ENC, mem, out + Y_OFF_ENC);
        enc.sse()[1] += Distortion.sse8x8(mem, in + U_OFF_ENC, mem, out + U_OFF_ENC);
        enc.sse()[2] += Distortion.sse8x8(mem, in + V_OFF_ENC, mem, out + V_OFF_ENC);
        enc.sseCount(enc.sseCount() + 16 * 16);
    }

    /**
     * The statistics part: the extra info map of the picture is not supported.
     *
     * @libwebp src/enc/frame_enc.c part of StoreSideInfo
     */
    private static void storeSideInfo(Vp8EncIterator it) {
        final Vp8Encoder enc = it.enc();
        if (enc.stats() != null) {
            storeSse(it);
            enc.blockCount()[0] += (it.mbType() == 0) ? 1 : 0;
            enc.blockCount()[1] += (it.mbType() == 1) ? 1 : 0;
            enc.blockCount()[2] += it.mbSkip() ? 1 : 0;
        }
    }

    /**
     * @libwebp src/enc/frame_enc.c ResetSideInfo
     */
    private static void resetSideInfo(Vp8EncIterator it) {
        final Vp8Encoder enc = it.enc();
        if (enc.stats() != null) {
            Arrays.fill(enc.blockCount(), 0);
        }
        resetSse(enc);
    }

    /**
     * The arguments are {@code uint64_t} counts, far below 2^63.
     *
     * @libwebp src/enc/frame_enc.c GetPSNR
     */
    private static double getPsnr(long mse, long size) {
        // size, a sample count, is never 0
        return (mse > 0 && size > 0) ? 10. * StrictMath.log10(255. * 255. * size / mse) : 99;
    }

    /**
     * @libwebp src/enc/frame_enc.c SetLoopParams
     */
    private static void setLoopParams(Vp8Encoder enc, float quality) {
        // Make sure the quality parameter is inside valid bounds
        final float q = clamp(quality, 0.f, 100.f);

        SegmentParams.setSegmentParams(enc, q);  // setup segment quantizations and filters
        FrameProbas.setSegmentProbas(enc);  // compute segment probabilities

        FrameProbas.resetStats(enc);
        resetSse(enc);
    }

    /**
     * One statistics pass over {@code nbMbs} macroblocks.
     *
     * @return partition #0's estimated size, legitimately 0 with RD_OPT_NONE
     * @throws WebPEncodingException with USER_ABORT if the user aborted
     * @libwebp src/enc/frame_enc.c OneStatPass
     */
    private static long oneStatPass(Vp8Encoder enc, int rdOpt, int nbMbs, int percentDelta, PassStats s) throws WebPEncodingException {
        int remaining = nbMbs;
        long size = 0;
        long p0 = 0;
        long distortion = 0;
        final long pixelCount = (long) nbMbs * 384;

        final Vp8EncIterator it = new Vp8EncIterator(enc);
        setLoopParams(enc, s.q);
        final Vp8ModeScore info = new Vp8ModeScore();
        do {
            it.importSamples(null);
            if (ModeDecision.decimate(it, info, rdOpt)) {
                // Just record the number of skips and act like skip_proba is not used.
                enc.proba().nbSkip(enc.proba().nbSkip() + 1);
            }
            CoeffCoding.recordResiduals(it, info);
            size += info.r() + info.h();
            p0 += info.h();
            distortion += info.d();
            if (percentDelta != 0) {  // always true: at most 10 passes share 20 percent
                it.progress(percentDelta);
            }
            it.saveBoundary();
        } while (it.next() && --remaining > 0);

        p0 += enc.segmentHdrSize();
        if (s.doSizeSearch) {
            size += finalizeSkipProba(enc);
            size += finalizeTokenProbas(enc.proba());
            size = ((size + p0 + 1024) >> 11) + HEADER_SIZE_ESTIMATE;
            s.value = (double) size;
        } else {
            s.value = getPsnr(distortion, pixelCount);
        }
        return p0;
    }

    /**
     * Only collect statistics (number of skips, token usage, ...). This is used for deciding optimal probabilities. It
     * also modifies the quantizer value if some target (size, PSNR) was specified.
     *
     * @throws WebPEncodingException with USER_ABORT if the user aborted
     * @libwebp src/enc/frame_enc.c StatLoop
     */
    private static void statLoop(Vp8Encoder enc) throws WebPEncodingException {
        final int method = enc.method();
        final boolean doSearch = enc.doSearch();
        final boolean fastProbe = ((method == 0 || method == 3) && !doSearch);
        int numPassLeft = enc.config().pass();
        final int taskPercent = 20;
        final int percentPerPass = (taskPercent + numPassLeft / 2) / numPassLeft;
        final int finalPercent = enc.progress().percent() + taskPercent;
        final int rdOpt = (method >= 3 || doSearch) ? RD_OPT_BASIC : RD_OPT_NONE;
        int nbMbs = enc.mbW() * enc.mbH();
        final PassStats stats = new PassStats(enc);
        resetTokenStats(enc);

        // Fast mode: quick analysis pass over few mbs. Better than nothing.
        if (fastProbe) {
            if (method == 3) {  // we need more stats for method 3 to be reliable.
                nbMbs = (nbMbs > 200) ? nbMbs >> 1 : 100;
            } else {
                nbMbs = (nbMbs > 200) ? nbMbs >> 2 : 50;
            }
        }

        boolean done = false;
        // The loop ends through 'done', which the last pass sets. A pass starts with |dq| above DQ_LIMIT: it starts at
        // 10, and the search stops once it falls below. The same holds in VP8EncTokenLoop.
        while (!done && numPassLeft-- > 0) {
            final boolean isLastPass = (Math.abs(stats.dq) <= DQ_LIMIT) || (numPassLeft == 0) || (enc.maxI4HeaderBits() == 0);
            final long sizeP0 = oneStatPass(enc, rdOpt, nbMbs, percentPerPass, stats);
            if (enc.maxI4HeaderBits() > 0 && sizeP0 > PARTITION0_SIZE_LIMIT) {
                ++numPassLeft;
                enc.maxI4HeaderBits(enc.maxI4HeaderBits() >> 1);  // strengthen header bit limitation...
                // ...and start over
            } else if (isLastPass) {
                done = true;
            } else if (doSearch) {
                // If no target size: just do several pass without changing 'q'
                stats.computeNextQ();
                done = Math.abs(stats.dq) <= DQ_LIMIT;
            }
        }
        if (!doSearch || !stats.doSizeSearch) {
            // Need to finalize probas now, since it wasn't done during the search.
            finalizeSkipProba(enc);
            finalizeTokenProbas(enc.proba());
        }
        enc.proba().calculateLevelCosts();  // finalize costs
        enc.progress().report(finalPercent);
    }

    /**
     * Uses 'base_quant' -> must be called after VP8SetSegmentParams().
     *
     * @throws WebPEncodingException with OUT_OF_MEMORY if a bit-writer cannot allocate its buffer
     * @libwebp src/enc/frame_enc.c InitBitWriters
     */
    private static void initBitWriters(Vp8Encoder enc) throws WebPEncodingException {
        final int averageBytesPerMb = K_AVERAGE_BYTES_PER_MB[enc.baseQuant() >> 4];
        final int bytesPerParts = enc.mbW() * enc.mbH() * averageBytesPerMb / enc.numParts();
        // Initialize the bit-writers
        boolean ok = true;
        for (int p = 0; ok && p < enc.numParts(); ++p) {
            ok = enc.part(p).init(bytesPerParts);
        }
        if (!ok) {
            // malloc error occurred
            throw new WebPEncodingException(WebPEncodingError.OUT_OF_MEMORY);
        }
    }

    /**
     * Finalizes the partitions and the filter strength.
     *
     * @throws WebPEncodingException with OUT_OF_MEMORY if a partition failed to grow
     * @libwebp src/enc/frame_enc.c PostLoopFinalize
     */
    private static void postLoopFinalize(Vp8EncIterator it, boolean ok) throws WebPEncodingException {
        final Vp8Encoder enc = it.enc();
        boolean finished = ok;
        if (finished) {  // Finalize the partitions, check for extra errors.
            for (int p = 0; p < enc.numParts(); ++p) {
                enc.part(p).finish();
                finished &= !enc.part(p).error();
            }
        }

        if (!finished) {
            // Something bad happened -> need to do some memory cleanup.
            throw new WebPEncodingException(WebPEncodingError.OUT_OF_MEMORY);
        }
        // All good. Finish up.
        if (enc.stats() != null) {  // finalize byte counters...
            for (int i = 0; i <= 2; ++i) {
                for (int s = 0; s < NUM_MB_SEGMENTS; ++s) {
                    enc.residualBytes()[i * NUM_MB_SEGMENTS + s] = (int) ((it.bitCount()[3 * s + i] + 7) >> 3);
                }
            }
        }
        FilterStrength.adjustFilterStrength(it);  // ...and store filter stats.
    }

    /**
     * @libwebp src/enc/frame_enc.c ResetAfterSkip
     */
    private static void resetAfterSkip(Vp8EncIterator it) {
        final int[] nz = it.enc().nz();
        if (it.mbType() == 1) {
            nz[it.nz()] = 0;  // reset all predictors
            it.leftNz()[8] = 0;
        } else {
            nz[it.nz()] &= (1 << 24);  // preserve the dc_nz bit
        }
    }

    /**
     * Does the final bitstream coding.
     *
     * @throws WebPEncodingException with OUT_OF_MEMORY or USER_ABORT
     * @libwebp src/enc/frame_enc.c VP8EncLoop
     */
    static void encLoop(Vp8Encoder enc) throws WebPEncodingException {
        statLoop(enc);  // stats-collection loop
        initBitWriters(enc);

        final Vp8EncIterator it = new Vp8EncIterator(enc);
        FilterStrength.initFilter(it);
        final Vp8ModeScore info = new Vp8ModeScore();
        boolean ok = true;
        do {
            final boolean dontUseSkip = !enc.proba().useSkipProba();
            final int rdOpt = enc.rdOptLevel();

            it.importSamples(null);
            // Warning! order is important: first call VP8Decimate() and *then* decide how to code the skip decision
            // if there's one.
            if (!ModeDecision.decimate(it, info, rdOpt) || dontUseSkip) {
                CoeffCoding.codeResiduals(it.bw(), it, info);
                // enc->pic->error_code is set in PostLoopFinalize().
                ok = !it.bw().error();
            } else {  // reset predictors after a skip
                resetAfterSkip(it);
            }
            if (ok) {
                storeSideInfo(it);
                FilterStrength.storeFilterStats(it);
                it.progress(20);
                it.saveBoundary();
            }
        } while (ok && it.next());

        postLoopFinalize(it, ok);
    }

    /**
     * Single pass using Token Buffer.
     * <p>
     * Kept whole to mirror VP8EncTokenLoop(): its steps share most of its locals.
     *
     * @throws WebPEncodingException with OUT_OF_MEMORY or USER_ABORT
     * @libwebp src/enc/frame_enc.c VP8EncTokenLoop
     */
    static void encTokenLoop(Vp8Encoder enc) throws WebPEncodingException {
        // Roughly refresh the proba eight times per pass
        int maxCount = (enc.mbW() * enc.mbH()) >> 3;
        int numPassLeft = enc.config().pass();
        int remainingProgress = 40;  // percents
        final boolean doSearch = enc.doSearch();
        Vp8EncIterator it = null;
        final Vp8EncProba proba = enc.proba();
        final int rdOpt = enc.rdOptLevel();
        final long pixelCount = (long) enc.mbW() * enc.mbH() * 384;
        final PassStats stats = new PassStats(enc);
        final Vp8ModeScore info = new Vp8ModeScore();

        if (maxCount < MIN_COUNT) {
            maxCount = MIN_COUNT;
        }

        assert enc.numParts() == 1;
        assert enc.useTokens();
        assert !proba.useSkipProba();
        assert rdOpt >= RD_OPT_BASIC;  // otherwise, token-buffer won't be useful
        assert numPassLeft > 0;

        boolean done = false;
        while (!done && numPassLeft-- > 0) {
            final boolean isLastPass = (Math.abs(stats.dq) <= DQ_LIMIT) || (numPassLeft == 0) || (enc.maxI4HeaderBits() == 0);
            long sizeP0 = 0;
            long distortion = 0;
            int cnt = maxCount;
            // The final number of passes is not trivial to know in advance.
            final int passProgress = remainingProgress / (2 + numPassLeft);
            remainingProgress -= passProgress;
            it = new Vp8EncIterator(enc);
            setLoopParams(enc, stats.q);
            if (isLastPass) {
                resetTokenStats(enc);
                FilterStrength.initFilter(it);  // don't collect stats until last pass (too costly)
            }
            enc.tokens().clear();
            do {
                it.importSamples(null);
                if (--cnt < 0) {
                    finalizeTokenProbas(proba);
                    proba.calculateLevelCosts();  // refresh cost tables for rd-opt
                    cnt = maxCount;
                }
                ModeDecision.decimate(it, info, rdOpt);
                CoeffCoding.recordTokens(it, info, enc.tokens());
                sizeP0 += info.h();
                distortion += info.d();
                if (isLastPass) {
                    storeSideInfo(it);
                    FilterStrength.storeFilterStats(it);
                    it.progress(passProgress);
                }
                it.saveBoundary();
            } while (it.next());
            sizeP0 += enc.segmentHdrSize();
            if (stats.doSizeSearch) {
                long size = finalizeTokenProbas(enc.proba());
                size += enc.tokens().estimateTokenSize(proba.coeffs());
                size = (size + sizeP0 + 1024) >> 11;  // -> size in bytes
                size += HEADER_SIZE_ESTIMATE;
                stats.value = (double) size;
            } else {  // compute and store PSNR
                stats.value = getPsnr(distortion, pixelCount);
            }

            if (enc.maxI4HeaderBits() > 0 && sizeP0 > PARTITION0_SIZE_LIMIT) {
                ++numPassLeft;
                enc.maxI4HeaderBits(enc.maxI4HeaderBits() >> 1);  // strengthen header bit limitation...
                if (isLastPass) {
                    resetSideInfo(it);
                }
                // ...and start over
            } else if (isLastPass) {
                done = true;
            } else if (doSearch) {
                stats.computeNextQ();  // Adjust q
            }
        }
        if (!stats.doSizeSearch) {
            finalizeTokenProbas(enc.proba());
        }
        // writer only needed now, when 'base_quant' is final
        initBitWriters(enc);
        enc.tokens().emitTokens(enc.part(0), proba.coeffs(), true);
        enc.progress().report(enc.progress().percent() + remainingProgress);
        postLoopFinalize(it, true);
    }
}
