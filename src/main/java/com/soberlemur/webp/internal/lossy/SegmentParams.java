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

import com.soberlemur.webp.FilterType;
import com.soberlemur.webp.internal.lossy.dsp.Vp8Matrix;

import static com.soberlemur.webp.internal.lossy.Vp8Constants.NUM_MB_SEGMENTS;
import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.QFIX;
import static com.soberlemur.webp.internal.lossy.Vp8Constants.bias;

/**
 * Segment quantizers, quantization matrices, lambdas and filter strengths for a quality.
 */
final class SegmentParams {

    private static final int MID_ALPHA = 64;  // neutral value for susceptibility
    private static final int MIN_ALPHA = 30;  // lowest usable value for susceptibility
    private static final int MAX_ALPHA = 100;  // higher meaningful value for susceptibility

    // Scaling constant between the sns value and the QP power-law modulation. Must be strictly less than 1.
    private static final double SNS_TO_DQ = 0.9;

    // Sharpening by (slightly) raising the hi-frequency coeffs. Hack-ish but helpful for mid-bitrate range. Use with
    // care.
    private static final int SHARPEN_BITS = 11;  // number of descaling bits for sharpening bias

    // Very small filter-strength values have close to no visual effect. So we can save a little decoding-CPU by
    // turning filtering off for these.
    private static final int FSTRENGTH_CUTOFF = 2;

    // Note: if you change the values below, remember that the max range allowed by the syntax for DQ_UV is [-16,16].
    private static final int MAX_DQ_UV = 6;
    private static final int MIN_DQ_UV = -4;

    private static final int[] K_DC_TABLE = { //
            4, 5, 6, 7, 8, 9, 10, 10, 11, 12, 13, 14, 15, 16, 17, 17, 18, 19, 20, 20, 21, 21, 22, 22, 23, 23, 24, 25, 25, 26, 27, 28, 29, 30, 31, 32, //
            33, 34, 35, 36, 37, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 46, 47, 48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64, //
            65, 66, 67, 68, 69, 70, 71, 72, 73, 74, 75, 76, 76, 77, 78, 79, 80, 81, 82, 83, 84, 85, 86, 87, 88, 89, 91, 93, 95, 96, 98, 100, 101, //
            102, 104, 106, 108, 110, 112, 114, 116, 118, 122, 124, 126, 128, 130, 132, 134, 136, 138, 140, 143, 145, 148, 151, 154, 157 };
    private static final int[] K_AC_TABLE = { //
            4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, //
            40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53, 54, 55, 56, 57, 58, 60, 62, 64, 66, 68, 70, 72, 74, 76, 78, 80, 82, 84, 86, 88, //
            90, 92, 94, 96, 98, 100, 102, 104, 106, 108, 110, 112, 114, 116, 119, 122, 125, 128, 131, 134, 137, 140, 143, 146, 149, 152, 155, 158, //
            161, 164, 167, 170, 173, 177, 181, 185, 189, 193, 197, 201, 205, 209, 213, 217, 221, 225, 229, 234, 239, 245, 249, 254, 259, 264, 269, //
            274, 279, 284 };
    private static final int[] K_AC_TABLE2 = { //
            8, 8, 9, 10, 12, 13, 15, 17, 18, 20, 21, 23, 24, 26, 27, 29, 31, 32, 34, 35, 37, 38, 40, 41, 43, 44, 46, 48, 49, 51, 52, 54, 55, 57, 58, //
            60, 62, 63, 65, 66, 68, 69, 71, 72, 74, 75, 77, 79, 80, 82, 83, 85, 86, 88, 89, 93, 96, 99, 102, 105, 108, 111, 114, 117, 120, 124, 127, //
            130, 133, 136, 139, 142, 145, 148, 151, 155, 158, 161, 164, 167, 170, 173, 176, 179, 184, 189, 193, 198, 203, 207, 212, 217, 221, 226, //
            230, 235, 240, 244, 249, 254, 258, 263, 268, 274, 280, 286, 292, 299, 305, 311, 317, 323, 330, 336, 342, 348, 354, 362, 370, 379, 385, //
            393, 401, 409, 416, 424, 432, 440 };

