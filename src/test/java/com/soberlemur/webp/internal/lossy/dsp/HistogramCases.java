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

import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.MAX_COEFF_THRESH;
import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.ROWS16;
import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.fillSamples;
import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.kind;

/**
 * {@code CollectHistogram_C} on the luma (blocks 0 to 16) and chroma (16 to 24) ranges the analysis uses and on random
 * ranges, and {@code VP8SetHistogramData} on random distributions.
 */
final class HistogramCases implements DspCases {

    private static final int BINS = MAX_COEFF_THRESH + 1;

    @Override
    public Wdmp inputs(SplitMix64 random, int count) {
        var ref = new byte[count * ROWS16];
        var pred = new byte[count * ROWS16];
        var range = new int[count * 2];
        var distribution = new int[count * BINS];
        for (int i = 0; i < count; i++) {
            fillSamples(random, kind(random, i, 0), ref, i * ROWS16, ROWS16);
            fillSamples(random, kind(random, i, 1), pred, i * ROWS16, ROWS16);
            switch (random.nextInt(3)) {
                case 0 -> {
                    range[2 * i] = 0;
                    range[2 * i + 1] = 16;
                }
                case 1 -> {
                    range[2 * i] = 16;
                    range[2 * i + 1] = 24;
                }
                default -> {
                    range[2 * i] = random.nextInt(0, 24);
                    range[2 * i + 1] = random.nextInt(range[2 * i], 24);
                }
            }
            fillDistribution(random, distribution, i * BINS);
        }
        return new Wdmp().putBytes("histo.ref", ref).putBytes("histo.pred", pred).putInts("histo.range", Wdmp.Type.I32, range)
                .putInts("histoset.distribution", Wdmp.Type.I32, distribution);
    }

    private static void fillDistribution(SplitMix64 random, int[] distribution, int off) {
        final int kind = random.nextInt(4);
        for (int k = 0; k < BINS; k++) {
            distribution[off + k] = switch (kind) {
                case 0 -> 0;
                case 1 -> random.chance(15) ? random.nextInt(1, 256) : 0;
                case 2 -> random.nextInt(-100, 100);
                default -> random.nextInt();
            };
        }
    }

    @Override
    public Wdmp run(Wdmp in) {
        var ref = in.bytes("histo.ref");
        var pred = in.bytes("histo.pred");
        var range = in.ints("histo.range");
        var distribution = in.ints("histoset.distribution");
        int n = ref.length / ROWS16;
        var collect = new int[n * 2];
        var set = new int[n * 2];
        var histo = new Vp8Histogram();
        for (int i = 0; i < n; i++) {
            Histograms.collectHistogram(ref, i * ROWS16, pred, i * ROWS16, range[2 * i], range[2 * i + 1], histo);
            collect[2 * i] = histo.maxValue();
            collect[2 * i + 1] = histo.lastNonZero();
            var bins = new int[BINS];
            System.arraycopy(distribution, i * BINS, bins, 0, BINS);
            Histograms.setHistogramData(bins, histo);
            set[2 * i] = histo.maxValue();
            set[2 * i + 1] = histo.lastNonZero();
        }
        return new Wdmp().putInts("histo.collect", Wdmp.Type.I32, collect).putInts("histoset.result", Wdmp.Type.I32, set);
    }

    @Override
    public List<String> outputs() {
        return List.of("histo.collect", "histoset.result");
    }
}
