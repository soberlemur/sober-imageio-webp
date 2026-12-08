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

/**
 * The clipping helpers and the run-time clipping table of the encoder DSP. C builds the table lazily in
 * {@code InitTables()}; here the class initializer builds it (docs/DESIGN.md §3.5).
 */
final class EncClipTables {

    /** clips [-255,510] to [0,255]; index {@code 255 + v} */
    private static final int[] CLIP1 = initTables();

    private EncClipTables() {
        // static helpers only
    }

    /**
     * @libwebp src/dsp/enc.c clip_8b
     */
    static int clip8b(int v) {
        return ((v & ~0xff) == 0) ? v : (v < 0) ? 0 : 255;
    }

    /**
     * @libwebp src/dsp/enc.c clip_max
     */
    static int clipMax(int v, int max) {
        return (v > max) ? max : v;
    }

    /**
     * @libwebp src/dsp/enc.c InitTables
     */
    private static int[] initTables() {
        final int[] clip1 = new int[255 + 510 + 1];
        for (int i = -255; i <= 255 + 255; ++i) {
            clip1[255 + i] = clip8b(i);
        }
        return clip1;
    }

    /**
     * @param index the offset from the start of C's {@code clip1[]}, in [0, 765]
     * @return {@code clip1[index]}
     */
    static int clip1(int index) {
        return CLIP1[index];
    }
}
