/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/enc/quant_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy;

import com.soberlemur.webp.internal.lossy.dsp.IntraPredictions;
import com.soberlemur.webp.internal.lossy.dsp.QuantizeDsp;
import com.soberlemur.webp.internal.lossy.dsp.Transforms;
import com.soberlemur.webp.internal.lossy.dsp.Vp8Matrix;

import static com.soberlemur.webp.internal.lossy.Trellis.TYPE_CHROMA_A;
import static com.soberlemur.webp.internal.lossy.Trellis.TYPE_I16_AC;
import static com.soberlemur.webp.internal.lossy.Trellis.TYPE_I4_AC;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.C8DC8;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.C8HE8;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.C8TM8;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.C8VE8;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I16DC16;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I16HE16;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I16TM16;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I16VE16;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4DC4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4HD4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4HE4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4HU4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4LD4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4RD4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4TM4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4VE4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4VL4;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.I4VR4;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.U_OFF_ENC;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.Y_OFF_ENC;
import static com.soberlemur.webp.internal.lossy.dsp.QuantizeDsp.quantDiv;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.BPS;

/**
 * Predictions in the cache, and the reconstruction of a block: difference, transform, quantize, back-transform, add.
 * Blocks are addressed by their offset in the iterator's {@link Vp8EncIterator#yuvMem()}; the 16 coefficients of
 * {@code tmp[n]} are at {@code 16 * n}.
 */
final class Reconstruction {

    private static final boolean DO_TRELLIS_I4 = true;
    private static final boolean DO_TRELLIS_I16 = true;  // not a huge gain, but ok at low bitrate.
    private static final boolean DO_TRELLIS_UV = false;  // disable trellis for UV. Risky. Not worth.

    // Diffusion weights. We under-correct a bit (15/16th of the error is actually diffused) to avoid 'rainbow'
    // chessboard pattern of blocks at q~=0.
    private static final int C1 = 7;  // fraction of error sent to the 4x4 block below
    private static final int C2 = 8;  // fraction of error sent to the 4x4 block on the right
    private static final int DSHIFT = 4;
    private static final int DSCALE = 1;  // storage descaling, needed to make the error fit int8_t

    // Must be ordered using {DC_PRED, TM_PRED, V_PRED, H_PRED} as index
    private static final int[] VP8_I16_MODE_OFFSETS = { I16DC16, I16TM16, I16VE16, I16HE16 };
    private static final int[] VP8_UV_MODE_OFFSETS = { C8DC8, C8TM8, C8VE8, C8HE8 };
    // Must be indexed using {B_DC_PRED -> B_HU_PRED} as index
    private static final int[] VP8_I4_MODE_OFFSETS = { I4DC4, I4TM4, I4VE4, I4HE4, I4RD4, I4VR4, I4LD4, I4VL4, I4HD4, I4HU4 };

    // Layout:
    // +----+----+
    // |YYYY|UUVV| 0
    // |YYYY|UUVV| 4
    // |YYYY|....| 8
    // |YYYY|....| 12
    // +----+----+
    private static final int[] VP8_SCAN = { // Luma
            0 + 0 * BPS, 4 + 0 * BPS, 8 + 0 * BPS, 12 + 0 * BPS, //
            0 + 4 * BPS, 4 + 4 * BPS, 8 + 4 * BPS, 12 + 4 * BPS, //
            0 + 8 * BPS, 4 + 8 * BPS, 8 + 8 * BPS, 12 + 8 * BPS, //
            0 + 12 * BPS, 4 + 12 * BPS, 8 + 12 * BPS, 12 + 12 * BPS };
    private static final int[] VP8_SCAN_UV = { //
            0 + 0 * BPS, 4 + 0 * BPS, 0 + 4 * BPS, 4 + 4 * BPS,  // U
            8 + 0 * BPS, 12 + 0 * BPS, 8 + 4 * BPS, 12 + 4 * BPS };  // V

    private Reconstruction() {
        // static functions only
    }

    /**
     * @libwebp src/enc/quant_enc.c VP8I16ModeOffsets
     */
    static int i16ModeOffset(int mode) {
        return VP8_I16_MODE_OFFSETS[mode];
    }

    /**
     * @libwebp src/enc/quant_enc.c VP8UVModeOffsets
     */
    static int uvModeOffset(int mode) {
        return VP8_UV_MODE_OFFSETS[mode];
    }

