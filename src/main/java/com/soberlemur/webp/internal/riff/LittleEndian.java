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
 * Ported from libwebp src/utils/utils.h. In this repository libwebp's COPYING, PATENTS and AUTHORS files are in
 * licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.riff;

/**
 * Little-endian stores into byte arrays.
 */
final class LittleEndian {

    private LittleEndian() {
        // static helpers only
    }

    /**
     * @libwebp src/utils/utils.h PutLE16
     */
    static void putLE16(byte[] data, int offset, int val) {
        data[offset] = (byte) (val & 0xff);
        data[offset + 1] = (byte) ((val >> 8) & 0xff);
    }

    /**
     * @libwebp src/utils/utils.h PutLE24
     */
    static void putLE24(byte[] data, int offset, int val) {
        putLE16(data, offset, val & 0xffff);
        data[offset + 2] = (byte) ((val >> 16) & 0xff);
    }

    /**
     * Stores the low 32 bits of {@code val}, an unsigned 32-bit value.
     *
     * @libwebp src/utils/utils.h PutLE32
     */
    static void putLE32(byte[] data, int offset, long val) {
        putLE16(data, offset, (int) (val & 0xffff));
        putLE16(data, offset + 2, (int) ((val >>> 16) & 0xffff));
    }
}
