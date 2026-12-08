/*
 * Created on 07/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2013 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Ported from libwebp src/utils/random_utils.c, src/utils/random_utils.h. In this repository libwebp's COPYING,
 * PATENTS and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the
 * BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.picture;

/**
 * Pseudo-random generator for dithering (D. Knuth's Difference-based random generator). Each instance holds its own
 * state, copied from the static seed table.
 *
 * @libwebp src/utils/random_utils.h VP8Random
 */
final class Vp8Random {

    static final int VP8_RANDOM_DITHER_FIX = 8;  // fixed-point precision for dithering
    static final int VP8_RANDOM_TABLE_SIZE = 55;

    /**
     * 31b-range values
     *
     * @libwebp src/utils/random_utils.c kRandomTable
     */
    private static final int[] K_RANDOM_TABLE = { //
            0x0de15230, 0x03b31886, 0x775faccb, 0x1c88626a, 0x68385c55, 0x14b3b828, //
            0x4a85fef8, 0x49ddb84b, 0x64fcf397, 0x5c550289, 0x4a290000, 0x0d7ec1da, //
            0x5940b7ab, 0x5492577d, 0x4e19ca72, 0x38d38c69, 0x0c01ee65, 0x32a1755f, //
            0x5437f652, 0x5abb2c32, 0x0faa57b1, 0x73f533e7, 0x685feeda, 0x7563cce2, //
            0x6e990e83, 0x4730a7ed, 0x4fc0d9c6, 0x496b153c, 0x4f1403fa, 0x541afb0c, //
            0x73990b32, 0x26d7cb1c, 0x6fcc3706, 0x2cbb77d8, 0x75762f2a, 0x6425ccdd, //
            0x24b35461, 0x0a7d8715, 0x220414a8, 0x141ebf67, 0x56b41583, 0x73e502e3, //
            0x44cab16f, 0x28264d42, 0x73baaefb, 0x0a50ebed, 0x1d6ab6fb, 0x0d3ad40b, //
            0x35db3b68, 0x2b081e83, 0x77ce6b95, 0x5181e5f0, 0x78853bbc, 0x009f9494, //
            0x27e5ed3c };

    private int index1;
    private int index2;
    private final int[] tab;
    private final int amp;

    /**
     * Initializes random generator with an amplitude 'dithering' in range [0..1].
     *
     * @libwebp src/utils/random_utils.c VP8InitRandom
     */
    Vp8Random(float dithering) {
        tab = K_RANDOM_TABLE.clone();
        index1 = 0;
        index2 = 31;
        amp = (dithering < 0.0) ? 0 : (dithering > 1.0) ? (1 << VP8_RANDOM_DITHER_FIX) : (int) (long) ((1 << VP8_RANDOM_DITHER_FIX) * dithering);
    }

    /**
     * Returns a centered pseudo-random number with 'num_bits' amplitude. 'amp' is in VP8_RANDOM_DITHER_FIX fixed-point
     * precision.
     *
     * @libwebp src/utils/random_utils.h VP8RandomBits2
     */
    int randomBits2(int numBits, int amp) {
        int diff = tab[index1] - tab[index2];
        if (diff < 0) {
            diff += 1 << 31;
        }
        tab[index1] = diff;
        if (++index1 == VP8_RANDOM_TABLE_SIZE) {
            index1 = 0;
        }
        if (++index2 == VP8_RANDOM_TABLE_SIZE) {
            index2 = 0;
        }
        // sign-extend, 0-center
        diff = (diff << 1) >> (32 - numBits);
        diff = (diff * amp) >> VP8_RANDOM_DITHER_FIX;  // restrict range
        diff += 1 << (numBits - 1);  // shift back to 0.5-center
        return diff;
    }

    /**
     * @libwebp src/utils/random_utils.h VP8RandomBits
     */
    int randomBits(int numBits) {
        return randomBits2(numBits, amp);
    }
}
