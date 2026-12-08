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
 * Ported from libwebp src/dsp/enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy.dsp;

import java.util.Arrays;

import static com.soberlemur.webp.internal.lossy.dsp.DspConstants.BPS;

/**
 * The ten luma 4x4 prediction modes, called by {@link IntraPredictions#encPredLuma4}. Left samples are top[-5 .. -2],
 * top_left is top[-1], top are located at top[0..3], and top right is top[4..7]; {@code top[k]} is read at
 * {@code topOff + k}. The C locals {@code X}, {@code I}, {@code A}, ... are {@code x}, {@code i}, {@code a}, ...; a
 * chained assignment such as {@code DST(0, 2) = DST(1, 3) = AVG3(I, J, K)} stores a local named after its arguments
 * ({@code ijk}) twice.
 */
final class Intra4Predictions {

    private Intra4Predictions() {
        // static kernels only
    }

    /**
     * The {@code AVG3} macro.
     */
    private static int avg3(int a, int b, int c) {
        return ((a + 2 * b + c + 2) >> 2) & 0xff;
    }

    /**
     * The {@code AVG2} macro.
     */
    private static int avg2(int a, int b) {
        return (a + b + 1) >> 1;
    }

    /**
     * The {@code DST(x, y) = v} macro assignment.
     */
    private static void dst(byte[] dst, int dstOff, int x, int y, int v) {
        dst[dstOff + x + y * BPS] = (byte) v;
    }

    private static int at(byte[] top, int topOff, int k) {
        return top[topOff + k] & 0xff;
    }

    /**
     * vertical
     *
     * @libwebp src/dsp/enc.c VE4
     */
    static void ve4(byte[] dst, int dstOff, byte[] top, int topOff) {
        final byte[] vals = {
                (byte) avg3(at(top, topOff, -1), at(top, topOff, 0), at(top, topOff, 1)),
                (byte) avg3(at(top, topOff, 0), at(top, topOff, 1), at(top, topOff, 2)),
                (byte) avg3(at(top, topOff, 1), at(top, topOff, 2), at(top, topOff, 3)),
                (byte) avg3(at(top, topOff, 2), at(top, topOff, 3), at(top, topOff, 4)),
        };
        for (int i = 0; i < 4; ++i) {
            System.arraycopy(vals, 0, dst, dstOff + i * BPS, 4);
        }
    }

    /**
     * horizontal
     *
     * @libwebp src/dsp/enc.c HE4
     */
    static void he4(byte[] dst, int dstOff, byte[] top, int topOff) {
        final int x = at(top, topOff, -1);
        final int i = at(top, topOff, -2);
        final int j = at(top, topOff, -3);
        final int k = at(top, topOff, -4);
        final int l = at(top, topOff, -5);
        // WebPUint32ToMem(dst + y * BPS, 0x01010101U * v) writes v to the four bytes of the row
        Arrays.fill(dst, dstOff + 0 * BPS, dstOff + 0 * BPS + 4, (byte) avg3(x, i, j));
        Arrays.fill(dst, dstOff + 1 * BPS, dstOff + 1 * BPS + 4, (byte) avg3(i, j, k));
        Arrays.fill(dst, dstOff + 2 * BPS, dstOff + 2 * BPS + 4, (byte) avg3(j, k, l));
        Arrays.fill(dst, dstOff + 3 * BPS, dstOff + 3 * BPS + 4, (byte) avg3(k, l, l));
    }

    /**
     * @libwebp src/dsp/enc.c DC4
     */
    static void dc4(byte[] dst, int dstOff, byte[] top, int topOff) {
        int dc = 4;
        for (int i = 0; i < 4; ++i) {
            dc += at(top, topOff, i) + at(top, topOff, -5 + i);
        }
        IntraPredictions.fill(dst, dstOff, dc >> 3, 4);
    }

    /**
     * @libwebp src/dsp/enc.c RD4
     */
    static void rd4(byte[] dst, int dstOff, byte[] top, int topOff) {
        final int x = at(top, topOff, -1);
        final int i = at(top, topOff, -2);
        final int j = at(top, topOff, -3);
        final int k = at(top, topOff, -4);
        final int l = at(top, topOff, -5);
        final int a = at(top, topOff, 0);
        final int b = at(top, topOff, 1);
        final int c = at(top, topOff, 2);
        final int d = at(top, topOff, 3);
        dst(dst, dstOff, 0, 3, avg3(j, k, l));
        final int ijk = avg3(i, j, k);
        dst(dst, dstOff, 0, 2, ijk);
        dst(dst, dstOff, 1, 3, ijk);
        final int xij = avg3(x, i, j);
        dst(dst, dstOff, 0, 1, xij);
        dst(dst, dstOff, 1, 2, xij);
        dst(dst, dstOff, 2, 3, xij);
        final int axi = avg3(a, x, i);
        dst(dst, dstOff, 0, 0, axi);
        dst(dst, dstOff, 1, 1, axi);
        dst(dst, dstOff, 2, 2, axi);
        dst(dst, dstOff, 3, 3, axi);
        final int bax = avg3(b, a, x);
        dst(dst, dstOff, 1, 0, bax);
        dst(dst, dstOff, 2, 1, bax);
        dst(dst, dstOff, 3, 2, bax);
        final int cba = avg3(c, b, a);
        dst(dst, dstOff, 2, 0, cba);
        dst(dst, dstOff, 3, 1, cba);
        dst(dst, dstOff, 3, 0, avg3(d, c, b));
    }

