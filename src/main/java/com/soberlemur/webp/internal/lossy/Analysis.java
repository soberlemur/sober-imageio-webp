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
 * Ported from libwebp src/enc/analysis_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy;

import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.lossy.dsp.Distortion;
import com.soberlemur.webp.internal.lossy.dsp.Histograms;
import com.soberlemur.webp.internal.lossy.dsp.Vp8Histogram;

import static com.soberlemur.webp.internal.lossy.Reconstruction.i16ModeOffset;
import static com.soberlemur.webp.internal.lossy.Reconstruction.uvModeOffset;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_MB_SEGMENTS;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.U_OFF_ENC;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.Y_OFF_ENC;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.BPS;

/**
 * Macroblock analysis: the susceptibility of each macroblock from its DCT-coefficient histograms, the segments
 * assigned by k-means on the susceptibility histogram, and a first choice of the prediction modes. The analysis runs
 * on one thread ({@code thread_level} is always 0).
 */
final class Analysis {

    private static final int MAX_ITERS_K_MEANS = 6;

    private static final int MAX_ALPHA = 255;  // 8b of precision for susceptibilities.
    private static final int ALPHA_SCALE = 2 * MAX_ALPHA;  // scaling factor for alpha.
    private static final int DEFAULT_ALPHA = -1;

    // Number of modes to inspect for 'alpha' evaluation. We don't need to test all the possible modes during the
    // analysis phase: we risk falling into a local optimum, or be subject to boundary effect
    private static final int MAX_INTRA16_MODE = 2;
    private static final int MAX_UV_MODE = 2;

    private Analysis() {
        // static functions only
    }

    /**
     * Smooth the segment map by replacing isolated block by the majority of its neighbours.
     *
     * @libwebp src/enc/analysis_enc.c SmoothSegmentMap
     */
    private static void smoothSegmentMap(Vp8Encoder enc) {
        final int w = enc.mbW();
        final int h = enc.mbH();
        final int majorityCnt3x3Grid = 5;
        final byte[] tmp = new byte[w * h];
        final byte[] segments = enc.mbSegment();
        for (int y = 1; y < h - 1; ++y) {
            for (int x = 1; x < w - 1; ++x) {
                final int[] cnt = new int[NUM_MB_SEGMENTS];
                final int mb = x + w * y;
                int majoritySeg = segments[mb];
                // Check the 8 neighbouring segment values.
                cnt[segments[mb - w - 1]]++;  // top-left
                cnt[segments[mb - w + 0]]++;  // top
                cnt[segments[mb - w + 1]]++;  // top-right
                cnt[segments[mb - 1]]++;  // left
                cnt[segments[mb + 1]]++;  // right
                cnt[segments[mb + w - 1]]++;  // bottom-left
                cnt[segments[mb + w + 0]]++;  // bottom
                cnt[segments[mb + w + 1]]++;  // bottom-right
                boolean found = false;
                for (int n = 0; n < NUM_MB_SEGMENTS && !found; ++n) {
                    if (cnt[n] >= majorityCnt3x3Grid) {
                        majoritySeg = n;
                        found = true;
                    }
                }
                tmp[x + y * w] = (byte) majoritySeg;
            }
        }
        for (int y = 1; y < h - 1; ++y) {
            for (int x = 1; x < w - 1; ++x) {
                segments[x + w * y] = tmp[x + y * w];
            }
        }
    }

    /**
     * @libwebp src/enc/analysis_enc.c clip
     */
    private static int clip(int v, int m, int max) {
        final int clipped;
        if (v < m) {
            clipped = m;
        } else {
            clipped = Math.min(v, max);
        }
        return clipped;
    }

    /**
     * Set segment susceptibility 'alpha' / 'beta'.
     *
     * @libwebp src/enc/analysis_enc.c SetSegmentAlphas
     */
    private static void setSegmentAlphas(Vp8Encoder enc, int[] centers, int mid) {
        final int nb = enc.numSegments();
        int min = centers[0];
        int max = centers[0];

        if (nb > 1) {
            for (int n = 0; n < nb; ++n) {
                if (min > centers[n]) {
                    min = centers[n];
                }
                if (max < centers[n]) {
                    max = centers[n];
                }
            }
        }
        if (max == min) {
            max = min + 1;
        }
        assert mid <= max && mid >= min;
        for (int n = 0; n < nb; ++n) {
            final int alpha = 255 * (centers[n] - mid) / (max - min);
            final int beta = 255 * (centers[n] - min) / (max - min);
            enc.dqm(n).alpha(clip(alpha, -127, 127));
            enc.dqm(n).beta(clip(beta, 0, 255));
        }
    }

