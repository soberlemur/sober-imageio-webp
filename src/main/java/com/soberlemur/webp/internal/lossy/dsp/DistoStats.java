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
 * Ported from libwebp src/dsp/dsp.h. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy.dsp;

/**
 * struct for accumulating statistical moments. Every field is a C {@code uint32_t}, kept as an {@code int} bit pattern.
 *
 * @libwebp src/dsp/dsp.h VP8DistoStats
 */
public final class DistoStats {

    private int w;  // sum(w_i) : sum of weights
    private int xm;  // sum(w_i * x_i)
    private int ym;  // sum(w_i * y_i)
    private int xxm;  // sum(w_i * x_i * x_i), etc.
    private int xym;
    private int yym;

    public int w() {
        return w;
    }

    public void w(int w) {
        this.w = w;
    }

    public int xm() {
        return xm;
    }

    public void xm(int xm) {
        this.xm = xm;
    }

    public int ym() {
        return ym;
    }

    public void ym(int ym) {
        this.ym = ym;
    }

    public int xxm() {
        return xxm;
    }

    public void xxm(int xxm) {
        this.xxm = xxm;
    }

    public int xym() {
        return xym;
    }

    public void xym(int xym) {
        this.xym = xym;
    }

    public int yym() {
        return yym;
    }

    public void yym(int yym) {
        this.yym = yym;
    }
}
