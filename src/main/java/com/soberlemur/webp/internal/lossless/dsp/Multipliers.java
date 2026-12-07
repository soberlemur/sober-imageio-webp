/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2012 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/dsp/lossless.h. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless.dsp;

/**
 * The cross-color transform multipliers. The members are uint8_t in C, so that any negative values are automatically
 * converted to "mod 256" values: the setters do the same.
 *
 * @libwebp src/dsp/lossless.h VP8LMultipliers
 */
public final class Multipliers {

    private int greenToRed;
    private int greenToBlue;
    private int redToBlue;

    public int greenToRed() {
        return greenToRed;
    }

    public void greenToRed(int value) {
        this.greenToRed = value & 0xff;
    }

    public int greenToBlue() {
        return greenToBlue;
    }

    public void greenToBlue(int value) {
        this.greenToBlue = value & 0xff;
    }

    public int redToBlue() {
        return redToBlue;
    }

    public void redToBlue(int value) {
        this.redToBlue = value & 0xff;
    }

    /**
     * Struct assignment ({@code *this = *other}).
     */
    public void copyFrom(Multipliers other) {
        greenToRed = other.greenToRed;
        greenToBlue = other.greenToBlue;
        redToBlue = other.redToBlue;
    }
}
