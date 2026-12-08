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
 * Ported from libwebp src/enc/filter_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy;

import java.util.Arrays;

import com.soberlemur.webp.internal.lossy.dsp.LoopFilters;
import com.soberlemur.webp.internal.lossy.dsp.Ssim;

import static com.soberlemur.webp.internal.lossy.Vp8Constants.MAX_LF_LEVELS;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_MB_SEGMENTS;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.U_OFF_ENC;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.V_OFF_ENC;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.YUV_SIZE_ENC;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.Y_OFF_ENC;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.BPS;

/**
 * Loop filter strength: the strength needed for an edge step, and the SSIM-driven autofilter that tries the levels
 * around each segment's strength on the sub-block edges.
 */
final class FilterStrength {

    private static final int MAX_DELTA_SIZE = 64;
    private static final int VP8_SSIM_KERNEL = 3;  // total size of the kernel: 2 * VP8_SSIM_KERNEL + 1

    // This table gives, for a given sharpness, the filtering strength to be used (at least) in order to filter a given
    // edge step delta. This is constructed by brute force inspection: for all delta, we iterate over all possible
    // filtering strength / thresh until needs_filter() returns true. kLevelsFromDelta[8][MAX_DELTA_SIZE] flattened.
    private static final int[] K_LEVELS_FROM_DELTA = { //
            0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, //
            37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 0, 1, 2, 3, 5, 6, 7, 8, 9, //
            11, 12, 13, 14, 15, 17, 18, 20, 21, 23, 24, 26, 27, 29, 30, 32, 33, 35, 36, 38, 39, 41, 42, 44, 45, 47, 48, 50, 51, 53, 54, 56, 57, 59, //
            60, 62, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 0, 1, 2, 3, 5, 6, 7, 8, 9, 11, 12, 13, 14, 16, 17, //
            19, 20, 22, 23, 25, 26, 28, 29, 31, 32, 34, 35, 37, 38, 40, 41, 43, 44, 46, 47, 49, 50, 52, 53, 55, 56, 58, 59, 61, 62, 63, 63, 63, 63, //
            63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 0, 1, 2, 3, 5, 6, 7, 8, 9, 11, 12, 13, 15, 16, 18, 19, 21, 22, 24, 25, 27, //
            28, 30, 31, 33, 34, 36, 37, 39, 40, 42, 43, 45, 46, 48, 49, 51, 52, 54, 55, 57, 58, 60, 61, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, //
            63, 63, 63, 63, 63, 63, 63, 63, 63, 0, 1, 2, 3, 5, 6, 7, 8, 9, 11, 12, 14, 15, 17, 18, 20, 21, 23, 24, 26, 27, 29, 30, 32, 33, 35, 36, //
            38, 39, 41, 42, 44, 45, 47, 48, 50, 51, 53, 54, 56, 57, 59, 60, 62, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, //
            63, 63, 63, 0, 1, 2, 4, 5, 7, 8, 9, 11, 12, 13, 15, 16, 17, 19, 20, 22, 23, 25, 26, 28, 29, 31, 32, 34, 35, 37, 38, 40, 41, 43, 44, 46, //
            47, 49, 50, 52, 53, 55, 56, 58, 59, 61, 62, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 0, 1, 2, 4, //
            5, 7, 8, 9, 11, 12, 13, 15, 16, 18, 19, 21, 22, 24, 25, 27, 28, 30, 31, 33, 34, 36, 37, 39, 40, 42, 43, 45, 46, 48, 49, 51, 52, 54, 55, //
            57, 58, 60, 61, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 0, 1, 2, 4, 5, 7, 8, 9, 11, 12, 14, //
            15, 17, 18, 20, 21, 23, 24, 26, 27, 29, 30, 32, 33, 35, 36, 38, 39, 41, 42, 44, 45, 47, 48, 50, 51, 53, 54, 56, 57, 59, 60, 62, 63, 63, //
            63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63, 63 };

    private FilterStrength() {
        // static functions only
    }

    /**
     * @return the filtering strength to be used (at least) in order to filter the edge step {@code delta}
     * @libwebp src/enc/filter_enc.c VP8FilterStrengthFromDelta
     */
    static int filterStrengthFromDelta(int sharpness, int delta) {
        final int pos = (delta < MAX_DELTA_SIZE) ? delta : MAX_DELTA_SIZE - 1;
        assert sharpness >= 0 && sharpness <= 7;
        return K_LEVELS_FROM_DELTA[sharpness * MAX_DELTA_SIZE + pos];
    }

    /**
     * Paragraph 15.4: compute the inner-edge filtering strength.
     *
     * @libwebp src/enc/filter_enc.c GetILevel
     */
    private static int getILevel(int sharpness, int level) {
        int result = level;
        if (sharpness > 0) {
            if (sharpness > 4) {
                result >>= 2;
            } else {
                result >>= 1;
            }
            if (result > 9 - sharpness) {
                result = 9 - sharpness;
            }
        }
        if (result < 1) {
            result = 1;
        }
        return result;
    }

