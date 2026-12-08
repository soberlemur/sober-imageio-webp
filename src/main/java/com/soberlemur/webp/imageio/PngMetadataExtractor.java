/*
 * Created on 08/12/26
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

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import javax.imageio.metadata.IIOMetadataNode;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import static com.soberlemur.webp.imageio.ForeignMetadata.child;
import static com.soberlemur.webp.imageio.ForeignMetadata.children;
import static com.soberlemur.webp.imageio.ForeignMetadata.metadataCopy;

/**
 * Takes the payloads of the JDK's PNG metadata, as cwebp's PNG reader takes them from libpng: the {@code eXIf} chunk
 * (an unknown chunk for the JDK), the textual profiles and the {@code iCCP} profile. The {@code eXIf} and {@code iCCP}
 * chunks go through the checks of libpng 1.6.43 ({@link LibpngChunks}), and a text ends at its first NUL, as libpng
 * stores texts as C strings. Two differences come from the JDK tree: it merges the chunks before and after the image
 * data, which libpng returns in two passes, and it groups the texts by chunk type ({@code iTXt}, {@code tEXt},
 * {@code zTXt}) where libpng returns them in file order.
 */
final class PngMetadataExtractor {

    static final String FORMAT_NAME = "javax_imageio_png_1.0";

    private static final int INVALID = Integer.MIN_VALUE;
    // the IHDR colour types with the colour bit, PNG_COLOR_MASK_COLOR
    private static final Set<String> COLOR_TYPES = Set.of("RGB", "Palette", "RGBAlpha");

    /**
     * A text keyword holding metadata, and how its text becomes the payload.
     */
    private record TextualMetadata(String name, UnaryOperator<byte[]> process, Function<WebPMetadata, byte[]> payload,
                                   BiConsumer<WebPMetadata, byte[]> store) {
    }

    /**
     * A text of the tree: its keyword and its text as the bytes libpng returns.
     */
    private record Text(String key, byte[] text) {
    }

    /**
     * The result of {@code strtol}: the value and the index of the first character not parsed.
     */
    private record ParsedLong(long value, int end) {
    }

    private static final List<TextualMetadata> PNG_METADATA_MAP = List.of(
            // https://exiftool.org/TagNames/PNG.html#TextualData
            // See also: ExifTool on CPAN.
            new TextualMetadata("Raw profile type exif", PngMetadataExtractor::processRawProfile, WebPMetadata::exif, WebPMetadata::exif),
            new TextualMetadata("Raw profile type xmp", PngMetadataExtractor::processRawProfile, WebPMetadata::xmp, WebPMetadata::xmp),
            // Exiftool puts exif data in APP1 chunk, too.
            new TextualMetadata("Raw profile type APP1", PngMetadataExtractor::processRawProfile, WebPMetadata::exif, WebPMetadata::exif),
            // ImageMagick uses lowercase app1.
            new TextualMetadata("Raw profile type app1", PngMetadataExtractor::processRawProfile, WebPMetadata::exif, WebPMetadata::exif),
            // XMP Specification Part 3, Section 3 #PNG
            new TextualMetadata("XML:com.adobe.xmp", ForeignMetadata::metadataCopy, WebPMetadata::xmp, WebPMetadata::xmp));

    private PngMetadataExtractor() {
        // static helpers only
    }

    /**
     * @param root the tree of the {@value #FORMAT_NAME} format
     * @throws IllegalArgumentException if a payload is empty or a raw profile is malformed
     * @libwebp imageio/pngdec.c ExtractMetadataFromPNG
     */
    static WebPMetadata extractMetadataFromPng(Node root) {
        var metadata = new WebPMetadata();
        // Look for an 'eXIf' tag. Preference is given to this tag as it's newer than the TextualData tags. An additional
        // eXIf is ignored, with a warning in C, and so is one libpng rejects.
        child(root, "UnknownChunks").map(chunks -> children(chunks, "UnknownChunk")).orElse(List.of()).stream()
                .filter(chunk -> chunk.getAttribute("type").equals("eXIf")).map(PngMetadataExtractor::userBytes).filter(LibpngChunks::exifAccepted)
                .findFirst().ifPresent(exif -> metadata.exif(metadataCopy(exif)));
        // Look for EXIF / XMP metadata.
        for (var text : texts(root)) {
            PNG_METADATA_MAP.stream().filter(entry -> text.key().equals(entry.name())).findFirst().ifPresent(entry -> {
                // an additional text is ignored, with a warning in C
                if (entry.payload().apply(metadata) == null) {
                    entry.store().accept(metadata, process(entry, text));
                }
            });
        }
        // Look for an ICC profile. libpng needs the IHDR chunk to read it.
        final var color = child(root, "IHDR").map(ihdr -> COLOR_TYPES.contains(ihdr.getAttribute("colorType")));
        child(root, "iCCP").flatMap(iccp -> color.map(c -> iccProfile(iccp, c))).ifPresent(profile -> metadata.icc(metadataCopy(profile)));
        return metadata;
    }

    /**
     * @return the profile, or null if libpng drops it
     */
    private static byte[] iccProfile(Element iccp, boolean color) {
        final var compressed = userBytes(iccp);
        return LibpngChunks.iccProfile(iccp.getAttribute("profileName"), compressed == null ? new byte[0] : compressed, color);
    }

    private static byte[] process(TextualMetadata entry, Text text) {
        try {
            return entry.process().apply(text.text());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Failed to process: '%s': %s".formatted(text.key(), e.getMessage()), e);
        }
    }

    private static List<Text> texts(Node root) {
        return Stream.of(texts(root, "iTXt", "text", StandardCharsets.UTF_8), texts(root, "tEXt", "value", StandardCharsets.ISO_8859_1),
                texts(root, "zTXt", "text", StandardCharsets.ISO_8859_1)).flatMap(List::stream).toList();
    }

    private static List<Text> texts(Node root, String chunk, String textAttribute, Charset charset) {
        return child(root, chunk).map(texts -> children(texts, chunk + "Entry")).orElse(List.of()).stream()
                .map(entry -> new Text(entry.getAttribute("keyword"), cString(entry.getAttribute(textAttribute)).getBytes(charset))).toList();
    }

    /**
     * @return {@code text} up to its first NUL: libpng stores texts as C strings, where the JDK keeps the whole chunk
     */
    private static String cString(String text) {
        var nul = text.indexOf('\0');
        return nul < 0 ? text : text.substring(0, nul);
    }

    private static byte[] userBytes(Element element) {
        return element instanceof IIOMetadataNode node && node.getUserObject() instanceof byte[] bytes ? bytes : null;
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
    private static byte[] processRawProfile(byte[] profile) {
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
