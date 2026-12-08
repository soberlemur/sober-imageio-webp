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

import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.BPS;

/**
 * Seeded generators of sample blocks and coefficient blocks for the DSP tests, and conversions to and from WDMP
 * records. The first cases of each group are extreme blocks (all 0, all 255, alternating 0/255, max-magnitude
 * coefficients), the rest are random.
 */
final class DspInputs {

    static final int ROWS4 = 4 * BPS;
    static final int ROWS16 = 16 * BPS;

    /** The number of leading cases that pair the three extreme sample kinds. */
    static final int EXTREME_PAIRS = 9;

    enum SampleKind {
        ZERO, MAX, CHECKER, NOISE, SMOOTH, NEAR_FLAT
    }

    private DspInputs() {
        // static helpers only
    }

    /**
     * @param which 0 for the first block of a case, 1 for the second
     * @return the extreme kinds paired in all combinations for {@code index < 9}, random kinds afterwards
     */
    static SampleKind kind(SplitMix64 random, int index, int which) {
        if (index < EXTREME_PAIRS) {
            return SampleKind.values()[which == 0 ? index % 3 : index / 3];
        }
        return switch (random.nextInt(12)) {
            case 0 -> SampleKind.ZERO;
            case 1 -> SampleKind.MAX;
            case 2 -> SampleKind.CHECKER;
            case 3, 4, 5 -> SampleKind.NOISE;
            case 6, 7, 8 -> SampleKind.SMOOTH;
            default -> SampleKind.NEAR_FLAT;
        };
    }

    /**
     * Fills {@code dst[off, off + size)} with samples of the given kind, laid out with the stride {@code BPS}.
     */
    static void fillSamples(SplitMix64 random, SampleKind kind, byte[] dst, int off, int size) {
        switch (kind) {
            case ZERO -> Arrays.fill(dst, off, off + size, (byte) 0);
            case MAX -> Arrays.fill(dst, off, off + size, (byte) 255);
            case CHECKER -> {
                for (int i = 0; i < size; i++) {
                    dst[off + i] = (byte) ((((i % BPS) + (i / BPS)) & 1) == 0 ? 0 : 255);
                }
            }
            case NOISE -> {
                for (int i = 0; i < size; i++) {
                    dst[off + i] = (byte) random.nextInt();
                }
            }
            case SMOOTH -> fillSmooth(random, dst, off, size);
            case NEAR_FLAT -> {
                Arrays.fill(dst, off, off + size, (byte) random.nextInt(256));
                for (int k = random.nextInt(0, 3); k > 0; k--) {
                    dst[off + random.nextInt(size)] = (byte) random.nextInt();
                }
            }
        }
    }

    private static void fillSmooth(SplitMix64 random, byte[] dst, int off, int size) {
        final int base = random.nextInt(256);
        final int gx = random.nextInt(-8, 8);
        final int gy = random.nextInt(-8, 8);
        final int amplitude = random.nextInt(0, 6);
        for (int i = 0; i < size; i++) {
            int v = base + gx * (i % BPS) + gy * (i / BPS) + random.nextInt(-amplitude, amplitude);
            dst[off + i] = (byte) Math.clamp(v, 0, 255);
        }
    }

    /**
     * Fills {@code dst[off, off + size)} with coefficients: zeros, the int16 extremes and alternating extremes for the
     * first four cases, then full-range, 12-bit, sparse or small random values.
     */
    static void fillCoeffs(SplitMix64 random, int index, short[] dst, int off, int size) {
        final int kind = index < 4 ? index : 4 + random.nextInt(4);
        for (int i = 0; i < size; i++) {
            dst[off + i] = (short) switch (kind) {
                case 0 -> 0;
                case 1 -> Short.MAX_VALUE;
                case 2 -> Short.MIN_VALUE;
                case 3 -> (i & 1) == 0 ? Short.MAX_VALUE : Short.MIN_VALUE;
                case 4 -> random.nextInt();
                case 5 -> random.nextInt(-2048, 2047);
                case 6 -> random.chance(20) ? random.nextInt(-2048, 2047) : 0;
                default -> random.nextInt(-20, 20);
            };
        }
    }

    static int[] toInts(short[] values) {
        var ints = new int[values.length];
        for (int i = 0; i < values.length; i++) {
            ints[i] = values[i];
        }
        return ints;
    }

    static short[] shorts(Wdmp dump, String name) {
        var ints = dump.ints(name);
        var values = new short[ints.length];
        for (int i = 0; i < ints.length; i++) {
            values[i] = (short) ints[i];
        }
        return values;
    }

    static long[] doubleBits(double[] values) {
        return Arrays.stream(values).mapToLong(Double::doubleToRawLongBits).toArray();
    }
}
