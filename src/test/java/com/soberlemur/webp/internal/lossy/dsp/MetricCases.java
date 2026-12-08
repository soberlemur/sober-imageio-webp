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

import java.util.Arrays;
import java.util.List;

import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.ROWS16;
import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.fillSamples;
import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.kind;

/**
 * The block metrics ({@code SSE*_C}, {@code Disto4x4_C}, {@code Disto16x16_C}, {@code Mean16x4_C}) and the block
 * copies ({@code Copy4x4_C}, {@code Copy16x8_C}, onto zeroed blocks).
 */
final class MetricCases implements DspCases {

    /** quant_enc.c kWeightY, the weights the encoder passes to the texture distortion */
    private static final int[] WEIGHT_Y = { 38, 32, 20, 9, 32, 28, 17, 7, 20, 17, 10, 4, 9, 7, 4, 2 };
    /** Larger weights could overflow the int sums of TTransform, which is undefined behaviour in C. */
    private static final int MAX_WEIGHT = 16383;

    @Override
    public Wdmp inputs(SplitMix64 random, int count) {
        var a = new byte[count * ROWS16];
        var b = new byte[count * ROWS16];
        var w = new int[count * 16];
        for (int i = 0; i < count; i++) {
            fillSamples(random, kind(random, i, 0), a, i * ROWS16, ROWS16);
            fillSamples(random, kind(random, i, 1), b, i * ROWS16, ROWS16);
            int weights = i < 3 ? i : random.nextInt(3, 5);
            for (int k = 0; k < 16; k++) {
                w[i * 16 + k] = switch (weights) {
                    case 0 -> MAX_WEIGHT;
                    case 1 -> 0;
                    case 2, 3 -> WEIGHT_Y[k];
                    default -> random.nextInt(0, MAX_WEIGHT);
                };
            }
        }
        return new Wdmp().putBytes("metric.a", a).putBytes("metric.b", b).putInts("metric.w", Wdmp.Type.U16, w);
    }

    @Override
    public Wdmp run(Wdmp in) {
        var a = in.bytes("metric.a");
        var b = in.bytes("metric.b");
        var w = in.ints("metric.w");
        int n = a.length / ROWS16;
        var sse16x16 = new int[n];
        var sse16x8 = new int[n];
        var sse8x8 = new int[n];
        var sse4x4 = new int[n];
        var disto4x4 = new int[n];
        var disto16x16 = new int[n];
        var mean = new int[n * 4];
        var copy4x4 = new byte[n * ROWS16];
        var copy16x8 = new byte[n * ROWS16];
        for (int i = 0; i < n; i++) {
            int off = i * ROWS16;
            var weights = Arrays.copyOfRange(w, i * 16, i * 16 + 16);
            sse16x16[i] = Distortion.sse16x16(a, off, b, off);
            sse16x8[i] = Distortion.sse16x8(a, off, b, off);
            sse8x8[i] = Distortion.sse8x8(a, off, b, off);
            sse4x4[i] = Distortion.sse4x4(a, off, b, off);
            disto4x4[i] = Distortion.tDisto4x4(a, off, b, off, weights);
            disto16x16[i] = Distortion.tDisto16x16(a, off, b, off, weights);
            var dc = new int[4];
            Distortion.mean16x4(a, off, dc, 0);
            System.arraycopy(dc, 0, mean, i * 4, 4);
            BlockCopy.copy4x4(a, off, copy4x4, off);
            BlockCopy.copy16x8(a, off, copy16x8, off);
        }
        return new Wdmp().putInts("metric.sse16x16", Wdmp.Type.I32, sse16x16).putInts("metric.sse16x8", Wdmp.Type.I32, sse16x8)
                .putInts("metric.sse8x8", Wdmp.Type.I32, sse8x8).putInts("metric.sse4x4", Wdmp.Type.I32, sse4x4)
                .putInts("metric.disto4x4", Wdmp.Type.I32, disto4x4).putInts("metric.disto16x16", Wdmp.Type.I32, disto16x16)
                .putInts("metric.mean", Wdmp.Type.U32, mean).putBytes("metric.copy4x4", copy4x4).putBytes("metric.copy16x8", copy16x8);
    }

    @Override
    public List<String> outputs() {
        return List.of("metric.sse16x16", "metric.sse16x8", "metric.sse8x8", "metric.sse4x4", "metric.disto4x4", "metric.disto16x16",
                "metric.mean", "metric.copy4x4", "metric.copy16x8");
    }
}
