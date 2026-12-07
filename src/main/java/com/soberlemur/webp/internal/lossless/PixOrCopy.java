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
 * Ported from libwebp src/enc/backward_references_enc.h. In this repository libwebp's COPYING, PATENTS and AUTHORS
 * files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

/**
 * A literal, color cache index or copy, packed into a {@code long} (the same 8 bytes as the C struct): mode in bits
 * 48-49, len (uint16_t) in bits 32-47, argb_or_distance (uint32_t) in bits 0-31.
 *
 * @libwebp src/enc/backward_references_enc.h PixOrCopy
 */
public final class PixOrCopy {

    // enum Mode
    static final int K_LITERAL = 0;
    static final int K_CACHE_IDX = 1;
    static final int K_COPY = 2;

    private PixOrCopy() {
        // static helpers only
    }

    private static long create(int mode, int len, int argbOrDistance) {
        return ((long) mode << 48) | ((long) (len & 0xffff) << 32) | Integer.toUnsignedLong(argbOrDistance);
    }

    /**
     * @libwebp src/enc/backward_references_enc.h PixOrCopyCreateCopy
     */
    public static long createCopy(int distance, int len) {
        return create(K_COPY, len, distance);
    }

    /**
     * @libwebp src/enc/backward_references_enc.h PixOrCopyCreateCacheIdx
     */
    public static long createCacheIdx(int idx) {
        return create(K_CACHE_IDX, 1, idx);
    }

    /**
     * @libwebp src/enc/backward_references_enc.h PixOrCopyCreateLiteral
     */
    public static long createLiteral(int argb) {
        return create(K_LITERAL, 1, argb);
    }

    static int mode(long p) {
        return (int) (p >>> 48);
    }

    /**
     * @libwebp src/enc/backward_references_enc.h PixOrCopyIsLiteral
     */
    public static boolean isLiteral(long p) {
        return mode(p) == K_LITERAL;
    }

    /**
     * @libwebp src/enc/backward_references_enc.h PixOrCopyIsCacheIdx
     */
    public static boolean isCacheIdx(long p) {
        return mode(p) == K_CACHE_IDX;
    }

    /**
     * @libwebp src/enc/backward_references_enc.h PixOrCopyIsCopy
     */
    public static boolean isCopy(long p) {
        return mode(p) == K_COPY;
    }

    /**
     * @libwebp src/enc/backward_references_enc.h PixOrCopyLiteral
     */
    public static int literal(long p, int component) {
        return ((int) p >>> (component * 8)) & 0xff;
    }

    /**
     * @libwebp src/enc/backward_references_enc.h PixOrCopyLength
     */
    public static int length(long p) {
        return (int) (p >>> 32) & 0xffff;
    }

    /**
     * @libwebp src/enc/backward_references_enc.h PixOrCopyCacheIdx
     */
    public static int cacheIdx(long p) {
        return (int) p;
    }

    /**
     * @libwebp src/enc/backward_references_enc.h PixOrCopyDistance
     */
    public static int distance(long p) {
        return (int) p;
    }

    /**
     * @return the raw argb_or_distance member
     */
    public static int argbOrDistance(long p) {
        return (int) p;
    }

    /**
     * @return {@code p} with its argb_or_distance member replaced
     */
    static long withArgbOrDistance(long p, int value) {
        return (p & 0xffffffff00000000L) | Integer.toUnsignedLong(value);
    }
}
