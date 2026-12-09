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
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import static com.soberlemur.webp.imageio.ForeignMetadata.child;
import static com.soberlemur.webp.imageio.ForeignMetadata.children;
import static com.soberlemur.webp.imageio.ForeignMetadata.metadataCopy;
import static com.soberlemur.webp.imageio.ForeignMetadata.userBytes;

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

    private static final List<TextualMetadata> PNG_METADATA_MAP = List.of(
            // https://exiftool.org/TagNames/PNG.html#TextualData
            // See also: ExifTool on CPAN.
            new TextualMetadata("Raw profile type exif", RawProfile::processRawProfile, WebPMetadata::exif, WebPMetadata::exif),
            new TextualMetadata("Raw profile type xmp", RawProfile::processRawProfile, WebPMetadata::xmp, WebPMetadata::xmp),
            // Exiftool puts exif data in APP1 chunk, too.
            new TextualMetadata("Raw profile type APP1", RawProfile::processRawProfile, WebPMetadata::exif, WebPMetadata::exif),
            // ImageMagick uses lowercase app1.
            new TextualMetadata("Raw profile type app1", RawProfile::processRawProfile, WebPMetadata::exif, WebPMetadata::exif),
            // XMP Specification Part 3, Section 3 #PNG
            new TextualMetadata("XML:com.adobe.xmp", ForeignMetadata::metadataCopy, WebPMetadata::xmp, WebPMetadata::xmp));

    private PngMetadataExtractor() {
        // static helpers only
    }

    /**
     * @param root     the tree of the {@value #FORMAT_NAME} format
     * @param warnings receives the warnings cwebp and libpng print
     * @throws IllegalArgumentException if a payload is empty or a raw profile is malformed
     * @libwebp imageio/pngdec.c ExtractMetadataFromPNG
     */
    static WebPMetadata extractMetadataFromPng(Node root, Consumer<String> warnings) {
        var metadata = new WebPMetadata();
        // Look for an 'eXIf' tag. Preference is given to this tag as it's newer than the TextualData tags.
        child(root, "UnknownChunks").map(chunks -> children(chunks, "UnknownChunk")).orElse(List.of()).stream()
                .filter(chunk -> chunk.getAttribute("type").equals("eXIf")).map(ForeignMetadata::userBytes)
                .forEach(exif -> storeExif(exif, metadata, warnings));
        // Look for EXIF / XMP metadata.
        for (var text : texts(root)) {
            PNG_METADATA_MAP.stream().filter(entry -> text.key().equals(entry.name())).findFirst()
                    .ifPresent(entry -> storeText(entry, text, metadata, warnings));
        }
        // Look for an ICC profile. libpng needs the IHDR chunk to read it.
        final var color = child(root, "IHDR").map(ihdr -> COLOR_TYPES.contains(ihdr.getAttribute("colorType")));
        child(root, "iCCP").flatMap(iccp -> color.map(c -> iccProfile(iccp, c, warnings))).ifPresent(profile -> metadata.icc(metadataCopy(profile)));
        return metadata;
    }

    /**
     * Stores the first {@code eXIf} chunk libpng accepts.
     */
    private static void storeExif(byte[] exif, WebPMetadata metadata, Consumer<String> warnings) {
        var accepted = LibpngChunks.exifAccepted(exif);
        if (accepted && metadata.exif() == null) {
            metadata.exif(metadataCopy(exif));
        } else if (accepted) {
            warnings.accept("Ignoring additional eXIf");
        } else {
            warnings.accept("Ignoring invalid eXIf chunk, which libpng rejects");
        }
    }

    private static void storeText(TextualMetadata entry, Text text, WebPMetadata metadata, Consumer<String> warnings) {
        if (entry.payload().apply(metadata) == null) {
            entry.store().accept(metadata, process(entry, text));
        } else {
            warnings.accept("Ignoring additional '%s'".formatted(text.key()));
        }
    }

    /**
     * @return the profile, or null if libpng drops it
     */
    private static byte[] iccProfile(Element iccp, boolean color, Consumer<String> warnings) {
        final var compressed = userBytes(iccp);
        final var profile = LibpngChunks.iccProfile(iccp.getAttribute("profileName"), compressed == null ? new byte[0] : compressed, color);
        if (profile == null) {
            warnings.accept("Ignoring the ICC profile of the iCCP chunk, which libpng rejects");
        }
        return profile;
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

}
