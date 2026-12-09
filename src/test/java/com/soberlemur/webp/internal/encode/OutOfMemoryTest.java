/*
 * Created on 09/12/26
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
package com.soberlemur.webp.internal.encode;

import java.util.Arrays;
import java.util.List;

import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.TestWriters;
import com.soberlemur.webp.internal.picture.ArgbPicture;
import com.soberlemur.webp.testing.CwebpArgs;
import com.soberlemur.webp.testing.Pam;
import com.soberlemur.webp.testing.ReferenceEncodes;
import com.soberlemur.webp.testing.RiffChunks;
import com.soberlemur.webp.testing.SplitMix64;
import com.soberlemur.webp.testing.TestImages;
import com.soberlemur.webp.testing.TestImages.Kind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.soberlemur.webp.WebPEncodingError.OUT_OF_MEMORY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Bit writers that can't grow, as when an allocation fails in libwebp, end the encode with OUT_OF_MEMORY before
 * anything is written. Every buffer of an encode has the limit of the output writer, as every allocation of libwebp has
 * {@code WEBP_MAX_ALLOCABLE_MEMORY}, so each case picks an input whose target buffer is the first to pass the limit,
 * and checks that on the output of an encode without limit.
 */
class OutOfMemoryTest {

    private static final int GRAY = 0xff808080;
    private static final int SIZE = 64;

    private static Pam flat(int width, int height) {
        var argb = new int[width * height];
        Arrays.fill(argb, GRAY);
        return Pam.fromArgb(width, height, argb);
    }

    /**
     * @return 16x128 gray with noise in macroblock row {@code row}: with 8 partitions, its tokens go to partition
     *         {@code row}
     */
    private static Pam noiseInRow(int row) {
        var random = new SplitMix64(row);
        var argb = new int[16 * 128];
        for (int i = 0; i < argb.length; i++) {
            argb[i] = (i / 16 / 16 == row) ? 0xff000000 | (random.nextInt() & 0xffffff) : GRAY;
        }
        return Pam.fromArgb(16, 128, argb);
    }

    /**
     * @return gray with alpha 0 or 255 at random: the lossless alpha stream takes about a bit per pixel
     */
    private static Pam binaryAlpha() {
        var random = new SplitMix64(2);
        var argb = new int[SIZE * SIZE];
        for (int i = 0; i < argb.length; i++) {
            argb[i] = (random.nextInt(2) * 255) << 24 | (GRAY & 0xffffff);
        }
        return Pam.fromArgb(SIZE, SIZE, argb);
    }

    private static Pam noise(Kind kind) {
        return TestImages.create(kind, SIZE, SIZE, 1);
    }

    private static byte[] encode(Pam pam, String options) throws WebPEncodingException {
        return ReferenceEncodes.encode(pam, CwebpArgs.parse(List.of(options.split(" "))));
    }

    private static void assertOutOfMemory(Pam pam, String options, int limit) {
        var args = CwebpArgs.parse(List.of(options.split(" ")));
        var picture = new ArgbPicture(pam.width(), pam.height(), pam.argb(args.keepAlpha()), pam.width());
        var out = TestWriters.memoryWriter(limit);
        assertThatThrownBy(() -> WebPEncoder.encode(args.config(), picture, out, null, null)).isInstanceOfSatisfying(WebPEncodingException.class,
                e -> assertThat(e.error()).isEqualTo(OUT_OF_MEMORY));
        assertThat(out.size()).isZero();
    }

    /**
     * @return the sizes of partition #0 and of the {@code numParts} token partitions of the VP8 chunk of {@code webp}
     */
    private static int[] partitionSizes(byte[] webp, int numParts) {
        var vp8 = RiffChunks.parse(webp).chunk("VP8 ").orElseThrow().payload();
        var sizes = new int[1 + numParts];
        sizes[0] = le24(vp8, 0) >>> 5;  // first_part_size in the frame tag
        // the partition sizes follow the frame header and partition #0
        int sizesStart = 10 + sizes[0];
        int last = vp8.length - sizesStart - 3 * (numParts - 1);
        for (int p = 1; p < numParts; p++) {
            sizes[p] = le24(vp8, sizesStart + 3 * (p - 1));
            last -= sizes[p];
        }
        sizes[numParts] = last;
        return sizes;
    }

    private static int le24(byte[] data, int offset) {
        return (data[offset] & 0xff) | (data[offset + 1] & 0xff) << 8 | (data[offset + 2] & 0xff) << 16;
    }

    @Test
    @DisplayName("Token partitions that can't get their initial buffer")
    void tokenPartitionsWithoutBuffer() {
        assertOutOfMemory(flat(SIZE, SIZE), "-q 75 -m 2", 0);
    }