    /**
     * @libwebp src/dsp/enc.c LD4
     */
    static void ld4(byte[] dst, int dstOff, byte[] top, int topOff) {
        final int a = at(top, topOff, 0);
        final int b = at(top, topOff, 1);
        final int c = at(top, topOff, 2);
        final int d = at(top, topOff, 3);
        final int e = at(top, topOff, 4);
        final int f = at(top, topOff, 5);
        final int g = at(top, topOff, 6);
        final int h = at(top, topOff, 7);
        dst(dst, dstOff, 0, 0, avg3(a, b, c));
        final int bcd = avg3(b, c, d);
        dst(dst, dstOff, 1, 0, bcd);
        dst(dst, dstOff, 0, 1, bcd);
        final int cde = avg3(c, d, e);
        dst(dst, dstOff, 2, 0, cde);
        dst(dst, dstOff, 1, 1, cde);
        dst(dst, dstOff, 0, 2, cde);
        final int def = avg3(d, e, f);
        dst(dst, dstOff, 3, 0, def);
        dst(dst, dstOff, 2, 1, def);
        dst(dst, dstOff, 1, 2, def);
        dst(dst, dstOff, 0, 3, def);
        final int efg = avg3(e, f, g);
        dst(dst, dstOff, 3, 1, efg);
        dst(dst, dstOff, 2, 2, efg);
        dst(dst, dstOff, 1, 3, efg);
        final int fgh = avg3(f, g, h);
        dst(dst, dstOff, 3, 2, fgh);
        dst(dst, dstOff, 2, 3, fgh);
        dst(dst, dstOff, 3, 3, avg3(g, h, h));
    }

    /**
     * @libwebp src/dsp/enc.c VR4
     */
    static void vr4(byte[] dst, int dstOff, byte[] top, int topOff) {
        final int x = at(top, topOff, -1);
        final int i = at(top, topOff, -2);
        final int j = at(top, topOff, -3);
        final int k = at(top, topOff, -4);
        final int a = at(top, topOff, 0);
        final int b = at(top, topOff, 1);
        final int c = at(top, topOff, 2);
        final int d = at(top, topOff, 3);
        final int xa = avg2(x, a);
        dst(dst, dstOff, 0, 0, xa);
        dst(dst, dstOff, 1, 2, xa);
        final int ab = avg2(a, b);
        dst(dst, dstOff, 1, 0, ab);
        dst(dst, dstOff, 2, 2, ab);
        final int bc = avg2(b, c);
        dst(dst, dstOff, 2, 0, bc);
        dst(dst, dstOff, 3, 2, bc);
        dst(dst, dstOff, 3, 0, avg2(c, d));

        dst(dst, dstOff, 0, 3, avg3(k, j, i));
        dst(dst, dstOff, 0, 2, avg3(j, i, x));
        final int ixa = avg3(i, x, a);
        dst(dst, dstOff, 0, 1, ixa);
        dst(dst, dstOff, 1, 3, ixa);
        final int xab = avg3(x, a, b);
        dst(dst, dstOff, 1, 1, xab);
        dst(dst, dstOff, 2, 3, xab);
        final int abc = avg3(a, b, c);
        dst(dst, dstOff, 2, 1, abc);
        dst(dst, dstOff, 3, 3, abc);
        dst(dst, dstOff, 3, 1, avg3(b, c, d));
    }

