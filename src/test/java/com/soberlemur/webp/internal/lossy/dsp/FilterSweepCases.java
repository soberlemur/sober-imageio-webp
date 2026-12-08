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

/**
 * Exhaustive sweeps of the per-pixel filter helpers through the public filters, hashed with FNV-1a 64 exactly as the
 * harness does (tools/harness/harness_enc_dsp.c {@code SweepDoFilter2}, {@code SweepNeedsFilter},
 * {@code SweepDoFilter4}): {@code DoFilter2_C} on every (p0, q0, p1 - q1), {@code NeedsFilter_C} on every
 * (|p0 - q0|, |p1 - q1|) at every threshold of the simple filter, and {@code DoFilter4_C} on every (p0, q0, x) with the
 * outer samples equal to x. The case count is not used.
 */
final class FilterSweepCases implements DspCases {

    private static final long FNV_OFFSET = 0xcbf29ce484222325L;
    private static final long FNV_PRIME = 0x100000001b3L;

    @Override
    public Wdmp inputs(SplitMix64 random, int count) {
        return new Wdmp().putBytes("filterexh.run", new byte[] { 1 });
    }

    private static long fnv(long hash, byte[] data, int off, int size) {
        long h = hash;
        for (int i = 0; i < size; i++) {
            h = (h ^ (data[off + i] & 0xff)) * FNV_PRIME;
        }
        return h;
    }

    static long[] sweepDoFilter2() {
        var hashes = new long[256];
        var block = new byte[4 * 16];
        for (int p0 = 0; p0 < 256; p0++) {
            long hash = FNV_OFFSET;
            int t = 0;
            while (t < 256 * 511) {
                for (int col = 0; col < 16; col++, t++) {
                    final int q0 = t / 511;
                    final int d = t % 511 - 255;
                    block[col] = (byte) Math.max(d, 0);
                    block[16 + col] = (byte) p0;
                    block[2 * 16 + col] = (byte) q0;
                    block[3 * 16 + col] = (byte) Math.max(-d, 0);
                }
                LoopFilters.simpleVFilter16(block, 2 * 16, 16, 1000);
                hash = fnv(hash, block, 16, 2 * 16);
            }
            hashes[p0] = hash;
        }
        return hashes;
    }

    static long[] sweepNeedsFilter() {
        var hashes = new long[640];
        var block = new byte[4 * 16];
        for (int thresh = 0; thresh < 640; thresh++) {
            long hash = FNV_OFFSET;
            int t = 0;
            while (t < 256 * 256) {
                for (int col = 0; col < 16; col++, t++) {
                    block[col] = (byte) (t % 256);
                    block[16 + col] = (byte) (t / 256);
                    block[2 * 16 + col] = 0;
                    block[3 * 16 + col] = 0;
                }
                LoopFilters.simpleVFilter16(block, 2 * 16, 16, thresh);
                hash = fnv(hash, block, 16, 2 * 16);
            }
            hashes[thresh] = hash;
        }
        return hashes;
    }

    static long[] sweepDoFilter4() {
        var hashes = new long[256];
        var u = new byte[8 * 8];
        var v = new byte[8 * 8];
        for (int p0 = 0; p0 < 256; p0++) {
            long hash = FNV_OFFSET;
            int t = 0;
            while (t < 256 * 256) {
                for (var plane : List.of(u, v)) {
                    for (int col = 0; col < 8; col++, t++) {
                        final int q0 = t / 256;
                        final int x = t % 256;
                        for (int row = 0; row < 8; row++) {
                            plane[row * 8 + col] = (byte) x;
                        }
                        plane[3 * 8 + col] = (byte) p0;
                        plane[4 * 8 + col] = (byte) q0;
                    }
                }
                LoopFilters.vFilter8i(u, 0, v, 0, 8, 1000, 255, 255);
                hash = fnv(hash, u, 2 * 8, 4 * 8);
                hash = fnv(hash, v, 2 * 8, 4 * 8);
            }
            hashes[p0] = hash;
        }
        return hashes;
    }

    @Override
    public Wdmp run(Wdmp in) {
        return new Wdmp().putLongs("filterexh.doFilter2", Wdmp.Type.U64, sweepDoFilter2())
                .putLongs("filterexh.needsFilter", Wdmp.Type.U64, sweepNeedsFilter())
                .putLongs("filterexh.doFilter4", Wdmp.Type.U64, sweepDoFilter4());
    }

    @Override
    public List<String> outputs() {
        return List.of("filterexh.doFilter2", "filterexh.needsFilter", "filterexh.doFilter4");
    }
}
