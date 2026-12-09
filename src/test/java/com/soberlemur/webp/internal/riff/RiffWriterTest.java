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
package com.soberlemur.webp.internal.riff;

import com.soberlemur.webp.WebPEncodingError;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.MemoryWriter;
import com.soberlemur.webp.internal.bits.TestWriters;
import com.soberlemur.webp.internal.bits.Vp8lBitWriter;
import com.soberlemur.webp.testing.RiffChunks;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RiffWriterTest {

    private static byte[] written(MemoryWriter writer) {
        return Arrays.copyOf(writer.mem(), writer.size());
    }

    private static Vp8lBitWriter bitWriter(int bytes) {
        var bw = new Vp8lBitWriter();
        bw.init(0);
        for (int i = 0; i < bytes; i++) {
            bw.putBits(i + 1, 8);
        }
        return bw;
    }

    private static int le32(byte[] data, int offset) {
        return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getInt(offset);
    }

    @Test
    @DisplayName("Lossless: RIFF + VP8L chunk with signature byte, no padding for an even chunk size")
    void losslessEvenChunk() throws WebPEncodingException {
        var writer = new MemoryWriter();
        long codedSize = new RiffWriter(writer).writeImage(bitWriter(5));
        var file = written(writer);
        assertThat(file).hasSize(26);
        assertThat(codedSize).isEqualTo(26);
        assertThat(new String(file, 0, 4)).isEqualTo("RIFF");
        assertThat(le32(file, 4)).isEqualTo(18);
        assertThat(new String(file, 8, 8)).isEqualTo("WEBPVP8L");
        assertThat(le32(file, 16)).isEqualTo(6);
        assertThat(Arrays.copyOfRange(file, 20, 26)).containsExactly(0x2f, 1, 2, 3, 4, 5);
    }

    @Test
    void losslessOddChunkIsPadded() throws WebPEncodingException {
        var writer = new MemoryWriter();
        long codedSize = new RiffWriter(writer).writeImage(bitWriter(4));
        var file = written(writer);
        assertThat(codedSize).isEqualTo(file.length).isEqualTo(26);
        assertThat(le32(file, 4)).isEqualTo(18);
        assertThat(le32(file, 16)).isEqualTo(5);
        assertThat(file[25]).isZero();
        assertThat(RiffChunks.parse(file).chunk("VP8L").orElseThrow().payload()).containsExactly(0x2f, 1, 2, 3, 4);
    }

    @Test
    void losslessAllocationFailureIsOutOfMemory() {
        var bw = TestWriters.vp8lBitWriter(1024);
        bw.init(0);
        for (int i = 0; i < 258; i++) {
            bw.putBits(i, 32);
        }
        assertThatThrownBy(() -> new RiffWriter(new MemoryWriter()).writeImage(bw)).isInstanceOf(WebPEncodingException.class)
                .extracting(e -> ((WebPEncodingException) e).error()).isEqualTo(WebPEncodingError.OUT_OF_MEMORY);
    }

    @Test
    void failingWriterIsBadWrite() {
        assertThatThrownBy(() -> new RiffWriter(TestWriters.memoryWriter(20)).writeImage(bitWriter(5)))
                .isInstanceOf(WebPEncodingException.class).extracting(e -> ((WebPEncodingException) e).error())
                .isEqualTo(WebPEncodingError.BAD_WRITE);
    }

    @Test
    @DisplayName("Lossy with alpha: VP8X with alpha flag and 24-bit sizes, padded ALPH, VP8 frame header")
    void lossyWithAlpha() throws WebPEncodingException {
        var writer = new MemoryWriter();
        var alpha = new byte[] { 7, 8, 9 };
        new RiffWriter(writer).putWebPHeaders(new LossyHeaders(300, 17, true, alpha, 3, 2, 1000, 1234, 5678));
        var file = written(writer);
        assertThat(le32(file, 4)).isEqualTo(5678);
        assertThat(new String(file, 12, 4)).isEqualTo("VP8X");
        assertThat(le32(file, 16)).isEqualTo(10);
        assertThat(le32(file, 20)).isEqualTo(0x10);
        assertThat(Arrays.copyOfRange(file, 24, 30)).containsExactly(0x2b, 0x01, 0x00, 0x10, 0x00, 0x00);
        assertThat(new String(file, 30, 4)).isEqualTo("ALPH");
        assertThat(le32(file, 34)).isEqualTo(3);
        assertThat(Arrays.copyOfRange(file, 38, 42)).containsExactly(7, 8, 9, 0);
        assertThat(new String(file, 42, 4)).isEqualTo("VP8 ");
        assertThat(le32(file, 46)).isEqualTo(1234);
        int bits = (file[50] & 0xff) | (file[51] & 0xff) << 8 | (file[52] & 0xff) << 16;
        assertThat(bits & 1).as("key frame").isZero();
        assertThat((bits >> 1) & 7).as("profile").isEqualTo(2);
        assertThat((bits >> 4) & 1).as("show frame").isEqualTo(1);
        assertThat(bits >>> 5).as("partition 0 size").isEqualTo(1000);
        assertThat(Arrays.copyOfRange(file, 53, 60)).containsExactly(0x9d, 0x01, 0x2a, 0x2c, 0x01, 0x11, 0x00);
        assertThat(file).hasSize(60);
    }

    @Test
    void lossyWithoutAlphaHasNoVp8x() throws WebPEncodingException {
        var writer = new MemoryWriter();
        new RiffWriter(writer).putWebPHeaders(new LossyHeaders(1, 1, false, null, 0, 0, 0, 20, 32));
        var file = written(writer);
        assertThat(new String(file, 8, 8)).isEqualTo("WEBPVP8 ");
        assertThat(file).hasSize(12 + 8 + 10);
    }

    @Test
    void alphaChunkOfEvenSizeIsNotPadded() throws WebPEncodingException {
        var writer = new MemoryWriter();
        new RiffWriter(writer).putAlphaChunk(new byte[] { 1, 2, 3, 4 }, 4);
        assertThat(written(writer)).hasSize(12);
    }

    @Test
    void partition0OverflowIsReported() {
        var headers = new LossyHeaders(1, 1, false, null, 0, 0, 1 << 19, 20, 32);
        assertThatThrownBy(() -> new RiffWriter(new MemoryWriter()).putWebPHeaders(headers)).isInstanceOf(WebPEncodingException.class)
                .extracting(e -> ((WebPEncodingException) e).error()).isEqualTo(WebPEncodingError.PARTITION0_OVERFLOW);
    }

    @Test
    void vp8xIsOnlyNeededForAlpha() {
        assertThat(RiffWriter.isVp8xNeeded(true)).isTrue();
        assertThat(RiffWriter.isVp8xNeeded(false)).isFalse();
    }
}
