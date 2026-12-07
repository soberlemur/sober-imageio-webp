/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 *
 *Redistribution and use in source and binary forms, with or without modification, are permitted provided that the following conditions are met:
 *
 *1. Redistributions of source code must retain the above copyright notice, this list of conditions and the following disclaimer.
 *
 *2. Redistributions in binary form must reproduce the above copyright notice, this list of conditions and the following disclaimer in the documentation and/or other materials provided with the distribution.
 *
 *3. Neither the name of the copyright holder nor the names of its contributors may be used to endorse or promote products derived from this software without specific prior written permission.
 *
 *THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS “AS IS” AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED WARRANTIES 
 *OF MERCHANTABILITY AND FITNESS FOR A  *PARTICULAR PURPOSE ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE FOR ANY DIRECT, INDIRECT, 
 *INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED  TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS;  
 *OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING   
 *NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package com.soberlemur.webp.internal.lossless;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import com.soberlemur.webp.testing.SplitMix64;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Color cache hashing (RFC 9649 §5.2.3: {@code (0x1e35a7bd * color) >> (32 - cache_bits)}) and the cache operations.
 */
class ColorCacheTest {

    private static int specHash(int argb, int bits) {
        return (int) ((0x1e35a7bdL * Integer.toUnsignedLong(argb)) & 0xffffffffL) >>> (32 - bits);
    }

    @ParameterizedTest(name = "{0} bits")
    @ValueSource(ints = { 1, 2, 4, 7, 10, 11 })
    void hashIsTheSpecificationOne(int bits) {
        var random = new SplitMix64(bits);
        assertThat(ColorCache.hashPix(0, 32 - bits)).isZero();
        assertThat(ColorCache.hashPix(0xffffffff, 32 - bits)).isEqualTo(specHash(0xffffffff, bits));
        for (int i = 0; i < 10_000; i++) {
            int argb = random.nextInt();
            int hash = ColorCache.hashPix(argb, 32 - bits);
            assertThat(hash).isEqualTo(specHash(argb, bits)).isBetween(0, (1 << bits) - 1);
        }
    }

    @Test
    void knownValues() {
        // 0x1e35a7bd * 1 = 0x1e35a7bd, top 10 bits = 0x78
        assertThat(ColorCache.hashPix(1, 22)).isEqualTo(0x1e35a7bd >>> 22);
        assertThat(ColorCache.hashPix(0xff000000, 22)).isEqualTo(specHash(0xff000000, 10));
    }

    @Test
    void insertLookupContains() {
        var cache = new ColorCache(4);
        assertThat(cache.hashBits()).isEqualTo(4);
        int color = 0x80402010;
        int key = cache.index(color);
        assertThat(key).isEqualTo(specHash(color, 4));
        assertThat(cache.contains(color)).isEqualTo(-1);
        cache.insert(color);
        assertThat(cache.lookup(key)).isEqualTo(color);
        assertThat(cache.contains(color)).isEqualTo(key);
        // a colliding color replaces the entry
        int other = findCollision(color, 4);
        cache.insert(other);
        assertThat(cache.lookup(key)).isEqualTo(other);
        assertThat(cache.contains(color)).isEqualTo(-1);
    }

    @Test
    void insertRangeAndCopy() {
        var colors = new int[] { 1, 2, 3, 0xffffffff, 0x12345678 };
        var cache = new ColorCache(10);
        cache.insert(colors, 1, 4);
        assertThat(cache.contains(1)).isEqualTo(-1);
        assertThat(cache.contains(2)).isGreaterThanOrEqualTo(0);
        assertThat(cache.contains(0xffffffff)).isGreaterThanOrEqualTo(0);
        assertThat(cache.contains(0x12345678)).isEqualTo(-1);
        var copy = new ColorCache(10);
        copy.copyFrom(cache);
        assertThat(copy.contains(3)).isEqualTo(cache.contains(3));
    }

    private static int findCollision(int color, int bits) {
        int candidate = color + 1;
        while (specHash(candidate, bits) != specHash(color, bits)) {
            candidate++;
        }
        return candidate;
    }
}
