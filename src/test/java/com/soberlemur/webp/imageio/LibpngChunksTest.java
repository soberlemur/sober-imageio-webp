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

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static com.soberlemur.webp.imageio.IccProfiles.GRAY;
import static com.soberlemur.webp.imageio.IccProfiles.RGB;
import static com.soberlemur.webp.imageio.IccProfiles.TAG_COUNT;
import static com.soberlemur.webp.imageio.IccProfiles.deflate;
import static com.soberlemur.webp.imageio.IccProfiles.followedByAnInvalidBlock;
import static com.soberlemur.webp.imageio.IccProfiles.resized;
import static com.soberlemur.webp.imageio.IccProfiles.withInt;
import static com.soberlemur.webp.imageio.IccProfiles.withSignature;
import static org.assertj.core.api.Assertions.assertThat;

class LibpngChunksTest {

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

    @ParameterizedTest(name = "{0}")
    @MethodSource("com.soberlemur.webp.imageio.IccProfiles#dropped")
    void droppedProfiles(String name, byte[] profile) {
        assertThat(read(profile)).isNull();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("com.soberlemur.webp.imageio.IccProfiles#warningsOnly")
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

    @ParameterizedTest(name = "{0}")
    @MethodSource("com.soberlemur.webp.imageio.IccProfiles#zlibHeaderErrors")
    @DisplayName("A zlib header with a wrong check, a window over 32K or a preset dictionary drops the profile")
    void zlibHeaderErrorsDropTheProfile(String name, byte[] compressed) {
        assertThat(LibpngChunks.iccProfile("profile", compressed, true)).isNull();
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
        var compressed = deflate(withInt(resized(RGB, 132), TAG_COUNT, 0));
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