    /**
     * @libwebp src/enc/analysis_enc.c FinalAlphaValue
     */
    private static int finalAlphaValue(int alpha) {
        return clip(MAX_ALPHA - alpha, 0, MAX_ALPHA);
    }

    /**
     * 'alpha' will later be clipped to [0..MAX_ALPHA] range, clamping outer values which happen to be mostly noise.
     * This leaves the maximum precision for handling the useful small values which contribute most.
     *
     * @libwebp src/enc/analysis_enc.c GetAlpha
     */
    private static int getAlpha(Vp8Histogram histo) {
        final int maxValue = histo.maxValue();
        final int lastNonZero = histo.lastNonZero();
        // maxValue is always above 1: 128 or 256 coefficients fill 32 bins
        return (maxValue > 1) ? ALPHA_SCALE * lastNonZero / maxValue : 0;
    }

    /**
     * @libwebp src/enc/analysis_enc.c InitHistogram
     */
    private static Vp8Histogram initHistogram() {
        final Vp8Histogram histo = new Vp8Histogram();
        histo.maxValue(0);
        histo.lastNonZero(1);
        return histo;
    }

    /**
     * Simplified k-Means, to assign Nb segments based on alpha-histogram.
     * <p>
     * Kept whole to mirror AssignSegments(): its steps share most of its locals.
     *
     * @libwebp src/enc/analysis_enc.c AssignSegments
     */
    private static void assignSegments(Vp8Encoder enc, int[] alphas) {
        // 'num_segments' is previously validated and <= NUM_MB_SEGMENTS, but an explicit check is needed to avoid
        // spurious warning about 'n + 1' exceeding array bounds of 'centers' with some compilers (noticed with
        // gcc-4.9).
        final int nb = Math.min(enc.numSegments(), NUM_MB_SEGMENTS);
        final int[] centers = new int[NUM_MB_SEGMENTS];
        int weightedAverage = 0;
        final int[] map = new int[MAX_ALPHA + 1];
        // 'int' type is ok for histo, and won't overflow
        final int[] accum = new int[NUM_MB_SEGMENTS];
        final int[] distAccum = new int[NUM_MB_SEGMENTS];

        assert nb >= 1;
        assert nb <= NUM_MB_SEGMENTS;

        // bracket the input
        int n = 0;
        // n stays within MAX_ALPHA: some alpha has macroblocks
        while (n <= MAX_ALPHA && alphas[n] == 0) {
            ++n;
        }
        final int minA = n;
        n = MAX_ALPHA;
        while (n > minA && alphas[n] == 0) {
            --n;
        }
        final int maxA = n;
        final int rangeA = maxA - minA;

        // Spread initial centers evenly
        for (int k = 0, m = 1; k < nb; ++k, m += 2) {
            assert m < 2 * nb;
            centers[k] = minA + (m * rangeA) / (2 * nb);
        }

        boolean converged = false;
        for (int k = 0; k < MAX_ITERS_K_MEANS && !converged; ++k) {  // few iters are enough
            // Reset stats
            for (n = 0; n < nb; ++n) {
                accum[n] = 0;
                distAccum[n] = 0;
            }
            // Assign nearest center for each 'a'
            n = 0;  // track the nearest center for current 'a'
            for (int a = minA; a <= maxA; ++a) {
                if (alphas[a] != 0) {
                    while (n + 1 < nb && Math.abs(a - centers[n + 1]) < Math.abs(a - centers[n])) {
                        n++;
                    }
                    map[a] = n;
                    // accumulate contribution into best centroid
                    distAccum[n] += a * alphas[a];
                    accum[n] += alphas[a];
                }
            }
            // All point are classified. Move the centroids to the center of their respective cloud.
            int displaced = 0;
            weightedAverage = 0;
            int totalWeight = 0;
            for (n = 0; n < nb; ++n) {
                if (accum[n] != 0) {
                    final int newCenter = (distAccum[n] + accum[n] / 2) / accum[n];
                    displaced += Math.abs(centers[n] - newCenter);
                    centers[n] = newCenter;
                    weightedAverage += newCenter * accum[n];
                    totalWeight += accum[n];
                }
            }
            weightedAverage = (weightedAverage + totalWeight / 2) / totalWeight;
            converged = displaced < 5;  // no need to keep on looping...
        }

        // Map each original value to the closest centroid
        final byte[] segments = enc.mbSegment();
        final byte[] mbAlpha = enc.mbAlpha();
        for (n = 0; n < enc.mbW() * enc.mbH(); ++n) {
            final int alpha = mbAlpha[n] & 0xff;
            segments[n] = (byte) map[alpha];
            mbAlpha[n] = (byte) centers[map[alpha]];  // for the record.
        }

        if (nb > 1) {
            final boolean smooth = (enc.config().preprocessing() & 1) != 0;
            if (smooth) {
                smoothSegmentMap(enc);
            }
        }

        setSegmentAlphas(enc, centers, weightedAverage);  // pick some alphas.
    }

