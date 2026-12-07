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
 * Ported from libwebp src/utils/color_cache_utils.h, src/utils/color_cache_utils.c. In this repository libwebp's
 * COPYING, PATENTS and AUTHORS files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the
 * BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.internal.lossless;

/**
 * Main color cache struct.
 *
 * @libwebp src/utils/color_cache_utils.h VP8LColorCache
 */
public final class ColorCache {

    private static final int K_HASH_MUL = 0x1e35a7bd;

    private final int[] colors;  // color entries
    private final int hashShift;  // Hash shift: 32 - 'hash_bits'.
    private final int hashBits;

    /**
     * Initializes the color cache with 'hash_bits' bits for the keys.
     *
     * @libwebp src/utils/color_cache_utils.c VP8LColorCacheInit
     */
    public ColorCache(int hashBits) {
        this.colors = new int[1 << hashBits];
        this.hashShift = 32 - hashBits;
        this.hashBits = hashBits;
    }

    /**
     * @libwebp src/utils/color_cache_utils.h VP8LHashPix
     */
    public static int hashPix(int argb, int shift) {
        return (argb * K_HASH_MUL) >>> shift;
    }

    public int hashBits() {
        return hashBits;
    }

    /**
     * @libwebp src/utils/color_cache_utils.h VP8LColorCacheLookup
     */
    public int lookup(int key) {
        return colors[key];
    }

    /**
     * @libwebp src/utils/color_cache_utils.h VP8LColorCacheSet
     */
    public void set(int key, int argb) {
        colors[key] = argb;
    }

    /**
     * Inserts the pixels {@code argb[from..to)}.
     *
     * @libwebp src/utils/color_cache_utils.h VP8LColorCacheInsert
     */
    public void insert(int[] argb, int from, int to) {
        for (int i = from; i < to; ++i) {
            final int a = argb[i];
            colors[hashPix(a, hashShift)] = a;
        }
    }

    /**
     * Inserts a single pixel, as {@code VP8LColorCacheInsert(cc, &argb, &argb + 1)}.
     */
    public void insert(int argb) {
        colors[hashPix(argb, hashShift)] = argb;
    }

    /**
     * @libwebp src/utils/color_cache_utils.h VP8LColorCacheGetIndex
     */
    public int index(int argb) {
        return hashPix(argb, hashShift);
    }

    /**
     * @return the key if the cache contains argb, and -1 otherwise
     * @libwebp src/utils/color_cache_utils.h VP8LColorCacheContains
     */
    public int contains(int argb) {
        final int key = hashPix(argb, hashShift);
        return (colors[key] == argb) ? key : -1;
    }

    /**
     * Copies the entries of {@code src}, which must have the same hash bits.
     *
     * @libwebp src/utils/color_cache_utils.c VP8LColorCacheCopy
     */
    public void copyFrom(ColorCache src) {
        System.arraycopy(src.colors, 0, colors, 0, colors.length);
    }
}
