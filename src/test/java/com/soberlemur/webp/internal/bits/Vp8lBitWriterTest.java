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

class Vp8lBitWriterTest {

    private static byte[] bytes(Vp8lBitWriter bw) {
        var buf = bw.finish();
        return Arrays.copyOf(buf, bw.numBytes());
    }

    private static Vp8lBitWriter writer(long expectedSize) {
        var bw = new Vp8lBitWriter();
        assertThat(bw.init(expectedSize)).isTrue();
        return bw;
    }

    @Test
    @DisplayName("Bits are packed least-significant first into increasing byte addresses")
    void lsbFirst() {
        var bw = writer(0);
        bw.putBits(0b1, 1);
        bw.putBits(0b10, 2);
        bw.putBits(0xab, 8);
        assertThat(bw.numBytes()).isEqualTo(2);
        assertThat(bytes(bw)).containsExactly(0x5d, 0x05);
    }

    @Test
    void fullWordsAreLittleEndian() {
        var bw = writer(0);
        bw.putBits(0xdeadbeef, 32);
        bw.putBits(0x01020304, 32);
        bw.putBits(0x7, 3);
        assertThat(bytes(bw)).containsExactly(0xef, 0xbe, 0xad, 0xde, 0x04, 0x03, 0x02, 0x01, 0x07);
    }

    @Test
    void zeroBitsAreIgnored() {
        var bw = writer(0);
        bw.putBits(0xff, 0);
        assertThat(bw.numBytes()).isZero();
        bw.putBits(1, 1);
        assertThat(bytes(bw)).containsExactly(1);
    }

    @Test
    @DisplayName("Buffers grow like VP8LBitWriterResize: multiples of 1k, by 3/2 or MIN_EXTRA_SIZE")
    void allocationPolicy() {
        assertThat(writer(0).buf()).hasSize(1024);
        assertThat(writer(1500).buf()).hasSize(2048);
        var bw = writer(0);
        for (int i = 0; i < 257; i++) {
            bw.putBits(i, 32);
        }
        // the 257th put flushes the 256th word: end - cur < 4 triggers a resize of (1024 + 32768) extra bytes
        assertThat(bw.buf()).hasSize(1024);
        bw.putBits(0, 32);
        assertThat(bw.buf()).hasSize(((1024 + 1024 + 32768) / 1024 + 1) * 1024);
        assertThat(bw.error()).isFalse();
    }

    @Test
    @DisplayName("Reset restores cursor and bits, later writes overwrite the discarded ones")
    void markAndReset() {
        var bw = writer(0);
        bw.putBits(0xaaaa, 16);
        var mark = bw.mark();
        for (int i = 0; i < 10; i++) {
            bw.putBits(0xffffffff, 32);
        }
        bw.reset(mark);
        bw.putBits(0x55, 8);
        assertThat(bytes(bw)).containsExactly(0xaa, 0xaa, 0x55);
    }

    @Test
    void cloneCopiesContentAndState() {
        var src = writer(0);
        for (int i = 0; i < 100; i++) {
            src.putBits(i * 7919, 13);
        }
        var dst = writer(0);
        dst.putBits(0x3, 2);
        assertThat(src.cloneInto(dst)).isTrue();
        src.putBits(0x1234, 16);
        dst.putBits(0x1234, 16);
        assertThat(bytes(dst)).isEqualTo(bytes(src));
    }

    @Test
    void swapExchangesWriters() {
        var a = writer(0);
        var b = writer(0);
        a.putBits(0x11, 8);
        b.putBits(0x2222, 16);
        a.swap(b);
        assertThat(bytes(a)).containsExactly(0x22, 0x22);
        assertThat(bytes(b)).containsExactly(0x11);
    }

    @Test
    void wipeOutReleasesTheBuffer() {
        var bw = writer(0);
        bw.putBits(0x7f, 7);
        bw.wipeOut();
        assertThat(bw.numBytes()).isZero();
        assertThat(bw.buf()).isEmpty();
        assertThat(bw.error()).isFalse();
    }

    @Test
    @DisplayName("A buffer that cannot grow sets the error flag and rewinds, as in VP8LPutBitsFlushBits")
    void errorWhenBufferCannotGrow() {
        var bw = TestWriters.vp8lBitWriter(1024);
        assertThat(bw.init(0)).isTrue();
        for (int i = 0; i < 258; i++) {
            bw.putBits(i, 32);
        }
        assertThat(bw.error()).isTrue();
        assertThat(bw.numBytes()).isEqualTo(8);
    }

    @Test
    void errorWhenInitCannotAllocate() {
        var bw = TestWriters.vp8lBitWriter(1024);
        assertThat(bw.init(2000)).isFalse();
        assertThat(bw.error()).isTrue();
    }

    @Test
    void errorWhenFinishCannotFlush() {
        var bw = TestWriters.vp8lBitWriter(1024);
        assertThat(bw.init(0)).isTrue();
        for (int i = 0; i < 257; i++) {
            bw.putBits(i, 32);
        }
        bw.finish();
        assertThat(bw.error()).isTrue();
    }

    @Test
    void cloneFailsWhenDestinationCannotGrow() {
        var src = writer(0);
        for (int i = 0; i < 300; i++) {
            src.putBits(i, 32);
        }
        var dst = TestWriters.vp8lBitWriter(1024);
        assertThat(dst.init(0)).isTrue();
        assertThat(src.cloneInto(dst)).isFalse();
        assertThat(dst.error()).isTrue();
    }
}
