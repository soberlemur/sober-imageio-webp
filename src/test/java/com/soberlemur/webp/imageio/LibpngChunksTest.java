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
package com.soberlemur.webp.imageio;

import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.stream.Stream;
import java.util.zip.Deflater;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class LibpngChunksTest {

    private static final byte[] RGB = ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB).getData();
    private static final byte[] GRAY = ICC_Profile.getInstance(ColorSpace.CS_GRAY).getData();
    private static final int FIRST_TAG = 132;

    private static byte[] deflate(byte[] data) {
        var deflater = new Deflater();
        deflater.setInput(data);
        deflater.finish();
        var out = new ByteArrayOutputStream();
        var buffer = new byte[65536];
        while (!deflater.finished()) {
            out.write(buffer, 0, deflater.deflate(buffer));
        }
        deflater.end();
        return out.toByteArray();
    }

    /**
     * @return a zlib header, then the profile as raw deflate blocks, then a block of the invalid type 3
     */
    private static byte[] followedByAnInvalidBlock(byte[] profile) {
        var deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        deflater.setInput(profile);
        var out = new ByteArrayOutputStream();
        out.write(0x78);
        out.write(0x9c);
        var buffer = new byte[65536];
        int size;
        while ((size = deflater.deflate(buffer, 0, buffer.length, Deflater.SYNC_FLUSH)) > 0) {
            out.write(buffer, 0, size);
        }
        deflater.end();
        out.write(0x07);
        out.write(0);
        return out.toByteArray();
    }

    private static byte[] withInt(byte[] profile, int offset, long value) {
        var copy = profile.clone();
        ByteBuffer.wrap(copy).putInt(offset, (int) value);
        return copy;
    }

    private static byte[] withSignature(byte[] profile, int offset, String signature) {
        var copy = profile.clone();
        System.arraycopy(signature.getBytes(StandardCharsets.US_ASCII), 0, copy, offset, 4);
        return copy;
    }

    /**
     * @return the profile with {@code size} bytes and its header saying so
     */
    private static byte[] resized(byte[] profile, int size) {
        return withInt(Arrays.copyOf(profile, size), 0, size);
    }

    private static byte[] read(byte[] profile) {
        return LibpngChunks.iccProfile("profile", deflate(profile), true);
    }

    @Test
    void aValidProfileIsKept() {
        assertThat(read(RGB)).isEqualTo(RGB);
        assertThat(LibpngChunks.iccProfile("profile", deflate(GRAY), false)).isEqualTo(GRAY);
    }

    @Test
    @DisplayName("The colour space must be RGB on a colour image and gray on a grayscale one")
    void theColorSpaceMustMatchTheImage() {
        assertThat(LibpngChunks.iccProfile("profile", deflate(RGB), false)).isNull();
        assertThat(LibpngChunks.iccProfile("profile", deflate(GRAY), true)).isNull();
        assertThat(read(withSignature(RGB, 16, "CMYK"))).isNull();
    }

    static Stream<Arguments> droppedProfiles() {
        return Stream.of(arguments("shorter than its header", resized(RGB, 131)),
                arguments("shorter data than its header says", withInt(RGB, 0, RGB.length + 4)),
                arguments("version 4, not a multiple of 4 bytes", resized(withInt(RGB, 8, 0x04000000L), RGB.length + 2)),
                arguments("tag table longer than the profile", withInt(RGB, 128, 1000)),
                arguments("tag count over the maximum", withInt(RGB, 128, 357_913_931L)),
                arguments("rendering intent 0xffff", withInt(RGB, 64, 0xffff)),
                arguments("no 'acsp' signature", withSignature(RGB, 36, "xxxx")),
                arguments("abstract class", withSignature(RGB, 12, "abst")), arguments("DeviceLink class", withSignature(RGB, 12, "link")),
                arguments("PCS neither XYZ nor Lab", withSignature(RGB, 20, "Luv ")),
                arguments("tag starting past the end", withInt(RGB, FIRST_TAG + 4, RGB.length + 1L)),
                arguments("tag ending past the end", withInt(RGB, FIRST_TAG + 8, RGB.length)),
                arguments("over libpng's chunk limit", resized(RGB, 8_000_004)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void droppedProfiles(String name, byte[] profile) {
        assertThat(read(profile)).isNull();
    }

    static Stream<Arguments> warningsOnly() {
        return Stream.of(arguments("rendering intent 0xfffe", withInt(RGB, 64, 0xfffe)),
                arguments("PCS illuminant other than D50", withInt(RGB, 68, 12345)),
                arguments("NamedColor class", withSignature(RGB, 12, "nmcl")), arguments("unknown class", withSignature(RGB, 12, "zzzz")),
                arguments("Lab PCS", withSignature(RGB, 20, "Lab ")),
                arguments("tag start not a multiple of 4", withInt(RGB, FIRST_TAG + 4, ByteBuffer.wrap(RGB).getInt(FIRST_TAG + 4) + 1L)),
                arguments("tag ending at the end", withInt(withInt(RGB, FIRST_TAG + 4, RGB.length), FIRST_TAG + 8, 0)),
                arguments("version 2, not a multiple of 4 bytes", resized(withInt(RGB, 8, 0x02000000L), RGB.length + 2)),
                arguments("at libpng's chunk limit", resized(RGB, 8_000_000)));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void warningsOnly(String name, byte[] profile) {
        assertThat(read(profile)).isEqualTo(profile);
    }

    @Test
    void theProfileIsAsLongAsItsHeaderSays() {
        assertThat(read(Arrays.copyOf(RGB, RGB.length + 100))).isEqualTo(RGB);
    }

    @Test
    @DisplayName("Once the whole profile is out, libpng ignores the checksum and later zlib errors")
    void theRestOfTheStreamIsNotChecked() {
        var compressed = deflate(RGB);
        assertThat(LibpngChunks.iccProfile("profile", Arrays.copyOf(compressed, compressed.length - 4), true)).isEqualTo(RGB);
        compressed[compressed.length - 1] ^= 1;
        assertThat(LibpngChunks.iccProfile("profile", compressed, true)).isEqualTo(RGB);
        assertThat(LibpngChunks.iccProfile("profile", followedByAnInvalidBlock(RGB), true)).isEqualTo(RGB);
    }

    @Test
    void aBrokenStreamDropsTheProfile() {
        var compressed = deflate(RGB);
        assertThat(LibpngChunks.iccProfile("profile", Arrays.copyOf(compressed, compressed.length / 2), true)).isNull();
        assertThat(LibpngChunks.iccProfile("profile", followedByAnInvalidBlock(Arrays.copyOf(RGB, RGB.length / 2)), true)).isNull();
    }

    @Test
    @DisplayName("A zlib header with a wrong check, a window over 32K or a preset dictionary drops the profile")
    void zlibHeaderErrorsDropTheProfile() {
        var badCheck = deflate(RGB);
        badCheck[1] ^= 1;
        var bigWindow = deflate(RGB);
        bigWindow[0] = (byte) 0x88;
        bigWindow[1] = (byte) (31 - 0x8800 % 31);
        var deflater = new Deflater();
        deflater.setDictionary(new byte[] { 1, 2, 3 });
        deflater.setInput(RGB);
        deflater.finish();
        var dictionary = new byte[RGB.length];
        var dictionarySize = deflater.deflate(dictionary);
        deflater.end();
        assertThat(LibpngChunks.iccProfile("profile", badCheck, true)).isNull();
        assertThat(LibpngChunks.iccProfile("profile", bigWindow, true)).isNull();
        assertThat(LibpngChunks.iccProfile("profile", Arrays.copyOf(dictionary, dictionarySize), true)).isNull();
    }

    @Test
    void theKeywordHas1To79Characters() {
        assertThat(LibpngChunks.iccProfile("", deflate(RGB), true)).isNull();
        assertThat(LibpngChunks.iccProfile("k".repeat(79), deflate(RGB), true)).isEqualTo(RGB);
        assertThat(LibpngChunks.iccProfile("k".repeat(80), deflate(RGB), true)).isNull();
    }

    @Test
    @DisplayName("libpng reads 81 bytes before asking for an 11 byte zlib stream, so a chunk under 92 bytes is dropped")
    void chunksUnder92BytesAreDropped() {
        var compressed = deflate(withInt(resized(RGB, 132), 128, 0));
        var keywordLength = 92 - 2 - compressed.length;
        assertThat(LibpngChunks.iccProfile("k".repeat(keywordLength), compressed, true)).hasSize(132);
        assertThat(LibpngChunks.iccProfile("k".repeat(keywordLength - 1), compressed, true)).isNull();
        assertThat(LibpngChunks.iccProfile("k", new byte[0], true)).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = { "MM", "II", "MM\0*\0\0\0\10", "II*\0\10\0\0\0", "MMjunk" })
    void exifWithAByteOrderMarkIsAccepted(String exif) {
        assertThat(LibpngChunks.exifAccepted(exif.getBytes(StandardCharsets.ISO_8859_1))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "M", "MI", "IM", "mm", "Exif\0\0MM\0*" })
    void exifWithoutAByteOrderMarkIsRejected(String exif) {
        assertThat(LibpngChunks.exifAccepted(exif.getBytes(StandardCharsets.ISO_8859_1))).isFalse();
        assertThat(LibpngChunks.exifAccepted(null)).isFalse();
    }
}
