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

import com.soberlemur.webp.internal.lossy.dsp.Vp8Matrix;
import com.soberlemur.webp.testing.SplitMix64;
import com.soberlemur.webp.testing.Wdmp;

import java.util.Arrays;
import java.util.List;

import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.ROWS16;
import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.fillCoeffs;
import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.shorts;
import static com.soberlemur.webp.internal.lossy.dsp.DspInputs.toInts;

/**
 * {@code Quantize2Blocks_C}, {@code VP8EncQuantizeBlockWHT} ({@code QuantizeBlock_C}), {@code IsFlat} and
 * {@code IsFlatSource16}. Three matrices in four are built like quant_enc.c {@code ExpandMatrix}; the others are random
 * within the field types, so that the uint32 wrap-around and the unsigned comparisons are exercised.
 */
final class QuantizeCases implements DspCases {

    /** quant_enc.c kBiasMatrices: [luma-ac,luma-dc,chroma][dc,ac] */
    private static final int[][] BIAS_MATRICES = { { 96, 110 }, { 96, 108 }, { 110, 115 } };
    /** quant_enc.c kFreqSharpening */
    private static final int[] FREQ_SHARPENING = { 0, 30, 60, 90, 30, 60, 90, 90, 60, 90, 90, 90, 90, 90, 90, 90 };
    private static final String[] MATRIX = { "quant.q", "quant.iq", "quant.bias", "quant.zthresh", "quant.sharpen" };
    private static final Wdmp.Type[] MATRIX_TYPES = { Wdmp.Type.U16, Wdmp.Type.U16, Wdmp.Type.U32, Wdmp.Type.U32, Wdmp.Type.U16 };

    @Override
    public Wdmp inputs(SplitMix64 random, int count) {
        var coeffs = new short[count * 32];
        var matrices = new int[MATRIX.length][count * 16];
        var levels = new short[count * 256];
        var numBlocks = new int[count];
        var thresh = new int[count];
        var src = new byte[count * ROWS16];
        for (int i = 0; i < count; i++) {
            fillCoeffs(random, i, coeffs, i * 32, 32);
            if (random.chance(75)) {
                expandMatrix(random, matrices, i * 16);
            } else {
                randomMatrix(random, matrices, i * 16);
            }
            fillLevels(random, levels, i * 256);
            numBlocks[i] = switch (random.nextInt(5)) {
                case 0 -> 1;
                case 1 -> 8;
                case 2 -> 16;
                default -> random.nextInt(-1, 16);
            };
            thresh[i] = random.chance(90) ? random.nextInt(0, 5) : random.nextInt(-2, 300);
            fillSource(random, src, i * ROWS16);
        }
        var dump = new Wdmp().putInts("quant.in", Wdmp.Type.I16, toInts(coeffs));
        for (int m = 0; m < MATRIX.length; m++) {
            dump.putInts(MATRIX[m], MATRIX_TYPES[m], matrices[m]);
        }
        return dump.putInts("flat.levels", Wdmp.Type.I16, toInts(levels)).putInts("flat.numBlocks", Wdmp.Type.I32, numBlocks)
                .putInts("flat.thresh", Wdmp.Type.I32, thresh).putBytes("flatsrc.src", src);
    }

    /**
     * The matrix of quant_enc.c ExpandMatrix for a random type and random DC and AC quantizer steps.
     */
    private static void expandMatrix(SplitMix64 random, int[][] matrices, int off) {
        final int type = random.nextInt(3);
        final int[] q = { random.nextInt(4, 160), random.nextInt(4, 320) };
        for (int i = 0; i < 16; i++) {
            final int isAcCoeff = i > 0 ? 1 : 0;
            final int iq = (1 << DspConstants.QFIX) / q[isAcCoeff];
            final int bias = BIAS_MATRICES[type][isAcCoeff] << (DspConstants.QFIX - 8);
            matrices[0][off + i] = q[isAcCoeff];
            matrices[1][off + i] = iq;
            matrices[2][off + i] = bias;
            matrices[3][off + i] = ((1 << DspConstants.QFIX) - 1 - bias) / iq;
            matrices[4][off + i] = type == 0 ? (FREQ_SHARPENING[i] * q[isAcCoeff]) >> 11 : 0;
        }
    }