    /**
     * @libwebp src/dsp/enc.c VL4
     */
    static void vl4(byte[] dst, int dstOff, byte[] top, int topOff) {
        final int a = at(top, topOff, 0);
        final int b = at(top, topOff, 1);
        final int c = at(top, topOff, 2);
        final int d = at(top, topOff, 3);
        final int e = at(top, topOff, 4);
        final int f = at(top, topOff, 5);
        final int g = at(top, topOff, 6);
        final int h = at(top, topOff, 7);
        dst(dst, dstOff, 0, 0, avg2(a, b));
        final int bc = avg2(b, c);
        dst(dst, dstOff, 1, 0, bc);
        dst(dst, dstOff, 0, 2, bc);
        final int cd = avg2(c, d);
        dst(dst, dstOff, 2, 0, cd);
        dst(dst, dstOff, 1, 2, cd);
        final int de = avg2(d, e);
        dst(dst, dstOff, 3, 0, de);
        dst(dst, dstOff, 2, 2, de);

        dst(dst, dstOff, 0, 1, avg3(a, b, c));
        final int bcd = avg3(b, c, d);
        dst(dst, dstOff, 1, 1, bcd);
        dst(dst, dstOff, 0, 3, bcd);
        final int cde = avg3(c, d, e);
        dst(dst, dstOff, 2, 1, cde);
        dst(dst, dstOff, 1, 3, cde);
        final int def = avg3(d, e, f);
        dst(dst, dstOff, 3, 1, def);
        dst(dst, dstOff, 2, 3, def);
        dst(dst, dstOff, 3, 2, avg3(e, f, g));
        dst(dst, dstOff, 3, 3, avg3(f, g, h));
    }

    /**
     * @libwebp src/dsp/enc.c HU4
     */
    static void hu4(byte[] dst, int dstOff, byte[] top, int topOff) {
        final int i = at(top, topOff, -2);
        final int j = at(top, topOff, -3);
        final int k = at(top, topOff, -4);
        final int l = at(top, topOff, -5);
        dst(dst, dstOff, 0, 0, avg2(i, j));
        final int jk = avg2(j, k);
        dst(dst, dstOff, 2, 0, jk);
        dst(dst, dstOff, 0, 1, jk);
        final int kl = avg2(k, l);
        dst(dst, dstOff, 2, 1, kl);
        dst(dst, dstOff, 0, 2, kl);
        dst(dst, dstOff, 1, 0, avg3(i, j, k));
        final int jkl = avg3(j, k, l);
        dst(dst, dstOff, 3, 0, jkl);
        dst(dst, dstOff, 1, 1, jkl);
        final int kll = avg3(k, l, l);
        dst(dst, dstOff, 3, 1, kll);
        dst(dst, dstOff, 1, 2, kll);
        dst(dst, dstOff, 3, 2, l);
        dst(dst, dstOff, 2, 2, l);
        dst(dst, dstOff, 0, 3, l);
        dst(dst, dstOff, 1, 3, l);
        dst(dst, dstOff, 2, 3, l);
        dst(dst, dstOff, 3, 3, l);
    }

    /**
     * @libwebp src/dsp/enc.c HD4
     */
    static void hd4(byte[] dst, int dstOff, byte[] top, int topOff) {
        final int x = at(top, topOff, -1);
        final int i = at(top, topOff, -2);
        final int j = at(top, topOff, -3);
        final int k = at(top, topOff, -4);
        final int l = at(top, topOff, -5);
        final int a = at(top, topOff, 0);
        final int b = at(top, topOff, 1);
        final int c = at(top, topOff, 2);

        final int ix = avg2(i, x);
        dst(dst, dstOff, 0, 0, ix);
        dst(dst, dstOff, 2, 1, ix);
        final int ji = avg2(j, i);
        dst(dst, dstOff, 0, 1, ji);
        dst(dst, dstOff, 2, 2, ji);
        final int kj = avg2(k, j);
        dst(dst, dstOff, 0, 2, kj);
        dst(dst, dstOff, 2, 3, kj);
        dst(dst, dstOff, 0, 3, avg2(l, k));

        dst(dst, dstOff, 3, 0, avg3(a, b, c));
        dst(dst, dstOff, 2, 0, avg3(x, a, b));
        final int ixa = avg3(i, x, a);
        dst(dst, dstOff, 1, 0, ixa);
        dst(dst, dstOff, 3, 1, ixa);
        final int jix = avg3(j, i, x);
        dst(dst, dstOff, 1, 1, jix);
        dst(dst, dstOff, 3, 2, jix);
        final int kji = avg3(k, j, i);
        dst(dst, dstOff, 1, 2, kji);
        dst(dst, dstOff, 3, 3, kji);
        dst(dst, dstOff, 1, 3, avg3(l, k, j));
    }

    /**
     * @libwebp src/dsp/enc.c TM4
     */
    static void tm4(byte[] dst, int dstOff, byte[] top, int topOff) {
        // clip and clipTable are offsets into the clip1[] table of InitTables()
        final int clip = 255 - at(top, topOff, -1);
        int dstPos = dstOff;
        for (int y = 0; y < 4; ++y) {
            final int clipTable = clip + at(top, topOff, -2 - y);
            for (int x = 0; x < 4; ++x) {
                dst[dstPos + x] = (byte) EncClipTables.clip1(clipTable + at(top, topOff, x));
            }
            dstPos += BPS;
        }
    }
}
