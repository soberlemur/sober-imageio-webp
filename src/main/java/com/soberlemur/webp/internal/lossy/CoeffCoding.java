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
 * Ported from libwebp src/enc/frame_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy;

import com.soberlemur.webp.internal.bits.Vp8BitWriter;

import static com.soberlemur.webp.internal.lossy.Costs.encBand;

/**
 * Coefficient coding of a macroblock's residuals: written to a partition, recorded as statistics, or recorded as
 * tokens.
 */
final class CoeffCoding {

    // Tables for level coding
    private static final int[] VP8_CAT3 = { 173, 148, 140 };
    private static final int[] VP8_CAT4 = { 176, 155, 140, 135 };
    private static final int[] VP8_CAT5 = { 180, 157, 141, 134, 130 };
    private static final int[] VP8_CAT6 = { 254, 254, 243, 230, 196, 177, 153, 140, 133, 130, 129 };

    private CoeffCoding() {
        // static functions only
    }

    /**
     * @return the probability of extra bit {@code i} of the level category {@code category}, in [3, 6]
     * @libwebp src/enc/frame_enc.c VP8Cat3
     * @libwebp src/enc/frame_enc.c VP8Cat4
     * @libwebp src/enc/frame_enc.c VP8Cat5
     * @libwebp src/enc/frame_enc.c VP8Cat6
     */
    static int catProba(int category, int i) {
        final int proba;
        if (category == 3) {
            proba = VP8_CAT3[i];
        } else if (category == 4) {
            proba = VP8_CAT4[i];
        } else {
            proba = (category == 5) ? VP8_CAT5[i] : VP8_CAT6[i];
        }
        return proba;
    }

    private static int bit(boolean value) {
        return value ? 1 : 0;
    }

    /**
     * @return 1 if the residual has a non-zero coefficient
     * @libwebp src/enc/frame_enc.c PutCoeffs
     */
    private static int putCoeffs(Vp8BitWriter bw, int ctx, Vp8Residual res) {
        final short[] coeffs = res.coeffs();
        final int coeffsIndex = res.coeffsIndex();
        final int[] prob = res.prob();
        int n = res.first();
        // should be prob[VP8EncBands[n]], but it's equivalent for n=0 or 1
        int p = res.probIndex(n, ctx);
        final int nonZero = bw.putBit(bit(res.last() >= 0), prob[p]);
        boolean eob = nonZero == 0;
        while (n < 16 && !eob) {
            final int c = coeffs[coeffsIndex + n++];
            final boolean sign = c < 0;
            final int v = sign ? -c : c;
            if (bw.putBit(bit(v != 0), prob[p + 1]) == 0) {
                p = res.probIndex(encBand(n), 0);
            } else {
                if (bw.putBit(bit(v > 1), prob[p + 2]) == 0) {
                    p = res.probIndex(encBand(n), 1);
                } else {
                    putLevel(bw, v, prob, p);
                    p = res.probIndex(encBand(n), 2);
                }
                bw.putBitUniform(bit(sign));
                eob = n == 16 || bw.putBit(bit(n <= res.last()), prob[p]) == 0;  // EOB
            }
        }
        return nonZero;
    }

    /**
     * The bits of a level {@code v > 1}, with the probabilities of the context at {@code prob[p]}.
     *
     * @libwebp src/enc/frame_enc.c part of PutCoeffs
     */
    private static void putLevel(Vp8BitWriter bw, int v, int[] prob, int p) {
        if (bw.putBit(bit(v > 4), prob[p + 3]) == 0) {
            if (bw.putBit(bit(v != 2), prob[p + 4]) != 0) {
                bw.putBit(bit(v == 4), prob[p + 5]);
            }
        } else if (bw.putBit(bit(v > 10), prob[p + 6]) == 0) {
            if (bw.putBit(bit(v > 6), prob[p + 7]) == 0) {
                bw.putBit(bit(v == 6), 159);
            } else {
                bw.putBit(bit(v >= 9), 165);
                bw.putBit(bit((v & 1) == 0), 145);
            }
        } else {
            putCategory(bw, v, prob, p);
        }
    }

