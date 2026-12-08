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

import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.fillSamples;
import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.kind;

/**
 * The intra predictors {@code Intra16Preds_C}, {@code IntraChromaPreds_C} and {@code Intra4Preds_C}, all writing into
 * one zeroed prediction buffer per case. Bit 0 of the flags makes {@code left} available, bit 1 {@code top}; the
 * first 36 cases pair every flag combination with the extreme sample kinds.
 */
final class PredictionCases implements DspCases {

    /** PRED_SIZE_ENC: the I16, chroma and I4 prediction areas */
    static final int PRED_SIZE = 56 * DspConstants.BPS;
    private static final int LEFT_SIZE = 33;
    private static final int TOP_SIZE = 16;
    private static final int TOP4_SIZE = 13;

    @Override
    public Wdmp inputs(SplitMix64 random, int count) {
        var flags = new int[count];
        var left = new byte[count * LEFT_SIZE];
        var top = new byte[count * TOP_SIZE];
        var top4 = new byte[count * TOP4_SIZE];
        for (int i = 0; i < count; i++) {
            flags[i] = i < 4 * DspInputs.EXTREME_PAIRS ? i % 4 : random.nextInt(4);
            fillSamples(random, kind(random, i / 4, 0), left, i * LEFT_SIZE, LEFT_SIZE);
            fillSamples(random, kind(random, i / 4, 1), top, i * TOP_SIZE, TOP_SIZE);
            fillSamples(random, kind(random, i / 4, 0), top4, i * TOP4_SIZE, TOP4_SIZE);
        }
        return new Wdmp().putInts("pred.flags", Wdmp.Type.U8, flags).putBytes("pred.left", left).putBytes("pred.top", top)
                .putBytes("pred.top4", top4);
    }

    @Override
    public Wdmp run(Wdmp in) {
        var flags = in.ints("pred.flags");
        var left = in.bytes("pred.left");
        var top = in.bytes("pred.top");
        var top4 = in.bytes("pred.top4");
        int n = flags.length;
        var dst = new byte[n * PRED_SIZE];
        for (int i = 0; i < n; i++) {
            var l = (flags[i] & 1) != 0 ? left : null;
            var t = (flags[i] & 2) != 0 ? top : null;
            IntraPredictions.encPredLuma16(dst, i * PRED_SIZE, l, i * LEFT_SIZE + 1, t, i * TOP_SIZE);
            IntraPredictions.encPredChroma8(dst, i * PRED_SIZE, l, i * LEFT_SIZE + 1, t, i * TOP_SIZE);
            IntraPredictions.encPredLuma4(dst, i * PRED_SIZE, top4, i * TOP4_SIZE + 5);
        }
        return new Wdmp().putBytes("pred.dst", dst);
    }

    @Override
    public List<String> outputs() {
        return List.of("pred.dst");
    }
}
