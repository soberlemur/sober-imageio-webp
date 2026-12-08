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

import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.ROWS4;
import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.fillCoeffs;
import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.fillSamples;
import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.kind;
import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.shorts;
import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.toInts;

/**
 * The forward and inverse DCT ({@code FTransform_C}, {@code FTransform2_C}, {@code ITransform_C}) and the forward and
 * inverse Walsh-Hadamard transforms ({@code FTransformWHT_C}, {@code TransformWHT_C}).
 */
final class TransformCases implements DspCases {

    @Override
    public Wdmp inputs(SplitMix64 random, int count) {
        var src = new byte[count * ROWS4];
        var ref = new byte[count * ROWS4];
        var idctRef = new byte[count * ROWS4];
        var idctIn = new short[count * 32];
        var fwhtIn = new short[count * 256];
        var iwhtIn = new short[count * 16];
        for (int i = 0; i < count; i++) {
            fillSamples(random, kind(random, i, 0), src, i * ROWS4, ROWS4);
            fillSamples(random, kind(random, i, 1), ref, i * ROWS4, ROWS4);
            fillSamples(random, kind(random, i, 0), idctRef, i * ROWS4, ROWS4);
            fillCoeffs(random, i, idctIn, i * 32, 32);
            fillCoeffs(random, i, fwhtIn, i * 256, 256);
            fillCoeffs(random, i, iwhtIn, i * 16, 16);
        }
        return new Wdmp().putBytes("fdct.src", src).putBytes("fdct.ref", ref).putBytes("idct.ref", idctRef)
                .putInts("idct.in", Wdmp.Type.I16, toInts(idctIn)).putInts("fwht.in", Wdmp.Type.I16, toInts(fwhtIn))
                .putInts("iwht.in", Wdmp.Type.I16, toInts(iwhtIn));
    }

    @Override
    public Wdmp run(Wdmp in) {
        var src = in.bytes("fdct.src");
        var ref = in.bytes("fdct.ref");
        var idctRef = in.bytes("idct.ref");
        var idctIn = shorts(in, "idct.in");
        var fwhtIn = shorts(in, "fwht.in");
        var iwhtIn = shorts(in, "iwht.in");
        int n = src.length / ROWS4;
        var fdct = new short[n * 16];
        var fdct2 = new short[n * 32];
        var idctOne = new byte[n * ROWS4];
        var idctTwo = new byte[n * ROWS4];
        var fwht = new short[n * 16];
        var iwht = new short[n * 256];
        for (int i = 0; i < n; i++) {
            Transforms.fTransform(src, i * ROWS4, ref, i * ROWS4, fdct, i * 16);
            Transforms.fTransform2(src, i * ROWS4, ref, i * ROWS4, fdct2, i * 32);
            Transforms.iTransform(idctRef, i * ROWS4, idctIn, i * 32, idctOne, i * ROWS4, false);
            Transforms.iTransform(idctRef, i * ROWS4, idctIn, i * 32, idctTwo, i * ROWS4, true);
            Transforms.fTransformWht(fwhtIn, i * 256, fwht, i * 16);
            Transforms.transformWht(iwhtIn, i * 16, iwht, i * 256);
        }
        return new Wdmp().putInts("fdct.out", Wdmp.Type.I16, toInts(fdct)).putInts("fdct2.out", Wdmp.Type.I16, toInts(fdct2))
                .putBytes("idct.one", idctOne).putBytes("idct.two", idctTwo).putInts("fwht.out", Wdmp.Type.I16, toInts(fwht))
                .putInts("iwht.out", Wdmp.Type.I16, toInts(iwht));
    }

    @Override
    public List<String> outputs() {
        return List.of("fdct.out", "fdct2.out", "idct.one", "idct.two", "fwht.out", "iwht.out");
    }
}
