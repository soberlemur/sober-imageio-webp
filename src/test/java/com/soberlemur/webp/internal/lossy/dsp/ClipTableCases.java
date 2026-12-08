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
import java.util.function.IntUnaryOperator;
import java.util.stream.IntStream;

/**
 * Every entry of the dec_clip_tables.c tables {@code VP8ksclip1}, {@code VP8ksclip2}, {@code VP8kclip1} and
 * {@code VP8kabs0}, over their whole index range. The case count is not used.
 */
final class ClipTableCases implements DspCases {

    @Override
    public Wdmp inputs(SplitMix64 random, int count) {
        return new Wdmp().putBytes("clip.run", new byte[] { 1 });
    }

    private static int[] table(int min, int max, IntUnaryOperator entry) {
        return IntStream.rangeClosed(min, max).map(entry).toArray();
    }

    @Override
    public Wdmp run(Wdmp in) {
        return new Wdmp().putInts("clip.sclip1", Wdmp.Type.I32, table(-893, 892, DecClipTables::sclip1))
                .putInts("clip.sclip2", Wdmp.Type.I32, table(-112, 112, DecClipTables::sclip2))
                .putInts("clip.clip1", Wdmp.Type.I32, table(-255, 511, DecClipTables::clip1))
                .putInts("clip.abs0", Wdmp.Type.I32, table(-255, 255, DecClipTables::abs0));
    }

    @Override
    public List<String> outputs() {
        return List.of("clip.sclip1", "clip.sclip2", "clip.clip1", "clip.abs0");
    }
}
