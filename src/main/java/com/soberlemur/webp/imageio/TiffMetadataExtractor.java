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
 * Contains code adapted from libwebp imageio/tiffdec.c. In this repository libwebp's COPYING, PATENTS and AUTHORS
 * files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.imageio;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import static com.soberlemur.webp.imageio.ForeignMetadata.child;
import static com.soberlemur.webp.imageio.ForeignMetadata.children;
import static com.soberlemur.webp.imageio.ForeignMetadata.metadataCopy;

/**
 * Takes the payloads of the JDK's TIFF metadata, as cwebp's TIFF reader takes them from libtiff: the ICC profile and the
 * XMP packet of the first IFD. EXIF is not taken, as cwebp doesn't extract it from TIFF files. The JDK reader keeps the
 * XMP tag only when unknown tags are read ({@code TIFFImageReadParam.setReadUnknownTags(true)}).
 */
final class TiffMetadataExtractor {

    static final String FORMAT_NAME = "javax_imageio_tiff_image_1.0";

    private static final int TIFFTAG_XMLPACKET = 700;
    private static final int TIFFTAG_ICCPROFILE = 34675;
    private static final int TIFFTAG_EXIFIFD = 34665;

    /**
     * A tag holding metadata.
     */
    private record MetadataTag(int tag, BiConsumer<WebPMetadata, byte[]> store) {
    }

    private static final List<MetadataTag> TIFF_METADATA_MAP = List.of(new MetadataTag(TIFFTAG_ICCPROFILE, WebPMetadata::icc),
            new MetadataTag(TIFFTAG_XMLPACKET, WebPMetadata::xmp));

    private TiffMetadataExtractor() {
        // static helpers only
    }

    /**
     * @param root     the tree of the {@value #FORMAT_NAME} format
     * @param warnings receives the warning C prints when the image has an EXIF IFD
     * @throws IllegalArgumentException if a payload is empty
     * @libwebp imageio/tiffdec.c ExtractMetadataFromTIFF
     */
    static WebPMetadata extractMetadataFromTiff(Node root, Consumer<String> warnings) {
        var metadata = new WebPMetadata();
        var fields = child(root, "TIFFIFD").map(ifd -> children(ifd, "TIFFField")).orElse(List.of());
        for (var entry : TIFF_METADATA_MAP) {
            fields.stream().filter(field -> field.getAttribute("number").equals(Integer.toString(entry.tag()))).findFirst()
                    .flatMap(TiffMetadataExtractor::bytes).ifPresent(data -> entry.store().accept(metadata, metadataCopy(data)));
        }
        if (hasExifIfd(root)) {
            warnings.accept("EXIF extraction from TIFF is unsupported");
        }
        return metadata;
    }

    /**
     * @return true if the IFD points to an EXIF IFD: a field with the pointer, or the IFD the JDK reader read from it
     */
    private static boolean hasExifIfd(Node root) {
        var tag = Integer.toString(TIFFTAG_EXIFIFD);
        return child(root, "TIFFIFD").stream().flatMap(ifd -> Stream.concat(children(ifd, "TIFFField").stream().map(f -> f.getAttribute("number")),
                children(ifd, "TIFFIFD").stream().map(sub -> sub.getAttribute("parentTagNumber")))).anyMatch(tag::equals);
    }

    /**
     * @return the values of an UNDEFINED or BYTE field
     */
    private static Optional<byte[]> bytes(Element field) {
        return child(field, "TIFFUndefined").map(undefined -> parse(undefined.getAttribute("value").split(",")))
                .or(() -> child(field, "TIFFBytes").map(values -> parse(children(values, "TIFFByte").stream().map(v -> v.getAttribute("value"))
                        .toArray(String[]::new))));
    }

    private static byte[] parse(String[] values) {
        var nonEmpty = Arrays.stream(values).filter(v -> !v.isBlank()).toList();
        var bytes = new byte[nonEmpty.size()];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(nonEmpty.get(i).strip());
        }
        return bytes;
    }
}
