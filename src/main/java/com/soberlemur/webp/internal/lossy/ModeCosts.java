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
 * Ported from libwebp src/enc/cost_enc.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossy;

/**
 * The rate of the quantized levels of a macroblock, under the current non-zero contexts.
 */
final class ModeCosts {

    private ModeCosts() {
        // static functions only
    }

    /**
     * @param levels       the 16 levels of the 4x4 block {@code it.i4()}
     * @param levelsOffset the index of the first level
     * @libwebp src/enc/cost_enc.c VP8GetCostLuma4
     */
    static int costLuma4(Vp8EncIterator it, short[] levels, int levelsOffset) {
        final int x = (it.i4() & 3);
        final int y = (it.i4() >> 2);
        final Vp8Residual res = new Vp8Residual();
        int r = 0;
        res.init(0, 3, it.enc().proba());
        final int ctx = it.topNz()[x] + it.leftNz()[y];
        res.setCoeffs(levels, levelsOffset);
        r += res.cost(ctx);
        return r;
    }

    /**
     * @libwebp src/enc/cost_enc.c VP8GetCostLuma16
     */
    static int costLuma16(Vp8EncIterator it, Vp8ModeScore rd) {
        final Vp8Residual res = new Vp8Residual();
        final Vp8EncProba proba = it.enc().proba();
        final int[] topNz = it.topNz();
        final int[] leftNz = it.leftNz();
        int r = 0;
        it.nzToBytes();  // re-import the non-zero context
        // DC
        res.init(0, 1, proba);
        res.setCoeffs(rd.yDcLevels(), 0);
        r += res.cost(topNz[8] + leftNz[8]);
        // AC
        res.init(1, 0, proba);
        for (int y = 0; y < 4; ++y) {
            for (int x = 0; x < 4; ++x) {
                final int ctx = topNz[x] + leftNz[y];
                res.setCoeffs(rd.yAcLevels(), 16 * (x + y * 4));
                r += res.cost(ctx);
                final int nonZero = (res.last() >= 0) ? 1 : 0;
                topNz[x] = nonZero;
                leftNz[y] = nonZero;
            }
        }
        return r;
    }

    /**
     * @libwebp src/enc/cost_enc.c VP8GetCostUV
     */
    static int costUv(Vp8EncIterator it, Vp8ModeScore rd) {
        final Vp8Residual res = new Vp8Residual();
        final int[] topNz = it.topNz();
        final int[] leftNz = it.leftNz();
        int r = 0;
        it.nzToBytes();  // re-import the non-zero context
        res.init(0, 2, it.enc().proba());
        for (int ch = 0; ch <= 2; ch += 2) {
            for (int y = 0; y < 2; ++y) {
                for (int x = 0; x < 2; ++x) {
                    final int ctx = topNz[4 + ch + x] + leftNz[4 + ch + y];
                    res.setCoeffs(rd.uvLevels(), 16 * (ch * 2 + x + y * 2));
                    r += res.cost(ctx);
                    final int nonZero = (res.last() >= 0) ? 1 : 0;
                    topNz[4 + ch + x] = nonZero;
                    leftNz[4 + ch + y] = nonZero;
                }
            }
        }
        return r;
    }
}