    /**
     * @libwebp src/enc/analysis_enc.c MBAnalyzeBestIntra16Mode
     */
    private static int mbAnalyzeBestIntra16Mode(Vp8EncIterator it) {
        final int maxMode = MAX_INTRA16_MODE;
        int bestAlpha = DEFAULT_ALPHA;
        int bestMode = 0;

        Reconstruction.makeLuma16Preds(it);
        for (int mode = 0; mode < maxMode; ++mode) {
            final Vp8Histogram histo = initHistogram();
            Histograms.collectHistogram(it.yuvMem(), it.yuvIn() + Y_OFF_ENC, it.yuvMem(), it.yuvP() + i16ModeOffset(mode), 0, 16, histo);
            final int alpha = getAlpha(histo);
            if (alpha > bestAlpha) {
                bestAlpha = alpha;
                bestMode = mode;
            }
        }
        it.setIntra16Mode(bestMode);
        return bestAlpha;
    }

    /**
     * Empirical cut-off value, should be around 16 (~=block size). We use the [8-17] range and favor intra4 at high
     * quality, intra16 for low quality.
     *
     * @libwebp src/enc/analysis_enc.c FastMBAnalyze
     */
    private static int fastMbAnalyze(Vp8EncIterator it) {
        final int q = (int) it.enc().config().quality();
        final long kThreshold = 8 + (17 - 8) * q / 100;
        final int[] dc = new int[16];
        for (int k = 0; k < 16; k += 4) {
            Distortion.mean16x4(it.yuvMem(), it.yuvIn() + Y_OFF_ENC + k * BPS, dc, k);
        }
        long m = 0;
        long m2 = 0;
        for (int k = 0; k < 16; ++k) {
            // dc[k] is at most 16 (for loop of 16)*(16*255) (max value in dc after Mean16x4, which uses two nested
            // loops of 4). Squared as (16*16*255)^2, it fits in a uint32_t.
            final long dc2 = dc[k] * dc[k];
            m += dc[k];
            m2 += dc2;
        }
        if (kThreshold * m2 < m * m) {
            it.setIntra16Mode(0);  // DC16
        } else {
            it.setIntra4Mode(new int[16]);  // DC4
        }
        return 0;
    }

    /**
     * @libwebp src/enc/analysis_enc.c MBAnalyzeBestUVMode
     */
    private static int mbAnalyzeBestUvMode(Vp8EncIterator it) {
        int bestAlpha = DEFAULT_ALPHA;
        int smallestAlpha = 0;
        int bestMode = 0;
        final int maxMode = MAX_UV_MODE;

        Reconstruction.makeChroma8Preds(it);
        for (int mode = 0; mode < maxMode; ++mode) {
            final Vp8Histogram histo = initHistogram();
            Histograms.collectHistogram(it.yuvMem(), it.yuvIn() + U_OFF_ENC, it.yuvMem(), it.yuvP() + uvModeOffset(mode), 16, 16 + 4 + 4,
                    histo);
            final int alpha = getAlpha(histo);
            if (alpha > bestAlpha) {
                bestAlpha = alpha;
            }
            // The best prediction mode tends to be the one with the smallest alpha.
            if (mode == 0 || alpha < smallestAlpha) {
                smallestAlpha = alpha;
                bestMode = mode;
            }
        }
        it.setIntraUvMode(bestMode);
        return bestAlpha;
    }

    /**
     * Collects the susceptibility of the current macroblock in the job's {@code alphas}, and accumulates the
     * susceptibilities for the complexity analysis.
     *
     * @libwebp src/enc/analysis_enc.c MBAnalyze
     */
    private static void mbAnalyze(Vp8EncIterator it, SegmentJob job) {
        final Vp8Encoder enc = it.enc();
        int bestAlpha;

        it.setIntra16Mode(0);  // default: Intra16, DC_PRED
        it.setSkip(false);  // not skipped
        it.setSegment(0);  // default segment, spec-wise.

        if (enc.method() <= 1) {
            bestAlpha = fastMbAnalyze(it);
        } else {
            bestAlpha = mbAnalyzeBestIntra16Mode(it);
        }
        final int bestUvAlpha = mbAnalyzeBestUvMode(it);

        // Final susceptibility mix
        bestAlpha = (3 * bestAlpha + bestUvAlpha + 2) >> 2;
        bestAlpha = finalAlphaValue(bestAlpha);
        job.alphas[bestAlpha]++;
        it.mbAlpha(bestAlpha);  // for later remapping.

        // Accumulate for later complexity analysis.
        job.alpha += bestAlpha;  // mixed susceptibility (not just luma)
        job.uvAlpha += bestUvAlpha;
    }

