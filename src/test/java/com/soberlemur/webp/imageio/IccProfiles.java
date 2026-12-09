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
package com.soberlemur.webp.imageio;

import java.awt.color.ColorSpace;
import java.awt.color.ICC_Profile;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.stream.Stream;
import java.util.zip.Deflater;

import org.junit.jupiter.params.provider.Arguments;

import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * ICC profiles and {@code iCCP} streams for the tests of libpng's checks.
 */
final class IccProfiles {

    static final byte[] RGB = ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB).getData();
    static final byte[] GRAY = ICC_Profile.getInstance(ColorSpace.CS_GRAY).getData();
    /** offset of the tag count, followed by the tag table */
    static final int TAG_COUNT = 128;
    private static final int FIRST_TAG = TAG_COUNT + 4;

    private IccProfiles() {
        // static helpers only
    }

    static byte[] deflate(byte[] data) {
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
    static byte[] followedByAnInvalidBlock(byte[] profile) {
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

    static byte[] withInt(byte[] profile, int offset, long value) {
        var copy = profile.clone();
        ByteBuffer.wrap(copy).putInt(offset, (int) value);
        return copy;
    }

    static byte[] withSignature(byte[] profile, int offset, String signature) {
        var copy = profile.clone();
        System.arraycopy(signature.getBytes(StandardCharsets.US_ASCII), 0, copy, offset, 4);
        return copy;
    }

    /**
     * @return the profile with {@code size} bytes and its header saying so
     */
    static byte[] resized(byte[] profile, int size) {
        return withInt(Arrays.copyOf(profile, size), 0, size);
    }

    /**
     * @return named RGB profiles libpng drops
     */
    static Stream<Arguments> dropped() {
        return Stream.of(arguments("shorter than its header", resized(RGB, 131)),
                arguments("shorter data than its header says", withInt(RGB, 0, RGB.length + 4)),
                arguments("version 4, not a multiple of 4 bytes", resized(withInt(RGB, 8, 0x04000000L), RGB.length + 2)),
                arguments("tag table longer than the profile", withInt(RGB, TAG_COUNT, 1000)),
                arguments("tag count over the maximum", withInt(RGB, TAG_COUNT, 357_913_931L)),
                arguments("rendering intent 0xffff", withInt(RGB, 64, 0xffff)),
                arguments("no 'acsp' signature", withSignature(RGB, 36, "xxxx")),
                arguments("abstract class", withSignature(RGB, 12, "abst")), arguments("DeviceLink class", withSignature(RGB, 12, "link")),
                arguments("PCS neither XYZ nor Lab", withSignature(RGB, 20, "Luv ")),
                arguments("tag starting past the end", withInt(RGB, FIRST_TAG + 4, RGB.length + 1L)),
                arguments("tag ending past the end", withInt(RGB, FIRST_TAG + 8, RGB.length)),
                arguments("over libpng's chunk limit", resized(RGB, 8_000_004)));
    }

    /**
     * @return named RGB profiles libpng only warns about, and keeps
     */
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

    /**
     * @return named compressed {@link #RGB} profiles whose zlib header libpng rejects
     */
    static Stream<Arguments> zlibHeaderErrors() {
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
        return Stream.of(arguments("wrong header check", badCheck), arguments("window over 32K", bigWindow),
                arguments("preset dictionary", Arrays.copyOf(dictionary, dictionarySize)));
    }
}
