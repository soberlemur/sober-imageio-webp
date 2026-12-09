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
 * Contains code adapted from libwebp imageio/jpegdec.c. In this repository libwebp's COPYING, PATENTS and AUTHORS
 * files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in LICENSE.
 */
package com.soberlemur.webp.imageio;

import java.awt.color.ICC_Profile;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

import javax.imageio.metadata.IIOMetadataNode;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

import static com.soberlemur.webp.imageio.ForeignMetadata.child;
import static com.soberlemur.webp.imageio.ForeignMetadata.children;
import static com.soberlemur.webp.imageio.ForeignMetadata.metadataCopy;
import static com.soberlemur.webp.imageio.ForeignMetadata.userBytes;
import static java.util.Objects.requireNonNullElse;

/**
 * Takes the payloads of the JDK's JPEG metadata, as cwebp's JPEG reader takes them from the APP1 and APP2 markers. The
 * JDK keeps these markers as {@code unknown} nodes of the marker sequence, in file order, except that it reassembles
 * the ICC profile into an {@code app2ICC} node when the file has a JFIF marker. That profile is taken from the JDK's
 * {@link ICC_Profile}, which returned the bytes of the file for every profile tested, and the JDK reader has already
 * rejected corrupt segments when it read the pixels.
 */
final class JpegMetadataExtractor {

    static final String FORMAT_NAME = "javax_imageio_jpeg_image_1.0";

    private static final int JPEG_APP1 = 0xe1;
    private static final int JPEG_APP2 = 0xe2;
    // ICC.1:2010-12 (4.3.0.0) Annex B.4 Embedding ICC Profiles in JPEG files
    private static final byte[] ICCP_SIGNATURE = "ICC_PROFILE\0".getBytes(StandardCharsets.US_ASCII);  // signature includes '\0'
    private static final int ICCP_SKIP_LENGTH = 14;  // signature + seq & count

    /**
     * A JPEG marker kept by the reader, with its data.
     */
    private record SavedMarker(int marker, byte[] data) {

        boolean startsWith(byte[] signature) {
            return data.length >= signature.length && Arrays.equals(data, 0, signature.length, signature, 0, signature.length);
        }
    }

    /**
     * A metadata marker: its data starts with the signature, followed by the payload.
     */
    private record MetadataMarker(int marker, byte[] signature, Function<WebPMetadata, byte[]> payload, BiConsumer<WebPMetadata, byte[]> store) {

        /**
         * @return the signature up to its NUL, as C prints it
         */
        String name() {
            var text = new String(signature, StandardCharsets.US_ASCII);
            return text.substring(0, text.indexOf('\0'));
        }
    }

    private static final List<MetadataMarker> JPEG_METADATA_MAP = List.of(
            // Exif 2.2 Section 4.7.2 Interoperability Structure of APP1 ...
            new MetadataMarker(JPEG_APP1, "Exif\0\0".getBytes(StandardCharsets.US_ASCII), WebPMetadata::exif, WebPMetadata::exif),
            // XMP Specification Part 3 Section 3 Embedding XMP Metadata ... #JPEG
            new MetadataMarker(JPEG_APP1, "http://ns.adobe.com/xap/1.0/\0".getBytes(StandardCharsets.US_ASCII), WebPMetadata::xmp,
                    WebPMetadata::xmp));

    private JpegMetadataExtractor() {
        // static helpers only
    }

    /**
     * @param root     the tree of the {@value #FORMAT_NAME} format
     * @param warnings receives the warnings C prints
     * @throws IllegalArgumentException if the ICC profile segments are corrupt
     * @libwebp imageio/jpegdec.c ExtractMetadataFromJPEG
     */
    static WebPMetadata extractMetadataFromJpeg(Node root, Consumer<String> warnings) {
        var metadata = new WebPMetadata();
        var markers = savedMarkers(root);
        // Treat ICC profiles separately as they may be segmented and out of order.
        storeIccp(markers, metadata);
        if (metadata.icc() == null) {
            metadata.icc(jfifIccProfile(root));
        }
        for (var marker : markers) {
            for (var entry : JPEG_METADATA_MAP) {
                if (marker.marker() == entry.marker() && marker.data().length > entry.signature().length && marker.startsWith(entry.signature())) {
                    storeMarker(marker, entry, metadata, warnings);
                }
            }
        }
        return metadata;
    }