    /**
     * @libwebp src/enc/analysis_enc.c DefaultMBInfo
     */
    private static void defaultMbInfo(Vp8Encoder enc, int mb) {
        enc.mbType()[mb] = 1;  // I16x16
        enc.mbUvMode()[mb] = 0;
        enc.mbSkip()[mb] = 0;  // not skipped
        enc.mbSegment()[mb] = 0;  // default segment
        enc.mbAlpha()[mb] = 0;
    }

    /**
     * Main analysis loop: collect all susceptibilities for each macroblock and record their distribution in alphas[].
     * Segments is assigned a-posteriori, based on this histogram. We also pick an intra16 prediction mode, which
     * shouldn't be considered final except for fast-encode settings. We can also pick some intra4 modes and decide
     * intra4/intra16, but that's usually almost always a bad choice at this stage.
     *
     * @throws WebPEncodingException with USER_ABORT if the user aborted
     * @libwebp src/enc/analysis_enc.c ResetAllMBInfo
     */
    private static void resetAllMbInfo(Vp8Encoder enc) throws WebPEncodingException {
        for (int n = 0; n < enc.mbW() * enc.mbH(); ++n) {
            defaultMbInfo(enc, n);
        }
        // Default susceptibilities.
        enc.dqm(0).alpha(0);
        enc.dqm(0).beta(0);
        // Note: we can't compute this 'alpha' / 'uv_alpha' -> set to default value.
        enc.alpha(0);
        enc.uvAlpha(0);
        enc.progress().report(enc.progress().percent() + 20);
    }

    /**
     * The single segment job of the analysis: its alphas[] and accumulated susceptibilities.
     *
     * @libwebp src/enc/analysis_enc.c SegmentJob
     */
    private static final class SegmentJob {
        private final int[] alphas = new int[MAX_ALPHA + 1];
        private int alpha;
        private int uvAlpha;
        private final Vp8EncIterator it;
        private final int deltaProgress;

        /**
         * Initialize the job struct with some tasks to perform.
         *
         * @libwebp src/enc/analysis_enc.c InitSegmentJob
         */
        SegmentJob(Vp8Encoder enc, int startRow, int endRow) {
            it = new Vp8EncIterator(enc);
            it.setRow(startRow);
            it.setCountDown((endRow - startRow) * enc.mbW());
            // only one of both jobs can record the progress, since we don't expect the user's hook to be multi-thread
            // safe
            // this port runs a single job from row 0 over every macroblock, as libwebp does without threads
            deltaProgress = (startRow == 0) ? 20 : 0;
        }

        /**
         * Main work call.
         *
         * @throws WebPEncodingException with USER_ABORT if the user aborted
         * @libwebp src/enc/analysis_enc.c DoSegmentsJob
         */
        void run() throws WebPEncodingException {
            if (!it.isDone()) {  // always true: the single job has macroblocks
                final byte[] scratch = new byte[32];
                do {
                    // Let's pretend we have perfect lossless reconstruction.
                    it.importSamples(scratch);
                    mbAnalyze(it, this);
                    it.progress(deltaProgress);
                } while (it.next());
            }
        }
    }

    /**
     * Main entry point.
     *
     * @throws WebPEncodingException with USER_ABORT if the user aborted
     * @libwebp src/enc/analysis_enc.c VP8EncAnalyze
     */
    static void encAnalyze(Vp8Encoder enc) throws WebPEncodingException {
        final boolean doSegments = enc.config().emulateJpegSize()  // We need the complexity evaluation.
                || (enc.numSegments() > 1) || (enc.method() <= 1);  // for method 0 - 1, we need preds[] to be filled.
        if (doSegments) {
            final int lastRow = enc.mbH();
            final int totalMb = lastRow * enc.mbW();
            final SegmentJob mainJob = new SegmentJob(enc, 0, lastRow);
            mainJob.run();
            enc.alpha(mainJob.alpha / totalMb);
            enc.uvAlpha(mainJob.uvAlpha / totalMb);
            assignSegments(enc, mainJob.alphas);
        } else {  // Use only one default segment.
            resetAllMbInfo(enc);
        }
    }
}
