/*
 * Created on 09/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Contains code adapted from libwebp src/enc/quant_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS
 * files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.benchmark;

import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.BPS;

import java.util.concurrent.TimeUnit;

import com.soberlemur.webp.internal.lossy.dsp.Distortion;
import com.soberlemur.webp.internal.lossy.dsp.QuantizeDsp;
import com.soberlemur.webp.internal.lossy.dsp.Transforms;
import com.soberlemur.webp.internal.lossy.dsp.Vp8Matrix;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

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
    // kWeightY of quant_enc.c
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
        // the coefficients of the residuals, as in kernels.c and as quantizeBlock and iTransform get them in an encode
        for (int i = 0; i < BLOCKS; i++) {
            Transforms.fTransform(a, offset(i), b, offset(i), coeffs, 16 * i);
        }
        // a matrix with the formulas of ExpandMatrix in quant_enc.c, for q 24 (DC) and 30 (AC)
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