    // [luma-ac,luma-dc,chroma][dc,ac]
    private static final int[][] K_BIAS_MATRICES = { { 96, 110 }, { 96, 108 }, { 110, 115 } };

    private static final int[] K_FREQ_SHARPENING = { 0, 30, 60, 90, 30, 60, 90, 90, 60, 90, 90, 90, 90, 90, 90, 90 };

    private SegmentParams() {
        // static functions only
    }

    /**
     * @libwebp src/enc/quant_enc.c clip
     */
    private static int clip(int v, int m, int max) {
        final int clipped;
        if (v < m) {
            clipped = m;
        } else {
            clipped = Math.min(v, max);
        }
        return clipped;
    }

    /**
     * Initialize quantization parameters in VP8Matrix.
     *
     * @return the average quantizer
     * @libwebp src/enc/quant_enc.c ExpandMatrix
     */
    private static int expandMatrix(Vp8Matrix m, int type) {
        final int[] q = m.q();
        final int[] iq = m.iq();
        final int[] mBias = m.bias();
        final int[] zthresh = m.zthresh();
        for (int i = 0; i < 2; ++i) {
            final int isAcCoeff = (i > 0) ? 1 : 0;
            final int b = K_BIAS_MATRICES[type][isAcCoeff];
            iq[i] = (1 << QFIX) / q[i];
            mBias[i] = bias(b);
            // zthresh is the exact value such that QUANTDIV(coeff, iQ, B) is:
            //   * zero if coeff <= zthresh
            //   * non-zero if coeff > zthresh
            zthresh[i] = ((1 << QFIX) - 1 - mBias[i]) / iq[i];
        }
        for (int i = 2; i < 16; ++i) {
            q[i] = q[1];
            iq[i] = iq[1];
            mBias[i] = mBias[1];
            zthresh[i] = zthresh[1];
        }
        int sum = 0;
        for (int i = 0; i < 16; ++i) {
            if (type == 0) {  // we only use sharpening for AC luma coeffs
                m.sharpen()[i] = (K_FREQ_SHARPENING[i] * q[i]) >> SHARPEN_BITS;
            } else {
                m.sharpen()[i] = 0;
            }
            sum += q[i];
        }
        return (sum + 8) >> 4;
    }

    /**
     * @libwebp src/enc/quant_enc.c CheckLambdaValue
     */
    private static int checkLambdaValue(int v) {
        return Math.max(v, 1);
    }

    /**
     * @libwebp src/enc/quant_enc.c SetupMatrices
     */
    private static void setupMatrices(Vp8Encoder enc) {
        final int tlambdaScale = (enc.method() >= 4) ? enc.config().snsStrength() : 0;
        final int numSegments = enc.numSegments();
        for (int i = 0; i < numSegments; ++i) {
            final Vp8SegmentInfo m = enc.dqm(i);
            final int q = m.quant();
            m.y1().q()[0] = K_DC_TABLE[clip(q + enc.dqY1Dc(), 0, 127)];
            m.y1().q()[1] = K_AC_TABLE[clip(q, 0, 127)];

            m.y2().q()[0] = K_DC_TABLE[clip(q + enc.dqY2Dc(), 0, 127)] * 2;
            m.y2().q()[1] = K_AC_TABLE2[clip(q + enc.dqY2Ac(), 0, 127)];

            m.uv().q()[0] = K_DC_TABLE[clip(q + enc.dqUvDc(), 0, 117)];
            m.uv().q()[1] = K_AC_TABLE[clip(q + enc.dqUvAc(), 0, 127)];

            final int qI4 = expandMatrix(m.y1(), 0);
            final int qI16 = expandMatrix(m.y2(), 1);
            final int qUv = expandMatrix(m.uv(), 2);

            // none of these constants should be < 1
            m.lambdaI4(checkLambdaValue((3 * qI4 * qI4) >> 7));
            m.lambdaI16(checkLambdaValue(3 * qI16 * qI16));
            m.lambdaUv(checkLambdaValue((3 * qUv * qUv) >> 6));
            m.lambdaMode(checkLambdaValue((1 * qI4 * qI4) >> 7));
            m.lambdaTrellisI4(checkLambdaValue((7 * qI4 * qI4) >> 3));
            m.lambdaTrellisI16(checkLambdaValue((qI16 * qI16) >> 2));
            m.lambdaTrellisUv(checkLambdaValue((qUv * qUv) << 1));
            m.tlambda(checkLambdaValue((tlambdaScale * qI4) >> 5));

            m.minDisto(20 * m.y1().q()[0]);  // quantization-aware min disto
            m.maxEdge(0);

            m.i4Penalty(1000 * qI4 * qI4);
        }
    }

