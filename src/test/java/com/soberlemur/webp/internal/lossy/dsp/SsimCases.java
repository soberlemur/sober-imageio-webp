/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 *
 *Redistribution and use in source and binary forms, with or without modification, are permitted provided that the following conditions are met:
 *
 *1. Redistributions of source code must retain the above copyright notice, this list of conditions and the following disclaimer.
 *
 *2. Redistributions in binary form must reproduce the above copyright notice, this list of conditions and the following disclaimer in the documentation and/or other materials provided with the distribution.
 *
 *3. Neither the name of the copyright holder nor the names of its contributors may be used to endorse or promote products derived from this software without specific prior written permission.
 *
 *THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS “AS IS” AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES 
 *OF MERCHANTABILITY AND FITNESS FOR A  *PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, 
 *INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED  TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS;  
 *OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING   
 *NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package com.soberlemur.webp.internal.lossy.dsp;

import com.soberlemur.webp.testing.SplitMix64;
import com.soberlemur.webp.testing.Wdmp;

import java.util.List;

import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.BPS;
import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.doubleBits;
import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.fillSamples;
import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.kind;

/**
 * {@code SSIMGet_C} and {@code SSIMGetClipped_C} on random planes, strides and window centres (a third of them the
 * 16x16 and 8x8 planes of stride BPS that filter_enc.c {@code GetMBSSIM} uses), and {@code VP8SSIMFromStats} and
 * {@code VP8SSIMFromStatsClipped} on the moments of random clipped windows. Results are compared as double bits.
 */
final class SsimCases implements DspCases {

    static final int PLANE_SIZE = 1024;
    private static final int[] WEIGHTS = { 1, 2, 3, 4, 3, 2, 1 };

    @Override
    public Wdmp inputs(SplitMix64 random, int count) {
        var a = new byte[count * PLANE_SIZE];
        var b = new byte[count * PLANE_SIZE];
        var params = new int[count * 6];
        var stats = new int[count * 6];
        for (int i = 0; i < count; i++) {
            fillSamples(random, kind(random, i, 0), a, i * PLANE_SIZE, PLANE_SIZE);
            fillSamples(random, kind(random, i, 1), b, i * PLANE_SIZE, PLANE_SIZE);
            fillParams(random, params, 6 * i);
            fillStats(random, stats, 6 * i);
        }
        return new Wdmp().putBytes("ssim.a", a).putBytes("ssim.b", b).putInts("ssim.params", Wdmp.Type.I32, params)
                .putInts("ssimstats.stats", Wdmp.Type.U32, stats);
    }

    /**
     * stride1, stride2, xo, yo, W, H; both strides are at least 7 for the unclipped window
     */
    private static void fillParams(SplitMix64 random, int[] params, int off) {
        final boolean macroblock = random.chance(33);
        final int size = random.chance(50) ? 16 : 8;
        final int w = macroblock ? size : random.nextInt(1, 32);
        final int h = macroblock ? size : random.nextInt(1, 32);
        params[off] = macroblock ? BPS : random.nextInt(Math.max(w, 7), 32);
        params[off + 1] = macroblock ? BPS : random.nextInt(Math.max(w, 7), 32);
        params[off + 2] = random.nextInt(0, w - 1);
        params[off + 3] = random.nextInt(0, h - 1);
        params[off + 4] = w;
        params[off + 5] = h;
    }

    /**
     * The moments (w, xm, ym, xxm, xym, yym) of a random clipping of the 7x7 window that keeps its centre, as
     * {@code SSIMGetClipped_C} accumulates them. The sum of the weights is then in [16, 256]; smaller sums give 0 / 0 in
     * {@code SSIMCalculation}, which fails its assertion.
     */
    private static void fillStats(SplitMix64 random, int[] stats, int off) {
        final int x0 = random.nextInt(0, 3);
        final int x1 = random.nextInt(3, 6);
        final int y0 = random.nextInt(0, 3);
        final int y1 = random.nextInt(3, 6);
        final int dark = random.chance(20) ? 8 : 256;
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                final int w = WEIGHTS[x] * WEIGHTS[y];
                final int s1 = random.nextInt(dark);
                final int s2 = random.chance(50) ? s1 : random.nextInt(dark);
                stats[off] += w;
                stats[off + 1] += w * s1;
                stats[off + 2] += w * s2;
                stats[off + 3] += w * s1 * s1;
                stats[off + 4] += w * s1 * s2;
                stats[off + 5] += w * s2 * s2;
            }
        }
    }

    @Override
    public Wdmp run(Wdmp in) {
        var a = in.bytes("ssim.a");
        var b = in.bytes("ssim.b");
        var params = in.ints("ssim.params");
        var values = in.ints("ssimstats.stats");
        int n = a.length / PLANE_SIZE;
        var get = new double[n];
        var clipped = new double[n];
        var fromStats = new double[n];
        var fromStatsClipped = new double[n];
        for (int i = 0; i < n; i++) {
            final int p = 6 * i;
            final int off = i * PLANE_SIZE;
            get[i] = Ssim.ssimGet(a, off, params[p], b, off, params[p + 1]);
            clipped[i] = Ssim.ssimGetClipped(a, off, params[p], b, off, params[p + 1], params[p + 2], params[p + 3], params[p + 4],
                    params[p + 5]);
            var stats = new DistoStats();
            stats.w(values[p]);
            stats.xm(values[p + 1]);
            stats.ym(values[p + 2]);
            stats.xxm(values[p + 3]);
            stats.xym(values[p + 4]);
            stats.yym(values[p + 5]);
            fromStats[i] = Ssim.ssimFromStats(stats);
            fromStatsClipped[i] = Ssim.ssimFromStatsClipped(stats);
        }
        return new Wdmp().putLongs("ssim.get", Wdmp.Type.U64, doubleBits(get)).putLongs("ssim.clipped", Wdmp.Type.U64, doubleBits(clipped))
                .putLongs("ssimstats.fromStats", Wdmp.Type.U64, doubleBits(fromStats))
                .putLongs("ssimstats.fromStatsClipped", Wdmp.Type.U64, doubleBits(fromStatsClipped));
    }

    @Override
    public List<String> outputs() {
        return List.of("ssim.get", "ssim.clipped", "ssimstats.fromStats", "ssimstats.fromStatsClipped");
    }
}