    /**
     * @libwebp src/enc/quant_enc.c VP8I4ModeOffsets
     */
    static int i4ModeOffset(int mode) {
        return VP8_I4_MODE_OFFSETS[mode];
    }

    /**
     * @return the offset of the 4x4 luma block {@code n} in a samples area
     * @libwebp src/enc/quant_enc.c VP8Scan
     */
    static int scan(int n) {
        return VP8_SCAN[n];
    }

    /**
     * @libwebp src/enc/quant_enc.c VP8ScanUV
     */
    private static int scanUv(int n) {
        return VP8_SCAN_UV[n];
    }

    /**
     * @libwebp src/enc/quant_enc.c VP8MakeLuma16Preds
     */
    static void makeLuma16Preds(Vp8EncIterator it) {
        final byte[] left = (it.x() != 0) ? it.yuvLeftMem() : null;
        final byte[] top = (it.y() != 0) ? it.topMem() : null;
        IntraPredictions.encPredLuma16(it.yuvMem(), it.yuvP(), left, it.yLeft(), top, it.yTop());
    }

    /**
     * @libwebp src/enc/quant_enc.c VP8MakeChroma8Preds
     */
    static void makeChroma8Preds(Vp8EncIterator it) {
        final byte[] left = (it.x() != 0) ? it.yuvLeftMem() : null;
        final byte[] top = (it.y() != 0) ? it.topMem() : null;
        IntraPredictions.encPredChroma8(it.yuvMem(), it.yuvP(), left, it.uLeft(), top, it.uvTop());
    }

    /**
     * Form all the ten Intra4x4 predictions in the 'yuv_p' cache for the 4x4 block it->i4.
     *
     * @libwebp src/enc/quant_enc.c MakeIntra4Preds
     */
    static void makeIntra4Preds(Vp8EncIterator it) {
        IntraPredictions.encPredLuma4(it.yuvMem(), it.yuvP(), it.i4Boundary(), it.i4Top());
    }

    /**
     * Reconstructs the 16x16 luma block at {@code yuvOut} and stores the levels in {@code rd}.
     *
     * @return the non-zero bits
     * @libwebp src/enc/quant_enc.c ReconstructIntra16
     */
    static int reconstructIntra16(Vp8EncIterator it, Vp8ModeScore rd, int yuvOut, int mode) {
        final Vp8Encoder enc = it.enc();
        final byte[] mem = it.yuvMem();
        final int ref = it.yuvP() + VP8_I16_MODE_OFFSETS[mode];
        final int src = it.yuvIn() + Y_OFF_ENC;
        final Vp8SegmentInfo dqm = enc.dqm(it.mbSegment());
        final short[] yAcLevels = rd.yAcLevels();
        int nz = 0;
        final short[] tmp = new short[16 * 16];
        final short[] dcTmp = new short[16];
        for (int n = 0; n < 16; n += 2) {
            Transforms.fTransform2(mem, src + VP8_SCAN[n], mem, ref + VP8_SCAN[n], tmp, 16 * n);
        }
        Transforms.fTransformWht(tmp, 0, dcTmp, 0);
        nz |= QuantizeDsp.quantizeBlockWht(dcTmp, 0, rd.yDcLevels(), 0, dqm.y2()) << 24;
        if (DO_TRELLIS_I16 && it.doTrellis()) {
            it.nzToBytes();
            final int[] topNz = it.topNz();
            final int[] leftNz = it.leftNz();
            for (int y = 0, n = 0; y < 4; ++y) {
                for (int x = 0; x < 4; ++x, ++n) {
                    final int ctx = topNz[x] + leftNz[y];
                    final int nonZero = enc.trellis().trellisQuantizeBlock(enc, tmp, 16 * n, yAcLevels, 16 * n, ctx, TYPE_I16_AC, dqm.y1(),
                            dqm.lambdaTrellisI16()) ? 1 : 0;
                    topNz[x] = nonZero;
                    leftNz[y] = nonZero;
                    yAcLevels[16 * n] = 0;
                    nz |= nonZero << n;
                }
            }
        } else {
            for (int n = 0; n < 16; n += 2) {
                // Zero-out the first coeff, so that: a) nz is correct below, and b) finding 'last' non-zero coeffs in
                // SetResidualCoeffs() is simplified.
                tmp[16 * n] = 0;
                tmp[16 * (n + 1)] = 0;
                nz |= QuantizeDsp.quantize2Blocks(tmp, 16 * n, yAcLevels, 16 * n, dqm.y1()) << n;
                assert yAcLevels[16 * n] == 0;
                assert yAcLevels[16 * (n + 1)] == 0;
            }
        }
        // Transform back
        Transforms.transformWht(dcTmp, 0, tmp, 0);
        for (int n = 0; n < 16; n += 2) {
            Transforms.iTransform(mem, ref + VP8_SCAN[n], tmp, 16 * n, mem, yuvOut + VP8_SCAN[n], true);
        }
        return nz;
    }