    /**
     * The category and extra bits of a level {@code v > 10}.
     *
     * @libwebp src/enc/frame_enc.c part of PutCoeffs
     */
    private static void putCategory(Vp8BitWriter bw, int v, int[] prob, int p) {
        final int mask;
        final int category;
        final int extra;
        if (v < 3 + (8 << 1)) {  // VP8Cat3  (3b)
            bw.putBit(0, prob[p + 8]);
            bw.putBit(0, prob[p + 9]);
            extra = v - (3 + (8 << 0));
            mask = 1 << 2;
            category = 3;
        } else if (v < 3 + (8 << 2)) {  // VP8Cat4  (4b)
            bw.putBit(0, prob[p + 8]);
            bw.putBit(1, prob[p + 9]);
            extra = v - (3 + (8 << 1));
            mask = 1 << 3;
            category = 4;
        } else {
            bw.putBit(1, prob[p + 8]);
            if (v < 3 + (8 << 3)) {  // VP8Cat5  (5b)
                bw.putBit(0, prob[p + 10]);
                extra = v - (3 + (8 << 2));
                mask = 1 << 4;
                category = 5;
            } else {  // VP8Cat6 (11b)
                bw.putBit(1, prob[p + 10]);
                extra = v - (3 + (8 << 3));
                mask = 1 << 10;
                category = 6;
            }
        }
        int t = 0;
        for (int m = mask; m != 0; m >>= 1) {
            bw.putBit(bit((extra & m) != 0), catProba(category, t++));
        }
    }

    /**
     * Writes the residuals of the macroblock to {@code bw}.
     *
     * @libwebp src/enc/frame_enc.c CodeResiduals
     */
    static void codeResiduals(Vp8BitWriter bw, Vp8EncIterator it, Vp8ModeScore rd) {
        final Vp8Residual res = new Vp8Residual();
        final Vp8EncProba proba = it.enc().proba();
        final int[] topNz = it.topNz();
        final int[] leftNz = it.leftNz();
        final int i16 = (it.mbType() == 1) ? 1 : 0;
        final int segment = it.mbSegment();

        it.nzToBytes();

        final long pos1 = bw.bitPosition();
        if (i16 != 0) {
            res.init(0, 1, proba);
            res.setCoeffs(rd.yDcLevels(), 0);
            final int nz = putCoeffs(bw, topNz[8] + leftNz[8], res);
            topNz[8] = nz;
            leftNz[8] = nz;
            res.init(1, 0, proba);
        } else {
            res.init(0, 3, proba);
        }

        // luma-AC
        for (int y = 0; y < 4; ++y) {
            for (int x = 0; x < 4; ++x) {
                final int ctx = topNz[x] + leftNz[y];
                res.setCoeffs(rd.yAcLevels(), 16 * (x + y * 4));
                final int nz = putCoeffs(bw, ctx, res);
                topNz[x] = nz;
                leftNz[y] = nz;
            }
        }
        final long pos2 = bw.bitPosition();

        // U/V
        res.init(0, 2, proba);
        for (int ch = 0; ch <= 2; ch += 2) {
            for (int y = 0; y < 2; ++y) {
                for (int x = 0; x < 2; ++x) {
                    final int ctx = topNz[4 + ch + x] + leftNz[4 + ch + y];
                    res.setCoeffs(rd.uvLevels(), 16 * (ch * 2 + x + y * 2));
                    final int nz = putCoeffs(bw, ctx, res);
                    topNz[4 + ch + x] = nz;
                    leftNz[4 + ch + y] = nz;
                }
            }
        }
        final long pos3 = bw.bitPosition();
        it.lumaBits(pos2 - pos1);
        it.uvBits(pos3 - pos2);
        it.bitCount()[3 * segment + i16] += it.lumaBits();
        it.bitCount()[3 * segment + 2] += it.uvBits();
        it.bytesToNz();
    }