    private static void storeMarker(SavedMarker marker, MetadataMarker entry, WebPMetadata metadata, Consumer<String> warnings) {
        if (entry.payload().apply(metadata) == null) {
            entry.store().accept(metadata, metadataCopy(Arrays.copyOfRange(marker.data(), entry.signature().length, marker.data().length)));
        } else {
            warnings.accept("Ignoring additional '%s' marker".formatted(entry.name()));
        }
    }

    /**
     * The APP1 and APP2 markers that libjpeg saves for cwebp ({@code SaveMetadataMarkers}).
     */
    private static List<SavedMarker> savedMarkers(Node root) {
        return child(root, "markerSequence").map(sequence -> children(sequence, "unknown")).orElse(List.of()).stream().map(JpegMetadataExtractor::savedMarker)
                .filter(m -> m.marker() == JPEG_APP1 || m.marker() == JPEG_APP2).toList();
    }

    private static SavedMarker savedMarker(Element unknown) {
        return new SavedMarker(Integer.parseInt(unknown.getAttribute("MarkerTag")), requireNonNullElse(userBytes(unknown), new byte[0]));
    }

    /**
     * @return the profile the JDK reassembled from the APP2 markers of a file with a JFIF marker, or null
     */
    private static byte[] jfifIccProfile(Node root) {
        return child(root, "JPEGvariety").flatMap(variety -> child(variety, "app0JFIF")).flatMap(jfif -> child(jfif, "app2ICC"))
                .filter(IIOMetadataNode.class::isInstance).map(icc -> ((IIOMetadataNode) icc).getUserObject()).filter(ICC_Profile.class::isInstance)
                .map(p -> ((ICC_Profile) p).getData()).orElse(null);
    }

    /**
     * Extracts the ICC profile segments from {@code markers}, reassembling and storing them in {@code metadata}.
     *
     * @throws IllegalArgumentException for corrupt profiles
     * @libwebp imageio/jpegdec.c StoreICCP
     */
    private static void storeIccp(List<SavedMarker> markers, WebPMetadata metadata) {
        int expectedCount = 0;
        int actualCount = 0;
        int seqMax = 0;
        final byte[][] iccpSegments = new byte[255][];
        for (var marker : markers) {
            if (marker.marker() == JPEG_APP2 && marker.data().length > ICCP_SKIP_LENGTH && marker.startsWith(ICCP_SIGNATURE)) {
                // ICC_PROFILE\0<seq><count>; 'seq' starts at 1.
                final int seq = marker.data()[ICCP_SIGNATURE.length] & 0xff;
                final int count = marker.data()[ICCP_SIGNATURE.length + 1] & 0xff;
                final int segmentSize = marker.data().length - ICCP_SKIP_LENGTH;
                if (segmentSize == 0 || count == 0 || seq == 0) {
                    throw new IllegalArgumentException(
                            "[ICCP] size (%d) / count (%d) / sequence number (%d) cannot be 0!".formatted(segmentSize, count, seq));
                }
                if (expectedCount == 0) {
                    expectedCount = count;
                } else if (expectedCount != count) {
                    throw new IllegalArgumentException("[ICCP] Inconsistent segment count (%d / %d)!".formatted(expectedCount, count));
                }
                if (iccpSegments[seq - 1] != null) {
                    throw new IllegalArgumentException("[ICCP] Duplicate segment number (%d)!".formatted(seq));
                }
                iccpSegments[seq - 1] = Arrays.copyOfRange(marker.data(), ICCP_SKIP_LENGTH, marker.data().length);
                seqMax = Math.max(seqMax, seq);
                ++actualCount;
            }
        }
        if (actualCount > 0) {
            if (seqMax != actualCount) {
                throw new IllegalArgumentException("[ICCP] Discontinuous segments, expected: %d actual: %d!".formatted(actualCount, seqMax));
            }
            if (expectedCount != actualCount) {
                throw new IllegalArgumentException("[ICCP] Segment count: %d does not match expected: %d!".formatted(actualCount, expectedCount));
            }
            // The segments are stored by sequence number, so they are already sorted as C sorts them.
            var iccp = new ByteArrayOutputStream();
            for (int i = 0; i < seqMax; ++i) {
                iccp.writeBytes(iccpSegments[i]);
            }
            metadata.icc(iccp.toByteArray());
        }
    }
}
