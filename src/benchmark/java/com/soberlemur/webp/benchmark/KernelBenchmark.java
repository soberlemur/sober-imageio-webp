/*
 * Created on 09/12/26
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
package com.soberlemur.webp.benchmark;

import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.BPS;

import java.util.concurrent.TimeUnit;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import com.soberlemur.webp.internal.lossy.Vp8Matrix;
import com.soberlemur.webp.internal.lossy.dsp.Distortion;
import com.soberlemur.webp.internal.lossy.dsp.QuantizeDsp;
import com.soberlemur.webp.internal.lossy.dsp.Transforms;

/**
 * The hot lossy kernels on {@link #BLOCKS} 4x4 blocks of pseudo-random samples, for comparison with the same loops on
 * the libwebp reference build (src/benchmark/c/kernels.c). Each operation runs the kernel once per block.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 5, time = 2)
@Fork(1)
public class KernelBenchmark {

    /** Number of 4x4 blocks: strips of 4 rows of BPS samples */
    private static final int BLOCKS = 4096;
    private static final int[] WEIGHTS = { 38, 32, 20, 9, 32, 28, 17, 7, 20, 17, 10, 4, 9, 7, 4, 2 };

    private final byte[] a = new byte[BLOCKS * 16];
    private final byte[] b = new byte[BLOCKS * 16];
    private final byte[] dst = new byte[BLOCKS * 16];
    private final short[] coeffs = new short[BLOCKS * 16];
    private final short[] levels = new short[BLOCKS * 16];
    private final Vp8Matrix matrix = new Vp8Matrix();

    public KernelBenchmark() {
        int seed = 1;
        for (int i = 0; i < a.length; i++) {
            seed = xorshift(seed);
            a[i] = (byte) seed;
            seed = xorshift(seed);
            // b is a around a: a prediction or a reconstruction of a
            b[i] = (byte) Math.clamp((a[i] & 0xff) + (seed & 15) - 8, 0, 255);
        }
        for (int i = 0; i < coeffs.length; i++) {
            seed = xorshift(seed);
            coeffs[i] = (short) (Integer.remainderUnsigned(seed, 121) - 60);
        }
        for (int i = 0; i < 16; i++) {
            matrix.q()[i] = (i == 0) ? 24 : 30;
            matrix.iq()[i] = (1 << 17) / matrix.q()[i];
            matrix.bias()[i] = ((i == 0) ? 96 : 110) << 9;
            matrix.zthresh()[i] = ((1 << 17) - 1 - matrix.bias()[i]) / matrix.iq()[i];
            matrix.sharpen()[i] = (i == 0) ? 0 : (60 * matrix.q()[i]) >> 11;
        }
    }

    /**
     * The same xorshift32 as kernels.c
     */
    private static int xorshift(int x) {
        x ^= x << 13;
        x ^= x >>> 17;
        return x ^ (x << 5);
    }

    private static int offset(int block) {
        return (block / (BPS / 4)) * 4 * BPS + (block % (BPS / 4)) * 4;
    }

    @Benchmark
    public int tDisto4x4() {
        int sum = 0;
        for (int i = 0; i < BLOCKS; i++) {
            sum += Distortion.tDisto4x4(a, offset(i), b, offset(i), WEIGHTS);
        }
        return sum;
    }

    @Benchmark
    public int sse4x4() {
        int sum = 0;
        for (int i = 0; i < BLOCKS; i++) {
            sum += Distortion.sse4x4(a, offset(i), b, offset(i));
        }
        return sum;
    }

    @Benchmark
    public short[] fTransform() {
        for (int i = 0; i < BLOCKS; i++) {
            Transforms.fTransform(a, offset(i), b, offset(i), coeffs, 16 * i);
        }
        return coeffs;
    }

    @Benchmark
    public byte[] iTransform() {
        for (int i = 0; i < BLOCKS; i++) {
            Transforms.iTransform(b, offset(i), coeffs, 16 * i, dst, offset(i), false);
        }
        return dst;
    }

    @Benchmark
    public int quantizeBlock() {
        int nz = 0;
        for (int i = 0; i < BLOCKS; i++) {
            nz += QuantizeDsp.quantizeBlock(coeffs, 16 * i, levels, 16 * i, matrix);
        }
        return nz;
    }
}
