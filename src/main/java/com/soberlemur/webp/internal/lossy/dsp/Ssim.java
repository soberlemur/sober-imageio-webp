/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2017 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/dsp/ssim.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy.dsp;

import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.VP8_SSIM_KERNEL;

/**
 * SSIM distortion calculation on a {@code 2 * VP8_SSIM_KERNEL + 1} square window. The C {@code uint32_t} values are
 * {@code int} bit patterns and the {@code uint64_t} values {@code long} bit patterns (docs/DESIGN.md §3.2).
 */
public final class Ssim {

    /**
     * hat-shaped filter. Sum of coefficients is equal to 16.
     *
     * @libwebp src/dsp/ssim.c kWeight
     */
    private static final int[] K_WEIGHT = { 1, 2, 3, 4, 3, 2, 1 };
    private static final int K_WEIGHT_SUM = 16 * 16;  // sum{kWeight}^2

    private Ssim() {
        // static kernels only
    }

    /**
     * @return the uint64 {@code v} converted to double, as C does
     */
    private static double unsignedToDouble(long v) {
        return v >= 0 ? (double) v : ((double) ((v >>> 1) | (v & 1))) * 2.0;
    }

    /**
     * @param n num samples ({@code uint32_t})
     * @libwebp src/dsp/ssim.c SSIMCalculation
     */
    private static double ssimCalculation(DistoStats stats, int n) {
        final int w2 = n * n;
        final long c1 = Integer.toUnsignedLong(20 * w2);
        final long c2 = Integer.toUnsignedLong(60 * w2);
        final long c3 = Integer.toUnsignedLong(8 * 8 * w2);  // 'dark' limit ~= 6
        final long xm = Integer.toUnsignedLong(stats.xm());
        final long ym = Integer.toUnsignedLong(stats.ym());
        final long xmxm = xm * xm;
        final long ymym = ym * ym;
        double r = 1.;  // area is too dark to contribute meaningfully
        if (Long.compareUnsigned(xmxm + ymym, c3) >= 0) {
            final long xmym = xm * ym;
            final long sxy = Integer.toUnsignedLong(stats.xym()) * Integer.toUnsignedLong(n) - xmym;  // can be negative
            final long sxx = Integer.toUnsignedLong(stats.xxm()) * Integer.toUnsignedLong(n) - xmxm;
            final long syy = Integer.toUnsignedLong(stats.yym()) * Integer.toUnsignedLong(n) - ymym;
            // we descale by 8 to prevent overflow during the fnum/fden multiply.
            final long numS = (2 * (sxy < 0 ? 0 : sxy) + c2) >>> 8;
            final long denS = (sxx + syy + c2) >>> 8;
            final long fnum = (2 * xmym + c1) * numS;
            final long fden = (xmxm + ymym + c1) * denS;
            r = unsignedToDouble(fnum) / unsignedToDouble(fden);
            assert r >= 0. && r <= 1.0;
        }
        return r;
    }

    /**
     * Compute the final SSIM value. The non-clipped version assumes stats->w = (2 * VP8_SSIM_KERNEL + 1)^2.
     *
     * @libwebp src/dsp/ssim.c VP8SSIMFromStats
     */
    public static double ssimFromStats(DistoStats stats) {
        return ssimCalculation(stats, K_WEIGHT_SUM);
    }

    /**
     * @libwebp src/dsp/ssim.c VP8SSIMFromStatsClipped
     */
    public static double ssimFromStatsClipped(DistoStats stats) {
        return ssimCalculation(stats, stats.w());
    }

    /**
     * SSIM of the window centred on {@code (xo, yo)}, clipped to a plane of {@code width x height} samples (C's
     * {@code W} and {@code H}).
     *
     * @libwebp src/dsp/ssim.c SSIMGetClipped_C
     */
    public static double ssimGetClipped(byte[] src1, int off1, int stride1, byte[] src2, int off2, int stride2, int xo, int yo, int width,
            int height) {
        final var stats = new DistoStats();
        final int ymin = (yo - VP8_SSIM_KERNEL < 0) ? 0 : yo - VP8_SSIM_KERNEL;
        final int ymax = (yo + VP8_SSIM_KERNEL > height - 1) ? height - 1 : yo + VP8_SSIM_KERNEL;
        final int xmin = (xo - VP8_SSIM_KERNEL < 0) ? 0 : xo - VP8_SSIM_KERNEL;
        final int xmax = (xo + VP8_SSIM_KERNEL > width - 1) ? width - 1 : xo + VP8_SSIM_KERNEL;
        int pos1 = off1 + ymin * stride1;
        int pos2 = off2 + ymin * stride2;
        for (int y = ymin; y <= ymax; ++y, pos1 += stride1, pos2 += stride2) {
            for (int x = xmin; x <= xmax; ++x) {
                final int w = K_WEIGHT[VP8_SSIM_KERNEL + x - xo] * K_WEIGHT[VP8_SSIM_KERNEL + y - yo];
                final int s1 = src1[pos1 + x] & 0xff;
                final int s2 = src2[pos2 + x] & 0xff;
                stats.w(stats.w() + w);
                stats.xm(stats.xm() + w * s1);
                stats.ym(stats.ym() + w * s2);
                stats.xxm(stats.xxm() + w * s1 * s1);
                stats.xym(stats.xym() + w * s1 * s2);
                stats.yym(stats.yym() + w * s2 * s2);
            }
        }
        return ssimFromStatsClipped(stats);
    }

    /**
     * SSIM of the full window starting at {@code src1[off1]} and {@code src2[off2]}, with no clipping.
     *
     * @libwebp src/dsp/ssim.c SSIMGet_C
     */
    public static double ssimGet(byte[] src1, int off1, int stride1, byte[] src2, int off2, int stride2) {
        final var stats = new DistoStats();
        int pos1 = off1;
        int pos2 = off2;
        for (int y = 0; y <= 2 * VP8_SSIM_KERNEL; ++y, pos1 += stride1, pos2 += stride2) {
            for (int x = 0; x <= 2 * VP8_SSIM_KERNEL; ++x) {
                final int w = K_WEIGHT[x] * K_WEIGHT[y];
                final int s1 = src1[pos1 + x] & 0xff;
                final int s2 = src2[pos2 + x] & 0xff;
                stats.xm(stats.xm() + w * s1);
                stats.ym(stats.ym() + w * s2);
                stats.xxm(stats.xxm() + w * s1 * s1);
                stats.xym(stats.xym() + w * s1 * s2);
                stats.yym(stats.yym() + w * s2 * s2);
            }
        }
        return ssimFromStats(stats);
    }
}
