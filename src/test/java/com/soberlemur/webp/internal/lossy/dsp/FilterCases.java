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

/**
 * The in-loop filters the encoder uses, on blocks of smooth content with steps at the 4x4 block edges, so that every
 * filter decision is taken both ways. Each filter runs on a fresh copy of the input; the outputs are the differences
 * from the input (mod 256), as in the harness. Most thresholds are in the range filter_enc.c {@code DoFilter} uses.
 */
final class FilterCases implements DspCases {

    static final int Y_SIZE = 768;
    static final int UV_SIZE = 512;
    private static final List<String> LUMA = List.of("filter.simpleV16", "filter.simpleH16", "filter.simpleV16i", "filter.simpleH16i",
            "filter.v16i", "filter.h16i");
    private static final int[] NOISE = { 0, 1, 2, 3, 6, 12, 40 };
    private static final int[] STEPS = { 0, 2, 5, 10, 20, 60 };

    @Override
    public Wdmp inputs(SplitMix64 random, int count) {
        var y = new byte[count * Y_SIZE];
        var u = new byte[count * UV_SIZE];
        var v = new byte[count * UV_SIZE];
        var params = new int[count * 4];
        for (int i = 0; i < count; i++) {
            final int stride = random.nextInt(20, 32);
            fillBlock(random, i, y, i * Y_SIZE, Y_SIZE, stride);
            fillBlock(random, i, u, i * UV_SIZE, UV_SIZE, stride);
            fillBlock(random, i, v, i * UV_SIZE, UV_SIZE, stride);
            params[4 * i] = stride;
            if (random.chance(85)) {
                final int level = random.nextInt(0, 63);
                final int ilevel = random.nextInt(1, 63);
                params[4 * i + 1] = 2 * level + ilevel;
                params[4 * i + 2] = ilevel;
                params[4 * i + 3] = (level >= 40) ? 2 : (level >= 15) ? 1 : 0;
            } else {
                params[4 * i + 1] = random.nextInt(-1, 700);
                params[4 * i + 2] = random.nextInt(-1, 300);
                params[4 * i + 3] = random.nextInt(-1, 255);
            }
        }
        return new Wdmp().putBytes("filter.y", y).putBytes("filter.u", u).putBytes("filter.v", v)
                .putInts("filter.params", Wdmp.Type.I32, params);
    }

    /**
     * Smooth content with a random offset per 4x4 block (relative to the filtered block at {@code 4 * stride + 4}) and
     * random noise; the first three cases are all 0, all 255 and alternating 0/255.
     */
    private static void fillBlock(SplitMix64 random, int index, byte[] dst, int off, int size, int stride) {
        if (index < 3) {
            fillSamples(random, DspInputs.SampleKind.values()[index], dst, off, size);
        } else {
            final int base = random.nextInt(40, 215);
            final int noise = NOISE[random.nextInt(NOISE.length)];
            final int step = STEPS[random.nextInt(STEPS.length)];
            final var steps = new int[8 * 8];
            for (int k = 0; k < steps.length; k++) {
                steps[k] = random.nextInt(-step, step);
            }
            for (int i = 0; i < size; i++) {
                final int row = Math.floorDiv(i / stride - 4, 4) + 1;
                final int col = Math.floorDiv(i % stride - 4, 4) + 1;
                final int value = base + steps[Math.min(row, 7) * 8 + col] + random.nextInt(-noise, noise);
                dst[off + i] = (byte) Math.clamp(value, 0, 255);
            }
        }
    }

    @Override
    public Wdmp run(Wdmp in) {
        var y = in.bytes("filter.y");
        var u = in.bytes("filter.u");
        var v = in.bytes("filter.v");
        var params = in.ints("filter.params");
        int n = y.length / Y_SIZE;
        var luma = new byte[LUMA.size()][n * Y_SIZE];
        var v8i = new byte[n * 2 * UV_SIZE];
        var h8i = new byte[n * 2 * UV_SIZE];
        for (int i = 0; i < n; i++) {
            final int stride = params[4 * i];
            final int thresh = params[4 * i + 1];
            final int ithresh = params[4 * i + 2];
            final int hevThresh = params[4 * i + 3];
            final int off = 4 * stride + 4;
            for (var block : luma) {
                System.arraycopy(y, i * Y_SIZE, block, i * Y_SIZE, Y_SIZE);
            }
            final int base = i * Y_SIZE + off;
            LoopFilters.simpleVFilter16(luma[0], base, stride, thresh);
            LoopFilters.simpleHFilter16(luma[1], base, stride, thresh);
            LoopFilters.simpleVFilter16i(luma[2], base, stride, thresh);
            LoopFilters.simpleHFilter16i(luma[3], base, stride, thresh);
            LoopFilters.vFilter16i(luma[4], base, stride, thresh, ithresh, hevThresh);
            LoopFilters.hFilter16i(luma[5], base, stride, thresh, ithresh, hevThresh);
            for (var block : luma) {
                subtract(block, i * Y_SIZE, y, i * Y_SIZE, Y_SIZE);
            }
            final int uOff = i * 2 * UV_SIZE;
            final int vOff = uOff + UV_SIZE;
            for (var chroma : List.of(v8i, h8i)) {
                System.arraycopy(u, i * UV_SIZE, chroma, uOff, UV_SIZE);
                System.arraycopy(v, i * UV_SIZE, chroma, vOff, UV_SIZE);
            }
            LoopFilters.vFilter8i(v8i, uOff + off, v8i, vOff + off, stride, thresh, ithresh, hevThresh);
            LoopFilters.hFilter8i(h8i, uOff + off, h8i, vOff + off, stride, thresh, ithresh, hevThresh);
            for (var chroma : List.of(v8i, h8i)) {
                subtract(chroma, uOff, u, i * UV_SIZE, UV_SIZE);
                subtract(chroma, vOff, v, i * UV_SIZE, UV_SIZE);
            }
        }
        var out = new Wdmp().putBytes("filter.v8i", v8i).putBytes("filter.h8i", h8i);
        for (int f = 0; f < LUMA.size(); f++) {
            out.putBytes(LUMA.get(f), luma[f]);
        }
        return out;
    }

    private static void subtract(byte[] dst, int dstOff, byte[] src, int srcOff, int size) {
        for (int k = 0; k < size; k++) {
            dst[dstOff + k] = (byte) (dst[dstOff + k] - src[srcOff + k]);
        }
    }

    @Override
    public List<String> outputs() {
        return List.of("filter.simpleV16", "filter.simpleH16", "filter.simpleV16i", "filter.simpleH16i", "filter.v16i", "filter.h16i",
                "filter.v8i", "filter.h8i");
    }
}