    /**
     * Reconstructs the 4x4 luma block {@code src} at {@code yuvOut}, all offsets in the iterator's samples.
     *
     * @return the non-zero bit
     * @libwebp src/enc/quant_enc.c ReconstructIntra4
     */
    static int reconstructIntra4(Vp8EncIterator it, short[] levels, int levelsOffset, int src, int yuvOut, int mode) {
        final Vp8Encoder enc = it.enc();
        final byte[] mem = it.yuvMem();
        final int ref = it.yuvP() + VP8_I4_MODE_OFFSETS[mode];
        final Vp8SegmentInfo dqm = enc.dqm(it.mbSegment());
        final int nz;
        final short[] tmp = new short[16];
        Transforms.fTransform(mem, src, mem, ref, tmp, 0);
        if (DO_TRELLIS_I4 && it.doTrellis()) {
            final int x = it.i4() & 3;
            final int y = it.i4() >> 2;
            final int ctx = it.topNz()[x] + it.leftNz()[y];
            nz = enc.trellis().trellisQuantizeBlock(enc, tmp, 0, levels, levelsOffset, ctx, TYPE_I4_AC, dqm.y1(), dqm.lambdaTrellisI4()) ? 1 : 0;
        } else {
            nz = QuantizeDsp.quantizeBlock(tmp, 0, levels, levelsOffset, dqm.y1());
        }
        Transforms.iTransform(mem, ref, tmp, 0, mem, yuvOut, false);
        return nz;
    }

    /**
     * Quantize as usual, but also compute and return the quantization error. Error is already divided by DSHIFT.
     *
     * @libwebp src/enc/quant_enc.c QuantizeSingle
     */
    private static int quantizeSingle(short[] v, int offset, Vp8Matrix mtx) {
        int value = v[offset];
        final boolean sign = (value < 0);
        if (sign) {
            value = -value;
        }
        final int err;
        if (value > mtx.zthresh()[0]) {
            final int qV = quantDiv(value, mtx.iq()[0], mtx.bias()[0]) * mtx.q()[0];
            err = value - qV;
            v[offset] = (short) (sign ? -qV : qV);
        } else {
            err = value;
            v[offset] = 0;
        }
        return (sign ? -err : err) >> DSCALE;
    }

    /**
     * Applies the DC error diffusion to the U/V blocks of {@code tmp} and stores the final errors in {@code rd}.
     *
     * @libwebp src/enc/quant_enc.c CorrectDCValues
     */
    private static void correctDcValues(Vp8EncIterator it, Vp8Matrix mtx, short[] tmp, Vp8ModeScore rd) {
        //         | top[0] | top[1]
        // --------+--------+---------
        // left[0] | tmp[0]   tmp[1]  <->   err0 err1
        // left[1] | tmp[2]   tmp[3]        err2 err3
        //
        // Final errors {err1,err2,err3} are preserved and later restored
        // as top[]/left[] on the next block.
        final byte[] topDerr = it.topDerr();
        final byte[] leftDerr = it.leftDerr();
        final byte[] derr = rd.derr();
        for (int ch = 0; ch <= 1; ++ch) {
            final int top = 4 * it.x() + 2 * ch;
            final int left = 2 * ch;
            final int c = 16 * (ch * 4);
            tmp[c] += (C1 * topDerr[top] + C2 * leftDerr[left]) >> (DSHIFT - DSCALE);
            final int err0 = quantizeSingle(tmp, c, mtx);
            tmp[c + 16] += (C1 * topDerr[top + 1] + C2 * err0) >> (DSHIFT - DSCALE);
            final int err1 = quantizeSingle(tmp, c + 16, mtx);
            tmp[c + 32] += (C1 * err0 + C2 * leftDerr[left + 1]) >> (DSHIFT - DSCALE);
            final int err2 = quantizeSingle(tmp, c + 32, mtx);
            tmp[c + 48] += (C1 * err1 + C2 * err2) >> (DSHIFT - DSCALE);
            final int err3 = quantizeSingle(tmp, c + 48, mtx);
            // error 'err' is bounded by mtx->q[0] which is 132 at max. Hence err >> DSCALE will fit in an int8_t type if
            // DSCALE>=1.
            assert Math.abs(err1) <= 127 && Math.abs(err2) <= 127 && Math.abs(err3) <= 127;
            derr[3 * ch] = (byte) err1;
            derr[3 * ch + 1] = (byte) err2;
            derr[3 * ch + 2] = (byte) err3;
        }
    }

