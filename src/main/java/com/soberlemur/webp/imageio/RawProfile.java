/*
 * Created on 09/12/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2012 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Contains code adapted from libwebp imageio/pngdec.c. In this repository libwebp's COPYING, PATENTS and AUTHORS files
 * are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.imageio;

/**
 * Reads ImageMagick's raw profiles, the text form of EXIF and XMP in PNG files, as cwebp's PNG reader does. The text is
 * the bytes libpng returns, NUL-terminated as a C string.
 */
final class RawProfile {

    private static final int INVALID = Integer.MIN_VALUE;

    /**
     * The result of {@code strtol}: the value and the index of the first character not parsed.
     */
    private record ParsedLong(long value, int end) {
    }

    private RawProfile() {
        // static helpers only
    }

    /**
     * @return the byte at {@code index} of the NUL-terminated string {@code s}: 0 past its end
     */
    private static int at(byte[] s, int index) {
        return index < s.length ? s[index] & 0xff : 0;
    }

    private static boolean isSpace(int c) {
        return c == ' ' || (c >= '\t' && c <= '\r');
    }

    private static int hexDigit(int c) {
        final int digit = c < 128 ? Character.digit(c, 16) : -1;
        return digit < 0 ? INVALID : digit;
    }

    /**
     * {@code strtol(s + start, &end, 10)}, saturated to the {@code long} range as on 64-bit platforms.
     */
    private static ParsedLong strtol(byte[] s, int start) {
        int i = start;
        while (isSpace(at(s, i))) {
            ++i;
        }
        final boolean negative = at(s, i) == '-';
        if (negative || at(s, i) == '+') {
            ++i;
        }
        final int digits = i;
        long value = 0;
        while (at(s, i) >= '0' && at(s, i) <= '9') {
            value = value > (Long.MAX_VALUE - 9) / 10 ? Long.MAX_VALUE : value * 10 + (at(s, i) - '0');
            ++i;
        }
        return i == digits ? new ParsedLong(0, start) : new ParsedLong(negative ? -value : value, i);
    }

    /**
     * {@code strtol(val, &end, 16)} on the two characters {@code c0} and {@code c1}.
     *
     * @return the value, or {@link #INVALID} if {@code end != val + 2}
     */
    private static int strtolHexPair(int c0, int c1) {
        int value = INVALID;
        if (hexDigit(c0) != INVALID && hexDigit(c1) != INVALID) {
            value = hexDigit(c0) * 16 + hexDigit(c1);
        } else if (isSpace(c0) && hexDigit(c1) != INVALID) {
            value = hexDigit(c1);
        } else if ((c0 == '+' || c0 == '-') && hexDigit(c1) != INVALID) {
            value = c0 == '-' ? -hexDigit(c1) : hexDigit(c1);
        }
        return value;
    }

    /**
     * Converts the NUL-terminated {@code hexstring}, which contains 2-byte character representations of hex values, to
     * raw data. {@code hexstring} may contain values consisting of [A-F][a-f][0-9] in pairs, e.g., 7af2..., separated
     * by any number of newlines. On success the raw buffer is returned with its length equivalent to
     * {@code expectedLength}.
     *
     * @return null if the processed length is less than {@code expectedLength} or any character aside from those above
     * is encountered
     * @libwebp imageio/pngdec.c HexStringToBytes
     */
    private static byte[] hexStringToBytes(byte[] hexstring, int start, int expectedLength) {
        final byte[] rawData = new byte[expectedLength];
        int src = start;
        int actualLength = 0;
        boolean valid = true;
        while (valid && actualLength < expectedLength && at(hexstring, src) != '\0') {
            if (at(hexstring, src) != '\n') {
                final int value = strtolHexPair(at(hexstring, src), at(hexstring, src + 1));
                ++src;
                valid = value != INVALID;
                if (valid) {
                    rawData[actualLength++] = (byte) value;
                }
            }
            ++src;
        }
        return actualLength == expectedLength ? rawData : null;
    }

    /**
     * ImageMagick formats 'raw profiles' as {@code '\n<name>\n<length>(%8lu)\n<hex payload>\n'}.
     *
     * @throws IllegalArgumentException if the profile is malformed
     * @libwebp imageio/pngdec.c ProcessRawProfile
     */
    static byte[] processRawProfile(byte[] profile) {
        if (profile.length == 0) {
            throw new IllegalArgumentException("Empty raw profile");
        }
        int src = 0;
        if (at(profile, src) != '\n') {
            throw new IllegalArgumentException("Malformed raw profile, expected '\\n' got '\\x%02X'".formatted(at(profile, src)));
        }
        ++src;
        // skip the profile name and extract the length.
        while (at(profile, src) != '\0' && at(profile, src++) != '\n') {
            // the condition advances past the name
        }
        final ParsedLong expectedLength = strtol(profile, src);
        int end = expectedLength.end();
        if (at(profile, end) != '\n') {
            throw new IllegalArgumentException("Malformed raw profile, expected '\\n' got '\\x%02X'".formatted(at(profile, end)));
        }
        ++end;
        if (expectedLength.value() <= 0 || expectedLength.value() > Integer.MAX_VALUE || expectedLength.value() > profile.length / 2) {
            throw new IllegalArgumentException("Malformed raw profile, invalid length " + expectedLength.value());
        }
        // 'end' now points to the profile payload.
        final int payloadSize = profile.length - end;
        if (expectedLength.value() * 2 - 1 > payloadSize) {
            throw new IllegalArgumentException("Truncated raw profile, expected at least %d hex chars, got %d".formatted(expectedLength.value() * 2 - 1,
                    payloadSize));
        }
        final byte[] payload = hexStringToBytes(profile, end, (int) expectedLength.value());
        if (payload == null) {
            throw new IllegalArgumentException("Malformed raw profile, invalid hex payload");
        }
        return payload;
    }
}