    /**
     * @libwebp src/enc/filter_enc.c DoFilter
     */
    private static void doFilter(Vp8EncIterator it, int level) {
        final Vp8Encoder enc = it.enc();
        final int ilevel = getILevel(enc.config().filterSharpness(), level);
        final int limit = 2 * level + ilevel;
        final byte[] mem = it.yuvMem();
        final int yDst = it.yuvOut2() + Y_OFF_ENC;
        final int uDst = it.yuvOut2() + U_OFF_ENC;
        final int vDst = it.yuvOut2() + V_OFF_ENC;

        // copy current block to yuv_out2
        System.arraycopy(mem, it.yuvOut(), mem, yDst, YUV_SIZE_ENC);

        if (enc.filterSimple()) {  // simple
            LoopFilters.simpleHFilter16i(mem, yDst, BPS, limit);
            LoopFilters.simpleVFilter16i(mem, yDst, BPS, limit);
        } else {  // complex
            final int hevThresh = hevThreshold(level);
            LoopFilters.hFilter16i(mem, yDst, BPS, limit, ilevel, hevThresh);
            LoopFilters.hFilter8i(mem, uDst, mem, vDst, BPS, limit, ilevel, hevThresh);
            LoopFilters.vFilter16i(mem, yDst, BPS, limit, ilevel, hevThresh);
            LoopFilters.vFilter8i(mem, uDst, mem, vDst, BPS, limit, ilevel, hevThresh);
        }
    }

    private static int hevThreshold(int level) {
        final int hevThresh;
        if (level >= 40) {
            hevThresh = 2;
        } else {
            hevThresh = (level >= 15) ? 1 : 0;
        }
        return hevThresh;
    }

    /**
     * SSIM metric for one macroblock.
     *
     * @libwebp src/enc/filter_enc.c GetMBSSIM
     */
    private static double getMbSsim(byte[] mem, int yuv1, int yuv2) {
        double sum = 0.;

        // compute SSIM in a 10 x 10 window
        for (int y = VP8_SSIM_KERNEL; y < 16 - VP8_SSIM_KERNEL; y++) {
            for (int x = VP8_SSIM_KERNEL; x < 16 - VP8_SSIM_KERNEL; x++) {
                sum += Ssim.ssimGetClipped(mem, yuv1 + Y_OFF_ENC, BPS, mem, yuv2 + Y_OFF_ENC, BPS, x, y, 16, 16);
            }
        }
        for (int x = 1; x < 7; x++) {
            for (int y = 1; y < 7; y++) {
                sum += Ssim.ssimGetClipped(mem, yuv1 + U_OFF_ENC, BPS, mem, yuv2 + U_OFF_ENC, BPS, x, y, 8, 8);
                sum += Ssim.ssimGetClipped(mem, yuv1 + V_OFF_ENC, BPS, mem, yuv2 + V_OFF_ENC, BPS, x, y, 8, 8);
            }
        }
        return sum;
    }

    /**
     * @libwebp src/enc/filter_enc.c VP8InitFilter
     */
    static void initFilter(Vp8EncIterator it) {
        if (it.lfStats() != null) {
            Arrays.fill(it.lfStats(), 0.);
        }
    }

    /**
     * @libwebp src/enc/filter_enc.c VP8StoreFilterStats
     */
    static void storeFilterStats(Vp8EncIterator it) {
        final Vp8Encoder enc = it.enc();
        final int s = it.mbSegment();
        final int level0 = enc.dqm(s).fstrength();

        // explore +/-quant range of values around level0
        final int deltaMin = -enc.dqm(s).quant();
        final int deltaMax = enc.dqm(s).quant();
        final int stepSize = (deltaMax - deltaMin >= 4) ? 4 : 1;
        final double[] lfStats = it.lfStats();

        // NOTE: Currently we are applying filter only across the sublock edges. There are two reasons for that.
        // 1. Applying filter on macro block edges will change the pixels in the left and top macro blocks. That will
        // be hard to restore
        // 2. Macro Blocks on the bottom and right are not yet compressed. So we cannot apply filter on the right and
        // bottom macro block edges.
        if (lfStats != null && !(it.mbType() == 1 && it.mbSkip())) {
            final byte[] mem = it.yuvMem();
            // Always try filter level  zero
            lfStats[s * MAX_LF_LEVELS] += getMbSsim(mem, it.yuvIn(), it.yuvOut());

            for (int d = deltaMin; d <= deltaMax; d += stepSize) {
                final int level = level0 + d;
                if (level > 0 && level < MAX_LF_LEVELS) {
                    doFilter(it, level);
                    lfStats[s * MAX_LF_LEVELS + level] += getMbSsim(mem, it.yuvIn(), it.yuvOut2());
                }
            }
        }
    }

    /**
     * @libwebp src/enc/filter_enc.c VP8AdjustFilterStrength
     */
    static void adjustFilterStrength(Vp8EncIterator it) {
        final Vp8Encoder enc = it.enc();
        if (it.lfStats() != null) {
            final double[] lfStats = it.lfStats();
            for (int s = 0; s < NUM_MB_SEGMENTS; s++) {
                int bestLevel = 0;
                // Improvement over filter level 0 should be at least 1e-5 (relatively)
                double bestV = 1.00001 * lfStats[s * MAX_LF_LEVELS];
                for (int i = 1; i < MAX_LF_LEVELS; i++) {
                    final double v = lfStats[s * MAX_LF_LEVELS + i];
                    if (v > bestV) {
                        bestV = v;
                        bestLevel = i;
                    }
                }
                enc.dqm(s).fstrength(bestLevel);
            }
        } else if (enc.config().filterStrength() > 0) {
            int maxLevel = 0;
            for (int s = 0; s < NUM_MB_SEGMENTS; s++) {
                final Vp8SegmentInfo dqm = enc.dqm(s);
                // this '>> 3' accounts for some inverse WHT scaling
                final int delta = (dqm.maxEdge() * dqm.y2().q()[1]) >> 3;
                final int level = filterStrengthFromDelta(enc.filterSharpness(), delta);
                if (level > dqm.fstrength()) {
                    dqm.fstrength(level);
                }
                if (maxLevel < dqm.fstrength()) {
                    maxLevel = dqm.fstrength();
                }
            }
            enc.filterLevel(maxLevel);
        }
    }
}