    /**
     * Initialize filtering parameters.
     *
     * @libwebp src/enc/quant_enc.c SetupFilterStrength
     */
    private static void setupFilterStrength(Vp8Encoder enc) {
        // level0 is in [0..500]. Using '-f 50' as filter_strength is mid-filtering.
        final int level0 = 5 * enc.config().filterStrength();
        for (int i = 0; i < NUM_MB_SEGMENTS; ++i) {
            final Vp8SegmentInfo m = enc.dqm(i);
            // We focus on the quantization of AC coeffs.
            final int qstep = K_AC_TABLE[clip(m.quant(), 0, 127)] >> 2;
            final int baseStrength = FilterStrength.filterStrengthFromDelta(enc.filterSharpness(), qstep);
            // Segments with lower complexity ('beta') will be less filtered.
            final int f = baseStrength * level0 / (256 + m.beta());
            m.fstrength((f < FSTRENGTH_CUTOFF) ? 0 : Math.min(f, 63));
        }
        // We record the initial strength (mainly for the case of 1-segment only).
        enc.filterLevel(enc.dqm(0).fstrength());
        enc.filterSimple(enc.config().filterType() == FilterType.SIMPLE);
        enc.filterSharpness(enc.config().filterSharpness());
    }

    /**
     * We want to emulate jpeg-like behaviour where the expected "good" quality is around q=75. Internally, our "good"
     * middle is around c=50. So we map accordingly using linear piece-wise function.
     *
     * @libwebp src/enc/quant_enc.c QualityToCompression
     */
    private static double qualityToCompression(double c) {
        final double linearC = (c < 0.75) ? c * (2. / 3.) : 2. * c - 1.;
        // The file size roughly scales as pow(quantizer, 3.). Actually, the exponent is somewhere between 2.8 and 3.2,
        // but we're mostly interested in the mid-quant range. So we scale the compressibility inversely to this
        // power-law: quant ~= compression ^ 1/3. This law holds well for low quant. Finer modeling for high-quant
        // would make use of kAcTable[] more explicitly.
        return StrictMath.pow(linearC, 1 / 3.);
    }

    /**
     * We map the complexity 'alpha' and quality setting 'c' to a compression exponent empirically matched to the
     * compression curve of libjpeg6b. On average, the WebP output size will be roughly similar to that of a JPEG file
     * compressed with same quality factor.
     *
     * @libwebp src/enc/quant_enc.c QualityToJPEGCompression
     */
    private static double qualityToJpegCompression(double c, double alpha) {
        final double amin = 0.30;
        final double amax = 0.85;
        final double expMin = 0.4;
        final double expMax = 0.9;
        final double slope = (expMin - expMax) / (amax - amin);
        // Linearly interpolate 'expn' from exp_min to exp_max in the [amin, amax] range.
        final double expn;
        if (alpha > amax) {
            expn = expMin;
        } else {
            expn = (alpha < amin) ? expMax : expMax + slope * (alpha - amin);
        }
        return StrictMath.pow(c, expn);
    }

    /**
     * @libwebp src/enc/quant_enc.c SegmentsAreEquivalent
     */
    private static boolean segmentsAreEquivalent(Vp8SegmentInfo s1, Vp8SegmentInfo s2) {
        return (s1.quant() == s2.quant()) && (s1.fstrength() == s2.fstrength());
    }