    private static void randomMatrix(SplitMix64 random, int[][] matrices, int off) {
        for (int i = 0; i < 16; i++) {
            matrices[0][off + i] = random.nextInt(1 << 16);
            matrices[1][off + i] = random.nextInt(1 << 16);
            matrices[2][off + i] = random.nextInt();
            matrices[3][off + i] = random.chance(50) ? random.nextInt() : random.nextInt(0, 3000);
            matrices[4][off + i] = random.nextInt(1 << 16);
        }
    }

    private static void fillLevels(SplitMix64 random, short[] levels, int off) {
        final int percent = switch (random.nextInt(4)) {
            case 0 -> 0;
            case 1 -> 1;
            case 2 -> 4;
            default -> 30;
        };
        for (int i = 0; i < 256; i++) {
            levels[off + i] = (short) (random.chance(percent) ? random.nextInt(-2047, 2047) : 0);
        }
    }

    /**
     * A flat 16x16 source, sometimes with one sample changed inside or outside (columns 16 to 31) the block.
     */
    private static void fillSource(SplitMix64 random, byte[] src, int off) {
        Arrays.fill(src, off, off + ROWS16, (byte) random.nextInt(256));
        if (random.chance(60)) {
            final int pos = off + random.nextInt(ROWS16);
            src[pos] = (byte) (src[pos] + random.nextInt(1, 255));
        }
    }

    @Override
    public Wdmp run(Wdmp in) {
        var coeffs = shorts(in, "quant.in");
        var matrices = Arrays.stream(MATRIX).map(in::ints).toArray(int[][]::new);
        int n = coeffs.length / 32;
        var levels = new short[n * 32];
        var dq = Arrays.copyOf(coeffs, n * 32);
        var nz = new int[n];
        var whtLevels = new short[n * 16];
        var whtDq = new short[n * 16];
        var whtNz = new int[n];
        for (int i = 0; i < n; i++) {
            var mtx = matrix(matrices, i * 16);
            nz[i] = QuantizeDsp.quantize2Blocks(dq, i * 32, levels, i * 32, mtx);
            System.arraycopy(coeffs, i * 32, whtDq, i * 16, 16);
            whtNz[i] = QuantizeDsp.quantizeBlockWht(whtDq, i * 16, whtLevels, i * 16, mtx);
        }
        var flatLevels = shorts(in, "flat.levels");
        var numBlocks = in.ints("flat.numBlocks");
        var thresh = in.ints("flat.thresh");
        var src = in.bytes("flatsrc.src");
        var isFlat = new int[n];
        var isFlatSource = new int[n];
        for (int i = 0; i < n; i++) {
            isFlat[i] = QuantizeDsp.isFlat(flatLevels, i * 256, numBlocks[i], thresh[i]) ? 1 : 0;
            isFlatSource[i] = QuantizeDsp.isFlatSource16(src, i * ROWS16) ? 1 : 0;
        }
        return new Wdmp().putInts("quant.out", Wdmp.Type.I16, toInts(levels)).putInts("quant.dq", Wdmp.Type.I16, toInts(dq))
                .putInts("quant.nz", Wdmp.Type.I32, nz).putInts("quant.whtOut", Wdmp.Type.I16, toInts(whtLevels))
                .putInts("quant.whtDq", Wdmp.Type.I16, toInts(whtDq)).putInts("quant.whtNz", Wdmp.Type.I32, whtNz)
                .putInts("flat.isFlat", Wdmp.Type.I32, isFlat).putInts("flatsrc.isFlat", Wdmp.Type.I32, isFlatSource);
    }

    private static Vp8Matrix matrix(int[][] matrices, int off) {
        var mtx = new Vp8Matrix();
        System.arraycopy(matrices[0], off, mtx.q(), 0, 16);
        System.arraycopy(matrices[1], off, mtx.iq(), 0, 16);
        System.arraycopy(matrices[2], off, mtx.bias(), 0, 16);
        System.arraycopy(matrices[3], off, mtx.zthresh(), 0, 16);
        System.arraycopy(matrices[4], off, mtx.sharpen(), 0, 16);
        return mtx;
    }

    @Override
    public List<String> outputs() {
        return List.of("quant.out", "quant.dq", "quant.nz", "quant.whtOut", "quant.whtDq", "quant.whtNz", "flat.isFlat", "flatsrc.isFlat");
    }
}
