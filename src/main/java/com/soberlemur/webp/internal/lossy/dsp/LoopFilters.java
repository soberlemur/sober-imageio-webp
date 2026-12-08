/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2010 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/dsp/dec.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy.dsp;

import static com.soberlemur.webp.internal.lossy.dsp.DecClipTables.abs0;
import static com.soberlemur.webp.internal.lossy.dsp.DecClipTables.clip1;
import static com.soberlemur.webp.internal.lossy.dsp.DecClipTables.sclip1;
import static com.soberlemur.webp.internal.lossy.dsp.DecClipTables.sclip2;

/**
 * The in-loop filters of the decoder that the encoder runs to choose the filter strength ({@code autofilter}): the
 * simple filter (Paragraph 15.2) and the inner-edge variants of the complex filter (Paragraph 15.3). C's {@code p}
 * pointer is {@code (p, off)}; {@code step} is the distance between the samples across the edge.
 */
public final class LoopFilters {

    private LoopFilters() {
        // static kernels only
    }

    private static int at(byte[] p, int off) {
        return p[off] & 0xff;
    }

    /**
     * 4 pixels in, 2 pixels out
     *
     * @libwebp src/dsp/dec.c DoFilter2_C
     */
    private static void doFilter2(byte[] p, int off, int step) {
        final int p1 = at(p, off - 2 * step);
        final int p0 = at(p, off - step);
        final int q0 = at(p, off);
        final int q1 = at(p, off + step);
        final int a = 3 * (q0 - p0) + sclip1(p1 - q1);  // in [-893,892]
        final int a1 = sclip2((a + 4) >> 3);            // in [-16,15]
        final int a2 = sclip2((a + 3) >> 3);
        p[off - step] = (byte) clip1(p0 + a2);
        p[off] = (byte) clip1(q0 - a1);
    }

    /**
     * 4 pixels in, 4 pixels out
     *
     * @libwebp src/dsp/dec.c DoFilter4_C
     */
    private static void doFilter4(byte[] p, int off, int step) {
        final int p1 = at(p, off - 2 * step);
        final int p0 = at(p, off - step);
        final int q0 = at(p, off);
        final int q1 = at(p, off + step);
        final int a = 3 * (q0 - p0);
        final int a1 = sclip2((a + 4) >> 3);
        final int a2 = sclip2((a + 3) >> 3);
        final int a3 = (a1 + 1) >> 1;
        p[off - 2 * step] = (byte) clip1(p1 + a3);
        p[off - step] = (byte) clip1(p0 + a2);
        p[off] = (byte) clip1(q0 - a1);
        p[off + step] = (byte) clip1(q1 - a3);
    }

    /**
     * @libwebp src/dsp/dec.c Hev
     */
    private static boolean hev(byte[] p, int off, int step, int thresh) {
        final int p1 = at(p, off - 2 * step);
        final int p0 = at(p, off - step);
        final int q0 = at(p, off);
        final int q1 = at(p, off + step);
        return (abs0(p1 - p0) > thresh) || (abs0(q1 - q0) > thresh);
    }

    /**
     * @libwebp src/dsp/dec.c NeedsFilter_C
     */
    private static boolean needsFilter(byte[] p, int off, int step, int t) {
        final int p1 = at(p, off - 2 * step);
        final int p0 = at(p, off - step);
        final int q0 = at(p, off);
        final int q1 = at(p, off + step);
        return ((4 * abs0(p0 - q0) + abs0(p1 - q1)) <= t);
    }

    /**
     * C returns 0 early when the edge test fails; the conjunction evaluates the same tests in the same order.
     *
     * @libwebp src/dsp/dec.c NeedsFilter2_C
     */
    private static boolean needsFilter2(byte[] p, int off, int step, int t, int it) {
        final int p3 = at(p, off - 4 * step);
        final int p2 = at(p, off - 3 * step);
        final int p1 = at(p, off - 2 * step);
        final int p0 = at(p, off - step);
        final int q0 = at(p, off);
        final int q1 = at(p, off + step);
        final int q2 = at(p, off + 2 * step);
        final int q3 = at(p, off + 3 * step);
        return (4 * abs0(p0 - q0) + abs0(p1 - q1)) <= t
                && abs0(p3 - p2) <= it && abs0(p2 - p1) <= it
                && abs0(p1 - p0) <= it && abs0(q3 - q2) <= it
                && abs0(q2 - q1) <= it && abs0(q1 - q0) <= it;
    }