    /**
     * @libwebp src/enc/quant_enc.c SimplifySegments
     */
    private static void simplifySegments(Vp8Encoder enc) {
        final int[] map = { 0, 1, 2, 3 };
        final int numSegments = Math.min(enc.numSegments(), NUM_MB_SEGMENTS);
        int numFinalSegments = 1;
        for (int s1 = 1; s1 < numSegments; ++s1) {  // find similar segments
            final Vp8SegmentInfo segment1 = enc.dqm(s1);
            boolean found = false;
            int s2 = 0;
            // check if we already have similar segment
            while (s2 < numFinalSegments && !found) {
                found = segmentsAreEquivalent(segment1, enc.dqm(s2));
                if (!found) {
                    ++s2;
                }
            }
            map[s1] = s2;
            if (!found) {
                if (numFinalSegments != s1) {
                    enc.dqm(numFinalSegments).copyFrom(enc.dqm(s1));
                }
                ++numFinalSegments;
            }
        }
        if (numFinalSegments < numSegments) {  // Remap
            final byte[] segments = enc.mbSegment();
            int i = enc.mbW() * enc.mbH();
            while (i-- > 0) {
                segments[i] = (byte) map[segments[i]];
            }
            enc.numSegments(numFinalSegments);
            // Replicate the trailing segment infos (it's mostly cosmetics)
            for (i = numFinalSegments; i < numSegments; ++i) {
                enc.dqm(i).copyFrom(enc.dqm(numFinalSegments - 1));
            }
        }
    }

    /**
     * Sets up segment's quantization values, base_quant and filter strengths.
     *
     * @libwebp src/enc/quant_enc.c VP8SetSegmentParams
     */
    static void setSegmentParams(Vp8Encoder enc, float quality) {
        final int numSegments = enc.numSegments();
        final double amp = SNS_TO_DQ * enc.config().snsStrength() / 100. / 128.;
        final double q = quality / 100.;
        final double cBase = enc.config().emulateJpegSize() ? qualityToJpegCompression(q, enc.alpha() / 255.) : qualityToCompression(q);
        for (int i = 0; i < numSegments; ++i) {
            // We modulate the base coefficient to accommodate for the quantization susceptibility and allow denser
            // segments to be quantized more.
            final double expn = 1. - amp * enc.dqm(i).alpha();
            final double c = StrictMath.pow(cBase, expn);
            final int segmentQ = (int) (127. * (1. - c));
            assert expn > 0.;
            enc.dqm(i).quant(clip(segmentQ, 0, 127));
        }

        // purely indicative in the bitstream (except for the 1-segment case)
        enc.baseQuant(enc.dqm(0).quant());

        // fill-in values for the unused segments (required by the syntax)
        for (int i = numSegments; i < NUM_MB_SEGMENTS; ++i) {
            enc.dqm(i).quant(enc.baseQuant());
        }

        // uv_alpha is normally spread around ~60. The useful range is typically ~30 (quite bad) to ~100 (ok to
        // decimate UV more). We map it to the safe maximal range of MAX/MIN_DQ_UV for dq_uv.
        int dqUvAc = (enc.uvAlpha() - MID_ALPHA) * (MAX_DQ_UV - MIN_DQ_UV) / (MAX_ALPHA - MIN_ALPHA);
        // we rescale by the user-defined strength of adaptation
        dqUvAc = dqUvAc * enc.config().snsStrength() / 100;
        // and make it safe.
        dqUvAc = clip(dqUvAc, MIN_DQ_UV, MAX_DQ_UV);
        // We also boost the dc-uv-quant a little, based on sns-strength, since U/V channels are quite more reactive to
        // high quants (flat DC-blocks tend to appear, and are unpleasant).
        int dqUvDc = -4 * enc.config().snsStrength() / 100;
        dqUvDc = clip(dqUvDc, -15, 15);  // 4bit-signed max allowed

        enc.dq(0, 0, 0, dqUvDc, dqUvAc);  // TODO(skal): dq-lum

        setupFilterStrength(enc);  // initialize segments' filtering, eventually

        if (numSegments > 1) {
            simplifySegments(enc);
        }

        setupMatrices(enc);  // finalize quantization matrices
    }
}
