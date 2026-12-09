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
 * Contains code adapted from libwebp imageio/metadata.c. In this repository libwebp's COPYING, PATENTS and AUTHORS
 * files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.imageio;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.stream.Stream;

import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Converts the image metadata of the JDK's JPEG, PNG and TIFF plugins to {@link WebPMetadata}, taking the payloads
 * cwebp's readers take from the same files (libwebp imageio/jpegdec.c, pngdec.c and tiffdec.c).
 */
final class ForeignMetadata {

    private static final Map<String, BiFunction<Node, Consumer<String>, WebPMetadata>> EXTRACTORS = Map.of( //
            JpegMetadataExtractor.FORMAT_NAME, JpegMetadataExtractor::extractMetadataFromJpeg, //
            PngMetadataExtractor.FORMAT_NAME, PngMetadataExtractor::extractMetadataFromPng, //
            TiffMetadataExtractor.FORMAT_NAME, TiffMetadataExtractor::extractMetadataFromTiff);

    private ForeignMetadata() {
        // static helpers only
    }

    /**
     * @param warnings receives what cwebp warns about while reading the metadata
     * @return the payloads of {@code metadata}, from the first of its formats that is supported, or null if none is
     * @throws IllegalArgumentException where cwebp fails to read the metadata of the file
     */
    static WebPMetadata convert(IIOMetadata metadata, Consumer<String> warnings) {
        return metadata instanceof WebPMetadata webp ? webp.copy() : extract(metadata, warnings);
    }

    private static WebPMetadata extract(IIOMetadata metadata, Consumer<String> warnings) {
        var formats = Stream.concat(Stream.ofNullable(metadata.getNativeMetadataFormatName()),
                Stream.ofNullable(metadata.getExtraMetadataFormatNames()).flatMap(Arrays::stream));
        return formats.filter(EXTRACTORS::containsKey).findFirst()
                .map(format -> EXTRACTORS.get(format).apply(metadata.getAsTree(format), warnings)).orElse(null);
    }

    /**
     * @return a copy of {@code metadata}
     * @throws IllegalArgumentException if {@code metadata} is null or empty, where C fails
     * @libwebp imageio/metadata.c MetadataCopy
     */
    static byte[] metadataCopy(byte[] metadata) {
        if (metadata == null || metadata.length == 0) {
            throw new IllegalArgumentException("Empty metadata payload");
        }
        return metadata.clone();
    }

    /**
     * @return the child elements of {@code parent} named {@code name}, in document order
     */
    static List<Element> children(Node parent, String name) {
        return Stream.iterate(parent.getFirstChild(), node -> node != null, Node::getNextSibling).filter(Element.class::isInstance)
                .map(Element.class::cast).filter(e -> e.getNodeName().equals(name)).toList();
    }

    /**
     * @return the {@code byte[]} user object of {@code element}, or null if it has none
     */
    static byte[] userBytes(Element element) {
        return element instanceof IIOMetadataNode node && node.getUserObject() instanceof byte[] bytes ? bytes : null;
    }

    /**
     * @return the first child element of {@code parent} named {@code name}
     */
    static Optional<Element> child(Node parent, String name) {
        return children(parent, name).stream().findFirst();
    }
}
