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

import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.MemoryWriter;
import com.soberlemur.webp.internal.bits.Vp8lBitWriter;
import com.soberlemur.webp.testing.Golden;
import com.soberlemur.webp.testing.Harness;
import com.soberlemur.webp.testing.RiffChunks;
import com.soberlemur.webp.testing.TestImages;
import com.soberlemur.webp.testing.TestImages.Kind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.function.Predicate;

import static com.soberlemur.webp.internal.FormatConstants.CHUNK_HEADER_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.TAG_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.VP8X_CHUNK_SIZE;
import static com.soberlemur.webp.internal.FormatConstants.VP8_FRAME_HEADER_SIZE;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Rebuilds files encoded by libwebp from their chunk payloads with {@link RiffWriter} and requires identical bytes: the
 * container layer (RIFF size, chunk headers, VP8X flags, ALPH and VP8L padding, VP8 frame header) matches libwebp.
 */
class ContainerReferenceTest {

    enum Case {
        LOSSLESS_1X1(Kind.NOISE_RGBA, 1, 1, "-lossless"),
        LOSSLESS_3X5(Kind.NOISE_RGB, 3, 5, "-lossless"),
        LOSSLESS_16X16(Kind.NOISE_RGBA, 16, 16, "-lossless"),
        LOSSLESS_33X17(Kind.GRADIENT_RGBA, 33, 17, "-lossless", "-q", "100", "-m", "6"),
        LOSSLESS_64X64(Kind.NOISE_RGB, 64, 64, "-lossless", "-z", "0"),
        LOSSY_1X1(Kind.NOISE_RGB, 1, 1, "-q", "75"),
        LOSSY_16X16(Kind.NOISE_RGB, 16, 16, "-q", "75"),
        LOSSY_33X17(Kind.GRADIENT_RGB, 33, 17, "-q", "30", "-m", "6"),
        LOSSY_ALPHA_16X16(Kind.NOISE_RGBA, 16, 16, "-q", "75"),
        LOSSY_ALPHA_33X17(Kind.GRADIENT_RGBA, 33, 17, "-q", "75", "-alpha_q", "50"),
        LOSSY_RAW_ALPHA_4X4(Kind.NOISE_RGBA, 4, 4, "-alpha_method", "0"),
        LOSSY_RAW_ALPHA_5X3(Kind.NOISE_RGBA, 5, 3, "-alpha_method", "0");

        private final Kind kind;
        private final int width;
        private final int height;
        private final String[] options;

        Case(Kind kind, int width, int height, String... options) {
            this.kind = kind;
            this.width = width;
            this.height = height;
            this.options = options;
        }

        String goldenFile() {
            return "container/" + name().toLowerCase() + ".webp";
        }

        byte[] golden() {
            return Golden.bytes(goldenFile());
        }
    }

    @ParameterizedTest
    @EnumSource(Case.class)
    void rebuildsLibwebpContainers(Case testCase) throws WebPEncodingException {
        var file = testCase.golden();
        var chunks = RiffChunks.parse(file);
        var rebuilt = chunks.chunk("VP8L").isPresent() ? rebuildLossless(chunks) : rebuildLossy(chunks);
        assertThat(rebuilt).isEqualTo(file);
    }

    @Test
    @DisplayName("The golden files cover odd and even VP8L and ALPH chunk sizes")
    void goldenFilesCoverPadding() {
        var cases = Arrays.stream(Case.values()).map(c -> RiffChunks.parse(c.golden())).toList();
        Predicate<Long> odd = size -> (size & 1) == 1;
        for (var fourCc : new String[] { "VP8L", "ALPH" }) {
            var sizes = cases.stream().flatMap(c -> c.chunk(fourCc).stream()).map(RiffChunks.Chunk::size).toList();
            assertThat(sizes).as(fourCc + " sizes").anyMatch(odd).anyMatch(odd.negate());
        }
    }

    private static byte[] rebuildLossless(RiffChunks chunks) throws WebPEncodingException {
        var payload = chunks.chunk("VP8L").orElseThrow().payload();
        var bw = new Vp8lBitWriter();
        bw.init(0);
        for (int i = 1; i < payload.length; i++) {
            bw.putBits(payload[i] & 0xff, 8);
        }
        var writer = new MemoryWriter();
        new RiffWriter(writer).writeImage(bw);
        return Arrays.copyOf(writer.mem(), writer.size());
    }

    private static byte[] rebuildLossy(RiffChunks chunks) throws WebPEncodingException {
        var vp8 = chunks.chunk("VP8 ").orElseThrow();
        var alpha = chunks.chunk("ALPH");
        var frame = vp8.payload();
        int bits = (frame[0] & 0xff) | (frame[1] & 0xff) << 8 | (frame[2] & 0xff) << 16;
        int width = (frame[6] & 0xff) | (frame[7] & 0xff) << 8;
        int height = (frame[8] & 0xff) | (frame[9] & 0xff) << 8;
        boolean hasAlpha = alpha.isPresent();
        int alphaSize = alpha.map(a -> a.payload().length).orElse(0);
        // the RIFF size as VP8EncWrite computes it
        long riffSize = TAG_SIZE + CHUNK_HEADER_SIZE + vp8.size();
        if (hasAlpha) {
            riffSize += CHUNK_HEADER_SIZE + VP8X_CHUNK_SIZE + CHUNK_HEADER_SIZE + alphaSize + (alphaSize & 1);
        }
        assertThat(riffSize).isEqualTo(chunks.riffSize());
        var writer = new MemoryWriter();
        var riff = new RiffWriter(writer);
        riff.putWebPHeaders(new LossyHeaders(width, height, hasAlpha, alpha.map(RiffChunks.Chunk::payload).orElse(null),
                alphaSize, (bits >> 1) & 7, bits >>> 5, vp8.size(), riffSize));
        var partitions = Arrays.copyOfRange(frame, VP8_FRAME_HEADER_SIZE, frame.length);
        riff.write(partitions, partitions.length);
        return Arrays.copyOf(writer.mem(), writer.size());
    }

    @Tag("regenerate")
    @Test
    void regenerateGolden(@TempDir Path tmp) throws IOException, InterruptedException {
        var harness = Harness.require();
        for (var testCase : Case.values()) {
            var pam = tmp.resolve(testCase.name() + ".pam");
            TestImages.create(testCase.kind, testCase.width, testCase.height, testCase.ordinal()).write(pam);
            var target = Golden.source(testCase.goldenFile());
            Files.createDirectories(target.getParent());
            var args = new String[testCase.options.length + 3];
            args[0] = "encode";
            args[1] = pam.toString();
            args[2] = target.toString();
            System.arraycopy(testCase.options, 0, args, 3, testCase.options.length);
            harness.run("webp_harness", args);
        }
    }
}
