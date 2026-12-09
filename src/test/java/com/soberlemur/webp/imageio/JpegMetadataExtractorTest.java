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
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.imageio.ImageTypeSpecifier;
import javax.imageio.metadata.IIOMetadataNode;
import javax.xml.parsers.DocumentBuilderFactory;

import com.soberlemur.webp.imageio.MetadataFiles.Segment;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.soberlemur.webp.imageio.MetadataFiles.APP1;
import static com.soberlemur.webp.imageio.MetadataFiles.APP2;
import static com.soberlemur.webp.imageio.MetadataFiles.ascii;
import static com.soberlemur.webp.imageio.MetadataFiles.concat;
import static com.soberlemur.webp.imageio.MetadataFiles.iccSegment;
import static com.soberlemur.webp.imageio.MetadataFiles.jpeg;
import static com.soberlemur.webp.imageio.MetadataFiles.read;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JpegMetadataExtractorTest {

    private final List<String> warnings = new ArrayList<>();

    private static final byte[] EXIF = ascii("MM\0*\0\0\0\10\0\0");
    private static final byte[] XMP = ascii("<x:xmpmeta xmlns:x='adobe:ns:meta/'/>");
    private static final byte[] ICC = ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB).getData();
    private static final Segment EXIF_SEGMENT = new Segment(APP1, concat(ascii("Exif\0\0"), EXIF));
    private static final Segment XMP_SEGMENT = new Segment(APP1, concat(ascii("http://ns.adobe.com/xap/1.0/\0"), XMP));

    private static WebPMetadata convert(byte[] jpeg) throws Exception {
        var type = ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_INT_RGB);
        return new WebPImageWriter(new WebPImageWriterSpi()).convertImageMetadata(read(jpeg), type, null);
    }

    /**
     * @return the native tree the JDK builds for a file without JFIF marker, which keeps the segments as unknown markers
     */
    private WebPMetadata extract(Segment... segments) {
        var root = new IIOMetadataNode(JpegMetadataExtractor.FORMAT_NAME);
        root.appendChild(new IIOMetadataNode("JPEGvariety"));
        var sequence = new IIOMetadataNode("markerSequence");
        for (var segment : segments) {
            var unknown = new IIOMetadataNode("unknown");
            unknown.setAttribute("MarkerTag", Integer.toString(segment.marker()));
            unknown.setUserObject(segment.data());
            sequence.appendChild(unknown);
        }
        root.appendChild(sequence);
        return JpegMetadataExtractor.extractMetadataFromJpeg(root, warnings::add);
    }

    private static byte[] part(int from, int to) {
        return Arrays.copyOfRange(ICC, from, to);
    }

    @Test
    void takesTheExifXmpAndIccMarkersOfAJfifFile() throws Exception {
        var metadata = convert(jpeg(true, EXIF_SEGMENT, XMP_SEGMENT, iccSegment(1, 2, part(0, 200)), iccSegment(2, 2, part(200, ICC.length))));
        assertThat(metadata.exif()).isEqualTo(EXIF);
        assertThat(metadata.xmp()).isEqualTo(XMP);
        assertThat(metadata.icc()).isEqualTo(ICC);
    }

    @Test
    void reassemblesTheIccSegmentsOfAFileWithoutJfifInSequenceOrder() throws Exception {
        var metadata = convert(jpeg(false, iccSegment(3, 3, part(300, ICC.length)), iccSegment(1, 3, part(0, 100)), XMP_SEGMENT,
                iccSegment(2, 3, part(100, 300))));
        assertThat(metadata.icc()).isEqualTo(ICC);
        assertThat(metadata.xmp()).isEqualTo(XMP);
        assertThat(metadata.exif()).isNull();
    }

    @Test
    void theFirstMarkerOfEachKindIsTaken() throws Exception {
        var second = new Segment(APP1, concat(ascii("Exif\0\0"), ascii("II*\0")));
        assertThat(convert(jpeg(false, EXIF_SEGMENT, second)).exif()).isEqualTo(EXIF);
    }

    @Test
    void anAdditionalMarkerIsIgnoredWithCwebpsWarning() {
        var second = new Segment(APP1, concat(ascii("Exif\0\0"), ascii("II*\0")));
        assertThat(extract(EXIF_SEGMENT, second).exif()).isEqualTo(EXIF);
        assertThat(warnings).containsExactly("Ignoring additional 'Exif' marker");
    }

    @Test
    void markersWithoutPayloadOrOfAnotherKindAreIgnored() {
        var metadata = extract(new Segment(APP1, ascii("Exif\0\0")), new Segment(APP2, concat(ascii("Exif\0\0"), EXIF)),
                new Segment(0xed, concat(ascii("http://ns.adobe.com/xap/1.0/\0"), XMP)), new Segment(APP2, ascii("ICC_PROFILE\0\1\1")));
        assertThat(metadata.exif()).isNull();
        assertThat(metadata.xmp()).isNull();
        assertThat(metadata.icc()).isNull();
    }

    @Test
    @DisplayName("Plain DOM nodes carry no data, so their markers are empty")
    void plainDomNodesCarryNoData() throws Exception {
        var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        var root = document.createElement(JpegMetadataExtractor.FORMAT_NAME);
        var unknown = document.createElement("unknown");
        unknown.setAttribute("MarkerTag", "225");
        root.appendChild(document.createElement("markerSequence")).appendChild(unknown);
        var icc = document.createElement("app2ICC");
        root.appendChild(document.createElement("JPEGvariety")).appendChild(document.createElement("app0JFIF")).appendChild(icc);
        var metadata = JpegMetadataExtractor.extractMetadataFromJpeg(root, warnings::add);
        assertThat(metadata.exif()).isNull();
        assertThat(metadata.icc()).isNull();
    }

    @Test
    void aFileWithoutMetadataGivesNoPayload() throws Exception {
        var metadata = convert(jpeg(true));
        assertThat(metadata.exif()).isNull();
        assertThat(metadata.xmp()).isNull();
        assertThat(metadata.icc()).isNull();
    }

    @Test
    @DisplayName("Corrupt ICC segments are rejected (the JDK reader rejects them too, when it reads the pixels)")
    void corruptIccSegmentsAreRejected() {
        assertThatThrownBy(() -> extract(iccSegment(0, 1, part(0, 10)))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cannot be 0");
        assertThatThrownBy(() -> extract(iccSegment(1, 0, part(0, 10)))).hasMessageContaining("cannot be 0");
        assertThatThrownBy(() -> extract(iccSegment(1, 2, part(0, 10)), iccSegment(2, 3, part(10, 20))))
                .hasMessageContaining("Inconsistent segment count");
        assertThatThrownBy(() -> extract(iccSegment(1, 2, part(0, 10)), iccSegment(1, 2, part(10, 20))))
                .hasMessageContaining("Duplicate segment number");
        assertThatThrownBy(() -> extract(iccSegment(1, 3, part(0, 10)), iccSegment(3, 3, part(10, 20))))
                .hasMessageContaining("Discontinuous segments");
        assertThatThrownBy(() -> extract(iccSegment(1, 3, part(0, 10)), iccSegment(2, 3, part(10, 20))))
                .hasMessageContaining("does not match expected");
    }
}