    /**
     * Same as CodeResiduals, but doesn't actually write anything. Instead, it just records the event distribution.
     *
     * @libwebp src/enc/frame_enc.c RecordResiduals
     */
    static void recordResiduals(Vp8EncIterator it, Vp8ModeScore rd) {
        final Vp8Residual res = new Vp8Residual();
        final Vp8EncProba proba = it.enc().proba();
        final int[] topNz = it.topNz();
        final int[] leftNz = it.leftNz();

        it.nzToBytes();

        if (it.mbType() == 1) {  // i16x16
            res.init(0, 1, proba);
            res.setCoeffs(rd.yDcLevels(), 0);
            final int nz = res.recordCoeffs(topNz[8] + leftNz[8]);
            topNz[8] = nz;
            leftNz[8] = nz;
            res.init(1, 0, proba);
        } else {
            res.init(0, 3, proba);
        }

        // luma-AC
        for (int y = 0; y < 4; ++y) {
            for (int x = 0; x < 4; ++x) {
                final int ctx = topNz[x] + leftNz[y];
                res.setCoeffs(rd.yAcLevels(), 16 * (x + y * 4));
                final int nz = res.recordCoeffs(ctx);
                topNz[x] = nz;
                leftNz[y] = nz;
            }
        }

        // U/V
        res.init(0, 2, proba);
        for (int ch = 0; ch <= 2; ch += 2) {
            for (int y = 0; y < 2; ++y) {
                for (int x = 0; x < 2; ++x) {
                    final int ctx = topNz[4 + ch + x] + leftNz[4 + ch + y];
                    res.setCoeffs(rd.uvLevels(), 16 * (ch * 2 + x + y * 2));
                    final int nz = res.recordCoeffs(ctx);
                    topNz[4 + ch + x] = nz;
                    leftNz[4 + ch + y] = nz;
                }
            }
        }

        it.bytesToNz();
    }

    /**
     * Records the residuals of the macroblock as tokens.
     *
     * @libwebp src/enc/frame_enc.c RecordTokens
     */
    static void recordTokens(Vp8EncIterator it, Vp8ModeScore rd, TokenBuffer tokens) {
        final Vp8Residual res = new Vp8Residual();
        final Vp8EncProba proba = it.enc().proba();
        final int[] topNz = it.topNz();
        final int[] leftNz = it.leftNz();

        it.nzToBytes();
        if (it.mbType() == 1) {  // i16x16
            final int ctx = topNz[8] + leftNz[8];
            res.init(0, 1, proba);
            res.setCoeffs(rd.yDcLevels(), 0);
            final int nz = tokens.recordCoeffTokens(ctx, res) ? 1 : 0;
            topNz[8] = nz;
            leftNz[8] = nz;
            res.init(1, 0, proba);
        } else {
            res.init(0, 3, proba);
        }

        // luma-AC
        for (int y = 0; y < 4; ++y) {
            for (int x = 0; x < 4; ++x) {
                final int ctx = topNz[x] + leftNz[y];
                res.setCoeffs(rd.yAcLevels(), 16 * (x + y * 4));
                final int nz = tokens.recordCoeffTokens(ctx, res) ? 1 : 0;
                topNz[x] = nz;
                leftNz[y] = nz;
            }
        }

        // U/V
        res.init(0, 2, proba);
        for (int ch = 0; ch <= 2; ch += 2) {
            for (int y = 0; y < 2; ++y) {
                for (int x = 0; x < 2; ++x) {
                    final int ctx = topNz[4 + ch + x] + leftNz[4 + ch + y];
                    res.setCoeffs(rd.uvLevels(), 16 * (ch * 2 + x + y * 2));
                    final int nz = tokens.recordCoeffTokens(ctx, res) ? 1 : 0;
                    topNz[4 + ch + x] = nz;
                    leftNz[4 + ch + y] = nz;
                }
            }
        }
        it.bytesToNz();
    }
}
