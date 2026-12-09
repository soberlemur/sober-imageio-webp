/*
 * Created on 08/12/26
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

import java.util.Arrays;
import java.util.List;

import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.MemoryWriter;
import com.soberlemur.webp.internal.bits.TestWriters;
import com.soberlemur.webp.testing.CwebpArgs;
import com.soberlemur.webp.testing.MetadataReferences;
import com.soberlemur.webp.testing.ReferenceEncodes;
import com.soberlemur.webp.testing.RiffChunks;
import com.soberlemur.webp.testing.RiffChunks.Chunk;
import com.soberlemur.webp.testing.TestImages;
import com.soberlemur.webp.testing.TestImages.Kind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.soberlemur.webp.WebPEncodingError.BAD_WRITE;
import static com.soberlemur.webp.WebPEncodingError.FILE_TOO_BIG;
import static com.soberlemur.webp.internal.FormatConstants.ALPHA_FLAG;
import static com.soberlemur.webp.internal.FormatConstants.EXIF_FLAG;
import static com.soberlemur.webp.internal.FormatConstants.ICCP_FLAG;
import static com.soberlemur.webp.internal.FormatConstants.XMP_FLAG;
import static com.soberlemur.webp.internal.riff.MetadataWriter.METADATA_ALL;
import static com.soberlemur.webp.internal.riff.MetadataWriter.METADATA_EXIF;
import static com.soberlemur.webp.internal.riff.MetadataWriter.METADATA_ICC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataWriterTest {

    private static final int WIDTH = 19;
    private static final int HEIGHT = 11;
    private static final Metadata PAYLOADS = new Metadata(new byte[] { 'M', 'M', 0, 42 }, new byte[] { 1, 2, 3 }, new byte[] { '<', 'x', '/', '>', ' ' });

    private static byte[] encode(Kind kind, String options) throws Exception {
        return ReferenceEncodes.encode(TestImages.create(kind, WIDTH, HEIGHT, 3), CwebpArgs.parse(List.of(options.split(" "))));
    }

    private static byte[] write(byte[] webp, Metadata metadata, int keep) throws Exception {
        return MetadataReferences.withMetadata(webp, WIDTH, HEIGHT, metadata, keep);
    }

    private static MemoryWriter image(byte[] webp) {
        var image = new MemoryWriter();
        image.write(webp, 0, webp.length);
        return image;
    }

    private static List<String> fourCcs(RiffChunks riff) {
        return riff.chunks().stream().map(Chunk::fourCc).toList();
    }

    private static int le24(byte[] data, int offset) {
        return (data[offset] & 0xff) | (data[offset + 1] & 0xff) << 8 | (data[offset + 2] & 0xff) << 16;
    }

    private static int flags(RiffChunks riff) {
        return riff.chunk("VP8X").orElseThrow().payload()[0];
    }

    @Test
    void withoutPayloadsTheFileIsUnchanged() throws Exception {
        var webp = encode(Kind.GRADIENT_RGB, "-lossless");
        assertThat(write(webp, new Metadata(null, null, null), METADATA_ALL)).isEqualTo(webp);
        assertThat(write(webp, new Metadata(new byte[0], new byte[0], new byte[0]), METADATA_ALL)).isEqualTo(webp);
        assertThat(write(webp, PAYLOADS, 0)).isEqualTo(webp);
    }

    @Test
    void losslessGetsAVp8xChunkAndTheExtendedLayout() throws Exception {
        var webp = encode(Kind.GRADIENT_RGB, "-lossless");
        var file = write(webp, PAYLOADS, METADATA_ALL);
        var riff = RiffChunks.parse(file);
        assertThat(fourCcs(riff)).containsExactly("VP8X", "ICCP", "VP8L", "EXIF", "XMP ");
        assertThat(flags(riff)).isEqualTo(ICCP_FLAG | EXIF_FLAG | XMP_FLAG);
        var vp8x = riff.chunk("VP8X").orElseThrow().payload();
        assertThat(le24(vp8x, 4)).isEqualTo(WIDTH - 1);
        assertThat(le24(vp8x, 7)).isEqualTo(HEIGHT - 1);
        assertThat(riff.riffSize()).isEqualTo(file.length - 8);
        assertThat(riff.chunk("VP8L").orElseThrow().payload()).isEqualTo(RiffChunks.parse(webp).chunk("VP8L").orElseThrow().payload());
        assertThat(riff.chunk("ICCP").orElseThrow().payload()).isEqualTo(PAYLOADS.iccp());
        assertThat(riff.chunk("EXIF").orElseThrow().payload()).isEqualTo(PAYLOADS.exif());
        assertThat(riff.chunk("XMP ").orElseThrow().payload()).isEqualTo(PAYLOADS.xmp());
    }

    @Test
    void losslessAlphaIsReadFromTheVp8lHeader() throws Exception {
        var riff = RiffChunks.parse(write(encode(Kind.GRADIENT_RGBA, "-lossless"), PAYLOADS, METADATA_EXIF));
        assertThat(fourCcs(riff)).containsExactly("VP8X", "VP8L", "EXIF");
        assertThat(flags(riff)).isEqualTo(ALPHA_FLAG | EXIF_FLAG);
    }

    @Test
    void lossyWithoutAlphaGetsAVp8xChunk() throws Exception {
        var riff = RiffChunks.parse(write(encode(Kind.GRADIENT_RGB, "-q 75"), PAYLOADS, METADATA_ICC));
        assertThat(fourCcs(riff)).containsExactly("VP8X", "ICCP", "VP8 ");
        assertThat(flags(riff)).isEqualTo(ICCP_FLAG);
    }

    @Test
    void theFlagsOfAnExistingVp8xChunkAreUpdated() throws Exception {
        var webp = encode(Kind.GRADIENT_RGBA, "-q 75");
        var file = write(webp, PAYLOADS, METADATA_ALL);
        var riff = RiffChunks.parse(file);
        assertThat(fourCcs(riff)).containsExactly("VP8X", "ICCP", "ALPH", "VP8 ", "EXIF", "XMP ");
        assertThat(flags(riff)).isEqualTo(ALPHA_FLAG | ICCP_FLAG | EXIF_FLAG | XMP_FLAG);
        assertThat(riff.riffSize()).isEqualTo(file.length - 8);
    }

    @Test
    void oddPayloadsArePadded() throws Exception {
        var file = write(encode(Kind.GRADIENT_RGB, "-lossless"), PAYLOADS, METADATA_ALL);
        var riff = RiffChunks.parse(file);
        assertThat(riff.chunk("ICCP").orElseThrow().size()).isEqualTo(3);
        assertThat(riff.chunk("XMP ").orElseThrow().size()).isEqualTo(5);
        assertThat(file.length % 2).isZero();
        assertThat(file[file.length - 1]).isZero();
        assertThat(Arrays.copyOfRange(file, file.length - 6, file.length - 1)).isEqualTo(PAYLOADS.xmp());
    }

    @Test
    void anInputShorterThanTheHeadersIsRejected() {
        assertThatThrownBy(() -> write(new byte[19], PAYLOADS, METADATA_ALL)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("Metadata that takes the RIFF payload past the container limit fails with FILE_TOO_BIG, and nothing is written")
    void theContainerLimitIsChecked() throws Exception {
        var webp = encode(Kind.GRADIENT_RGB, "-lossless");
        var exif = new Metadata(PAYLOADS.exif(), null, null);
        // as cwebp counts it: the RIFF payload of the image and the EXIF chunk, without the VP8X chunk
        long payload = webp.length - 8 + 8 + PAYLOADS.exif().length;
        var file = new MemoryWriter();
        assertThatThrownBy(() -> new MetadataWriter(file, payload - 1).writeWebPWithMetadata(WIDTH, HEIGHT, image(webp), exif, METADATA_ALL))
                .isInstanceOfSatisfying(WebPEncodingException.class, e -> assertThat(e.error()).isEqualTo(FILE_TOO_BIG));
        assertThat(file.size()).isZero();

        new MetadataWriter(file, payload).writeWebPWithMetadata(WIDTH, HEIGHT, image(webp), exif, METADATA_ALL);
        assertThat(Arrays.copyOf(file.mem(), file.size())).isEqualTo(write(webp, exif, METADATA_ALL));
    }

    @ParameterizedTest(name = "{0} bytes short")
    @ValueSource(ints = { 1, 6, 100 })
    @DisplayName("An output that can't take the file fails with BAD_WRITE")
    void aFailedWriteIsABadWrite(int missing) throws Exception {
        var webp = encode(Kind.GRADIENT_RGB, "-lossless");
        // 1 byte short fails on the padding of the XMP chunk, 6 on its payload
        var file = TestWriters.memoryWriter(write(webp, PAYLOADS, METADATA_ALL).length - missing);
        assertThatThrownBy(() -> new MetadataWriter(file).writeWebPWithMetadata(WIDTH, HEIGHT, image(webp), PAYLOADS, METADATA_ALL))
                .isInstanceOfSatisfying(WebPEncodingException.class, e -> assertThat(e.error()).isEqualTo(BAD_WRITE));
    }
}
