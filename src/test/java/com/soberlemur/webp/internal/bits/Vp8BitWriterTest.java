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
package com.soberlemur.webp.internal.bits;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Behavior around the coder; the coded bytes themselves are compared with libwebp in {@link BitWriterReferenceTest}.
 */
class Vp8BitWriterTest {

    private static Vp8BitWriter writer(long expectedSize) {
        var bw = new Vp8BitWriter();
        assertThat(bw.init(expectedSize)).isTrue();
        return bw;
    }

    @Test
    void freshWriterIsEmpty() {
        var bw = writer(0);
        assertThat(bw.size()).isZero();
        assertThat(bw.bitPosition()).isZero();
        assertThat(bw.buf()).isEmpty();
        assertThat(writer(10).buf()).hasSize(1024);
        assertThat(writer(5000).buf()).hasSize(5000);
    }

    @Test
    void putBitReturnsTheBit() {
        var bw = writer(0);
        assertThat(bw.putBit(1, 128)).isEqualTo(1);
        assertThat(bw.putBit(0, 3)).isZero();
        assertThat(bw.putBitUniform(5)).isEqualTo(5);
    }

    @Test
    void positionGrowsWithCodedBits() {
        var bw = writer(0);
        for (int i = 0; i < 100; i++) {
            bw.putBits(i, 8);
        }
        assertThat(bw.bitPosition()).isBetween(790L, 810L);
    }

    @Test
    @DisplayName("Appending is only allowed when no bits are pending, as in VP8BitWriterAppend")
    void appendRequiresFlushedState() {
        var data = new byte[] { 1, 2, 3, 4 };
        var bw = writer(0);
        assertThat(bw.append(data, 1, 2)).isTrue();
        bw.putBits(0x2a, 7);
        assertThat(bw.append(data, 0, 4)).isFalse();
        bw.finish();
        int size = bw.size();
        assertThat(bw.append(data, 0, 4)).isTrue();
        var out = Arrays.copyOf(bw.buf(), bw.size());
        assertThat(out).startsWith(2, 3).endsWith(1, 2, 3, 4).hasSize(size + 4);
    }

    @Test
    void zeroSignedValueIsASingleBit() {
        var bw = writer(0);
        var reference = writer(0);
        bw.putSignedBits(0, 6);
        reference.putBitUniform(0);
        assertThat(Arrays.copyOf(bw.finish(), bw.size())).isEqualTo(Arrays.copyOf(reference.finish(), reference.size()));
    }

    @Test
    void signedValuesAreMagnitudeThenSign() {
        var negative = writer(0);
        var manual = writer(0);
        negative.putSignedBits(-5, 4);
        manual.putBitUniform(1);
        manual.putBits((5 << 1) | 1, 5);
        assertThat(Arrays.copyOf(negative.finish(), negative.size())).isEqualTo(Arrays.copyOf(manual.finish(), manual.size()));
    }

    @Test
    void wipeOutReleasesTheBuffer() {
        var bw = writer(100);
        bw.putBits(0x1f, 5);
        bw.wipeOut();
        assertThat(bw.size()).isZero();
        assertThat(bw.buf()).isEmpty();
        assertThat(bw.error()).isFalse();
    }

    @Test
    @DisplayName("A buffer that cannot grow sets the error flag and drops bytes, as in BitWriterResize")
    void errorWhenBufferCannotGrow() {
        var bw = new Vp8BitWriter(1024);
        assertThat(bw.init(2000)).isFalse();
        assertThat(bw.error()).isTrue();
        assertThat(bw.init(0)).isTrue();
        for (int i = 0; i < 2000; i++) {
            bw.putBits(i * 31, 8);
        }
        assertThat(bw.error()).isTrue();
        assertThat(bw.size()).isLessThanOrEqualTo(1024);
        assertThat(bw.append(new byte[] { 1 }, 0, 1)).isFalse();
    }
}