    /**
     * Simple filter across the horizontal edge above {@code p[off]}, 16 samples wide.
     *
     * @libwebp src/dsp/dec.c SimpleVFilter16_C
     */
    public static void simpleVFilter16(byte[] p, int off, int stride, int thresh) {
        final int thresh2 = 2 * thresh + 1;
        for (int i = 0; i < 16; ++i) {
            if (needsFilter(p, off + i, stride, thresh2)) {
                doFilter2(p, off + i, stride);
            }
        }
    }

    /**
     * Simple filter across the vertical edge left of {@code p[off]}, 16 samples high.
     *
     * @libwebp src/dsp/dec.c SimpleHFilter16_C
     */
    public static void simpleHFilter16(byte[] p, int off, int stride, int thresh) {
        final int thresh2 = 2 * thresh + 1;
        for (int i = 0; i < 16; ++i) {
            if (needsFilter(p, off + i * stride, 1, thresh2)) {
                doFilter2(p, off + i * stride, 1);
            }
        }
    }

    /**
     * Simple filter on the three inner horizontal edges of a 16x16 block.
     *
     * @libwebp src/dsp/dec.c SimpleVFilter16i_C
     */
    public static void simpleVFilter16i(byte[] p, int off, int stride, int thresh) {
        int pos = off;
        for (int k = 3; k > 0; --k) {
            pos += 4 * stride;
            simpleVFilter16(p, pos, stride, thresh);
        }
    }

    /**
     * Simple filter on the three inner vertical edges of a 16x16 block.
     *
     * @libwebp src/dsp/dec.c SimpleHFilter16i_C
     */
    public static void simpleHFilter16i(byte[] p, int off, int stride, int thresh) {
        int pos = off;
        for (int k = 3; k > 0; --k) {
            pos += 4;
            simpleHFilter16(p, pos, stride, thresh);
        }
    }

    /**
     * @libwebp src/dsp/dec.c FilterLoop24_C
     */
    private static void filterLoop24(byte[] p, int off, int hstride, int vstride, int size, int thresh, int ithresh, int hevThresh) {
        final int thresh2 = 2 * thresh + 1;
        int pos = off;
        for (int n = size; n > 0; --n) {
            if (needsFilter2(p, pos, hstride, thresh2, ithresh)) {
                if (hev(p, pos, hstride, hevThresh)) {
                    doFilter2(p, pos, hstride);
                } else {
                    doFilter4(p, pos, hstride);
                }
            }
            pos += vstride;
        }
    }

    /**
     * Complex filter on the three inner horizontal edges of a 16x16 block.
     *
     * @libwebp src/dsp/dec.c VFilter16i_C
     */
    public static void vFilter16i(byte[] p, int off, int stride, int thresh, int ithresh, int hevThresh) {
        int pos = off;
        for (int k = 3; k > 0; --k) {
            pos += 4 * stride;
            filterLoop24(p, pos, stride, 1, 16, thresh, ithresh, hevThresh);
        }
    }

    /**
     * Complex filter on the three inner vertical edges of a 16x16 block.
     *
     * @libwebp src/dsp/dec.c HFilter16i_C
     */
    public static void hFilter16i(byte[] p, int off, int stride, int thresh, int ithresh, int hevThresh) {
        int pos = off;
        for (int k = 3; k > 0; --k) {
            pos += 4;
            filterLoop24(p, pos, 1, stride, 16, thresh, ithresh, hevThresh);
        }
    }

    /**
     * Complex filter on the inner horizontal edge of the 8x8 chroma blocks {@code u} and {@code v}.
     *
     * @libwebp src/dsp/dec.c VFilter8i_C
     */
    public static void vFilter8i(byte[] u, int uOff, byte[] v, int vOff, int stride, int thresh, int ithresh, int hevThresh) {
        filterLoop24(u, uOff + 4 * stride, stride, 1, 8, thresh, ithresh, hevThresh);
        filterLoop24(v, vOff + 4 * stride, stride, 1, 8, thresh, ithresh, hevThresh);
    }

    /**
     * Complex filter on the inner vertical edge of the 8x8 chroma blocks {@code u} and {@code v}.
     *
     * @libwebp src/dsp/dec.c HFilter8i_C
     */
    public static void hFilter8i(byte[] u, int uOff, byte[] v, int vOff, int stride, int thresh, int ithresh, int hevThresh) {
        filterLoop24(u, uOff + 4, 1, stride, 8, thresh, ithresh, hevThresh);
        filterLoop24(v, vOff + 4, 1, stride, 8, thresh, ithresh, hevThresh);
    }
}
