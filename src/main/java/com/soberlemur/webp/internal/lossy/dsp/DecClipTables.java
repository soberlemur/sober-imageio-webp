/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2014 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/dsp/dec_clip_tables.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy.dsp;

/**
 * Clipping tables for filtering. libwebp exports pointers into the middle of each table ({@code VP8ksclip1 =
 * &sclip1[893]}, ...) so that negative indices work; the accessors add the same fixed offset. libwebp's default build
 * ({@code USE_STATIC_TABLES == 1}) uses literal tables; the class initializer computes them with the alternate code of
 * {@code VP8InitClipTables()}, and the golden test compares every entry with libwebp's tables.
 */
final class DecClipTables {

    /**
     * clips [-1020, 1020] to [-128, 127]; the table covers [-893, 892]
     *
     * @libwebp src/dsp/dec_clip_tables.c VP8ksclip1
     */
    private static final int[] SCLIP1 = new int[893 + 892 + 1];
    /**
     * clips [-112, 112] to [-16, 15]
     *
     * @libwebp src/dsp/dec_clip_tables.c VP8ksclip2
     */
    private static final int[] SCLIP2 = new int[112 + 112 + 1];
    /**
     * clips [-255,511] to [0,255]
     *
     * @libwebp src/dsp/dec_clip_tables.c VP8kclip1
     */
    private static final int[] CLIP1 = new int[255 + 511 + 1];
    /**
     * abs(x) for x in [-255,255]
     *
     * @libwebp src/dsp/dec_clip_tables.c VP8kabs0
     */
    private static final int[] ABS0 = new int[255 + 255 + 1];

    static {
        for (int i = -255; i <= 255; ++i) {
            ABS0[255 + i] = (i < 0) ? -i : i;
        }
        for (int i = -893; i <= 892; ++i) {
            SCLIP1[893 + i] = (i < -128) ? -128 : (i > 127) ? 127 : i;
        }
        for (int i = -112; i <= 112; ++i) {
            SCLIP2[112 + i] = (i < -16) ? -16 : (i > 15) ? 15 : i;
        }
        for (int i = -255; i <= 511; ++i) {
            CLIP1[255 + i] = (i < 0) ? 0 : (i > 255) ? 255 : i;
        }
    }

    private DecClipTables() {
        // static tables only
    }

    /**
     * @return {@code VP8ksclip1[i]}, for i in [-893, 892]
     */
    static int sclip1(int i) {
        return SCLIP1[893 + i];
    }

    /**
     * @return {@code VP8ksclip2[i]}, for i in [-112, 112]
     */
    static int sclip2(int i) {
        return SCLIP2[112 + i];
    }

    /**
     * @return {@code VP8kclip1[i]}, for i in [-255, 511]
     */
    static int clip1(int i) {
        return CLIP1[255 + i];
    }

    /**
     * @return {@code VP8kabs0[i]}, for i in [-255, 255]
     */
    static int abs0(int i) {
        return ABS0[255 + i];
    }
}