    /**
     * @libwebp src/enc/quant_enc.c StoreDiffusionErrors
     */
    static void storeDiffusionErrors(Vp8EncIterator it, Vp8ModeScore rd) {
        final byte[] topDerr = it.topDerr();
        final byte[] leftDerr = it.leftDerr();
        final byte[] derr = rd.derr();
        for (int ch = 0; ch <= 1; ++ch) {
            final int top = 4 * it.x() + 2 * ch;
            final int left = 2 * ch;
            leftDerr[left] = derr[3 * ch];  // restore err1
            leftDerr[left + 1] = (byte) (3 * derr[3 * ch + 2] >> 2);  //     ... 3/4th of err3
            topDerr[top] = derr[3 * ch + 1];  //     ... err2
            topDerr[top + 1] = (byte) (derr[3 * ch + 2] - leftDerr[left + 1]);  //     ... 1/4th of err3.
        }
    }

    /**
     * Reconstructs the U/V blocks at {@code yuvOut} and stores the levels in {@code rd}.
     *
     * @return the non-zero bits
     * @libwebp src/enc/quant_enc.c ReconstructUV
     */
    static int reconstructUv(Vp8EncIterator it, Vp8ModeScore rd, int yuvOut, int mode) {
        final Vp8Encoder enc = it.enc();
        final byte[] mem = it.yuvMem();
        final int ref = it.yuvP() + VP8_UV_MODE_OFFSETS[mode];
        final int src = it.yuvIn() + U_OFF_ENC;
        final Vp8SegmentInfo dqm = enc.dqm(it.mbSegment());
        final short[] uvLevels = rd.uvLevels();
        int nz = 0;
        final short[] tmp = new short[8 * 16];
        for (int n = 0; n < 8; n += 2) {
            Transforms.fTransform2(mem, src + VP8_SCAN_UV[n], mem, ref + VP8_SCAN_UV[n], tmp, 16 * n);
        }
        if (it.topDerr() != null) {
            correctDcValues(it, dqm.uv(), tmp, rd);
        }
        if (DO_TRELLIS_UV && it.doTrellis()) {
            final int[] topNz = it.topNz();
            final int[] leftNz = it.leftNz();
            for (int ch = 0, n = 0; ch <= 2; ch += 2) {
                for (int y = 0; y < 2; ++y) {
                    for (int x = 0; x < 2; ++x, ++n) {
                        final int ctx = topNz[4 + ch + x] + leftNz[4 + ch + y];
                        final int nonZero = enc.trellis().trellisQuantizeBlock(enc, tmp, 16 * n, uvLevels, 16 * n, ctx, TYPE_CHROMA_A, dqm.uv(),
                                dqm.lambdaTrellisUv()) ? 1 : 0;
                        topNz[4 + ch + x] = nonZero;
                        leftNz[4 + ch + y] = nonZero;
                        nz |= nonZero << n;
                    }
                }
            }
        } else {
            for (int n = 0; n < 8; n += 2) {
                nz |= QuantizeDsp.quantize2Blocks(tmp, 16 * n, uvLevels, 16 * n, dqm.uv()) << n;
            }
        }
        for (int n = 0; n < 8; n += 2) {
            Transforms.iTransform(mem, ref + scanUv(n), tmp, 16 * n, mem, yuvOut + scanUv(n), true);
        }
        return nz << 16;
    }
}