    @ParameterizedTest(name = "partition {0}")
    @ValueSource(ints = { 0, 1, 2, 3, 4, 5, 6, 7 })
    @DisplayName("A token partition that can't grow while the macroblocks are coded")
    void tokenPartitionThatCannotGrow(int partition) throws Exception {
        var pam = noiseInRow(partition);
        var options = "-q 100 -m 2 -partitions 3";
        var sizes = partitionSizes(encode(pam, options), 8);
        int limit = sizes[1 + partition] / 2;
        // partition #0 comes later; the initial buffers take 8 macroblocks * 50 bytes / 8 partitions
        assertThat(limit).isGreaterThan(50);
        for (int p = 0; p < 8; p++) {
            assertThat(sizes[1 + p]).isLessThanOrEqualTo(p == partition ? Integer.MAX_VALUE : limit);
        }
        assertOutOfMemory(pam, options, limit);
    }

    @Test
    @DisplayName("A token partition that can't take its last bytes when it's finished")
    void tokenPartitionThatCannotFinish() throws Exception {
        var pam = noiseInRow(0);
        var options = "-q 100 -m 2";
        assertOutOfMemory(pam, options, partitionSizes(encode(pam, options), 1)[1] - 1);
    }

    @Test
    @DisplayName("The token loop can't write the tokens")
    void tokenLoop() throws Exception {
        var pam = noise(Kind.NOISE_RGB);
        var options = "-q 100 -m 4";
        int limit = partitionSizes(encode(pam, options), 1)[1] / 2;
        // the initial buffer takes 16 macroblocks * 50 bytes
        assertThat(limit).isGreaterThan(16 * 50);
        assertOutOfMemory(pam, options, limit);
    }

    @Test
    @DisplayName("Partition #0 that can't get its initial buffer")
    void partition0WithoutBuffer() throws Exception {
        var pam = flat(SIZE, SIZE);
        var options = "-q 0 -m 0 -partitions 3";
        // partition #0 asks for 16 macroblocks * 7 / 8 bytes; the token partitions for 16 * 2 / 8 at quality 0
        int limit = 10;
        assertThat(Arrays.stream(partitionSizes(encode(pam, options), 8), 1, 9).max().orElseThrow()).isLessThanOrEqualTo(limit);
        assertOutOfMemory(pam, options, limit);
    }

    @Test
    @DisplayName("Partition #0 that can't grow")
    void partition0ThatCannotGrow() throws Exception {
        // a single macroblock: partition #0 asks for no initial buffer
        var pam = flat(16, 16);
        var options = "-q 0 -m 0";
        var sizes = partitionSizes(encode(pam, options), 1);
        int limit = sizes[0] - 1;
        assertThat(sizes[1]).isLessThanOrEqualTo(limit);
        assertOutOfMemory(pam, options, limit);
    }

    @Test
    @DisplayName("Alpha whose lossless stream can't get its initial buffer")
    void alphaStreamWithoutBuffer() {
        assertOutOfMemory(noise(Kind.NOISE_RGBA), "-q 75 -m 4", SIZE * SIZE / 8 - 1);
    }

    @Test
    @DisplayName("Alpha whose lossless stream can't grow")
    void alphaStreamThatCannotGrow() throws Exception {
        var pam = noise(Kind.NOISE_RGBA);
        var options = "-q 75 -m 4";
        int limit = SIZE * SIZE / 8;
        assertThat(RiffChunks.parse(encode(pam, options)).chunk("ALPH").orElseThrow().size()).isGreaterThan(limit);
        assertOutOfMemory(pam, options, limit);
    }

    @Test
    @DisplayName("Alpha whose lossless stream can't take its last bytes when it's finished")
    void alphaStreamThatCannotFinish() throws Exception {
        var pam = binaryAlpha();
        var options = "-q 75 -m 4";
        var alph = RiffChunks.parse(encode(pam, options)).chunk("ALPH").orElseThrow().payload();
        // The payload is a header byte and the compressed (method 1) stream. The stream asks for dataSize / 8 bytes and
        // gets 1 KB: it must fit there, because growing asks for 32 KB more.
        assertThat(alph[0] & 3).isEqualTo(1);
        int limit = alph.length - 2;
        assertThat(limit).isBetween(SIZE * SIZE / 8, 1024);
        assertOutOfMemory(pam, options, limit);
    }

    @Test
    @DisplayName("Uncompressed alpha that can't get the buffer of the ALPH payload")
    void alphaPayloadWithoutBuffer() {
        // the payload is a header byte and the plane
        assertOutOfMemory(noise(Kind.NOISE_RGBA), "-q 75 -m 4 -alpha_method 0", SIZE * SIZE);
    }

    @Test
    @DisplayName("A lossless stream that can't get its initial buffer")
    void losslessStreamWithoutBuffer() {
        // 2 bytes per pixel, without -hint graph
        assertOutOfMemory(noise(Kind.NOISE_RGB), "-lossless", SIZE * SIZE * 2 - 1);
    }

    @Test
    @DisplayName("A lossless stream that can't grow")
    void losslessStreamThatCannotGrow() throws Exception {
        var pam = noise(Kind.NOISE_RGB);
        int limit = SIZE * SIZE * 2;
        assertThat(RiffChunks.parse(encode(pam, "-lossless")).chunk("VP8L").orElseThrow().size()).isGreaterThan(limit);
        assertOutOfMemory(pam, "-lossless", limit);
    }
}
