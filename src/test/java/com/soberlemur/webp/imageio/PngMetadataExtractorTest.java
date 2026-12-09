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

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.imageio.ImageTypeSpecifier;
import javax.imageio.metadata.IIOMetadataNode;
import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static com.soberlemur.webp.imageio.IccProfiles.RGB;
import static com.soberlemur.webp.imageio.IccProfiles.deflate;
import static com.soberlemur.webp.imageio.MetadataFiles.PNG_FORMAT;
import static com.soberlemur.webp.imageio.MetadataFiles.ascii;
import static com.soberlemur.webp.imageio.MetadataFiles.png;
import static com.soberlemur.webp.imageio.MetadataFiles.read;
import static com.soberlemur.webp.imageio.PngChunks.exif;
import static com.soberlemur.webp.imageio.PngChunks.iccp;
import static com.soberlemur.webp.imageio.PngChunks.ihdr;
import static com.soberlemur.webp.imageio.PngChunks.rawProfile;
import static com.soberlemur.webp.imageio.PngChunks.text;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PngMetadataExtractorTest {

    private final List<String> warnings = new ArrayList<>();

    private static final byte[] EXIF = ascii("MM\0*\0\0\0\10\0\0");
    private static final String XMP = "<x:xmpmeta xmlns:x='adobe:ns:meta/'>è</x:xmpmeta>";

    /**
     * @return the payloads of a tree with these chunks, and an RGB IHDR chunk unless they have one
     */
    private WebPMetadata extract(IIOMetadataNode... chunks) {
        var root = new IIOMetadataNode(PNG_FORMAT);
        if (Arrays.stream(chunks).noneMatch(chunk -> chunk.getNodeName().equals("IHDR"))) {
            root.appendChild(ihdr("RGB"));
        }
        for (var chunk : chunks) {
            root.appendChild(chunk);
        }
        return PngMetadataExtractor.extractMetadataFromPng(root, warnings::add);
    }

    @Test
    void takesTheExifIccAndXmpOfAPngFile() throws Exception {
        var file = png(root -> {
            root.appendChild(iccp(deflate(RGB)));
            root.appendChild(text("iTXt", "XML:com.adobe.xmp", XMP));
            root.appendChild(exif(EXIF));
        });
        var type = ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_INT_RGB);
        var metadata = new WebPImageWriter(new WebPImageWriterSpi()).convertImageMetadata(read(file), type, null);
        assertThat(metadata.exif()).isEqualTo(EXIF);
        assertThat(metadata.icc()).isEqualTo(RGB);
        assertThat(metadata.xmp()).isEqualTo(XMP.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void rawProfilesAreDecoded() throws Exception {
        var file = png(root -> {
            root.appendChild(text("tEXt", "Raw profile type exif", rawProfile("exif", RGB)));
            root.appendChild(text("zTXt", "Raw profile type xmp", rawProfile("xmp", EXIF)));
        });
        var metadata = PngMetadataExtractor.extractMetadataFromPng(read(file).getAsTree(PNG_FORMAT), warnings::add);
        assertThat(metadata.exif()).isEqualTo(RGB);
        assertThat(metadata.xmp()).isEqualTo(EXIF);
    }

    @ParameterizedTest
    @ValueSource(strings = { "Raw profile type APP1", "Raw profile type app1" })
    void app1ProfilesHoldExif(String keyword) {
        assertThat(extract(text("tEXt", keyword, rawProfile("APP1", EXIF))).exif()).isEqualTo(EXIF);
    }

    @Test
    void theExifChunkIsPreferredAndTheFirstTextWins() {
        // the JDK tree has one tEXt node with an entry per chunk
        var tEXt = text("tEXt", "Raw profile type exif", rawProfile("exif", RGB));
        tEXt.appendChild(text("tEXt", "XML:com.adobe.xmp", "second").getFirstChild());
        var metadata = extract(exif(EXIF), text("iTXt", "XML:com.adobe.xmp", "first"), tEXt);
        assertThat(metadata.exif()).isEqualTo(EXIF);
        assertThat(metadata.xmp()).isEqualTo(ascii("first"));
        assertThat(warnings).containsExactly("Ignoring additional 'Raw profile type exif'", "Ignoring additional 'XML:com.adobe.xmp'");
    }

    @Test
    void hexPairsAreParsedAsStrtolParsesThem() {
        // newlines between pairs are skipped; strtol accepts upper case, a leading space and a sign
        var metadata = extract(text("tEXt", "Raw profile type exif", "\nexif\n       4\n4D\n\n 4-1+f\n"));
        assertThat(metadata.exif()).containsExactly(0x4d, 0x04, 0xff, 0x0f);
    }

    @Test
    void aCorruptIccProfileIsIgnored() {
        assertThat(extract(iccp(new byte[] { 1, 2, 3 })).icc()).isNull();
        assertThat(extract(iccp(Arrays.copyOf(deflate(RGB), 20))).icc()).isNull();
        assertThat(warnings).containsOnly("Ignoring the ICC profile of the iCCP chunk, which libpng rejects").hasSize(2);
    }

    @ParameterizedTest
    @CsvSource({ "RGB, true", "Palette, true", "RGBAlpha, true", "Grayscale, false", "GrayAlpha, false" })
    void anRgbProfileNeedsAColorImage(String colorType, boolean kept) {
        assertThat(extract(ihdr(colorType), iccp(deflate(RGB))).icc()).isEqualTo(kept ? RGB : null);
    }

    @Test
    @DisplayName("Without the IHDR chunk there is no colour type, and libpng reads no profile")
    void theProfileNeedsTheIhdrChunk() {
        var root = new IIOMetadataNode(PNG_FORMAT);
        root.appendChild(iccp(deflate(RGB)));
        assertThat(PngMetadataExtractor.extractMetadataFromPng(root, warnings::add).icc()).isNull();
    }

    @Test
    @DisplayName("An eXIf chunk libpng rejects is skipped, and the next one is taken")
    void exifChunksLibpngRejectsAreSkipped() {
        assertThat(extract(exif(new byte[0])).exif()).isNull();
        var chunks = exif(ascii("XX\0*"));
        chunks.appendChild(exif(EXIF).getFirstChild());
        chunks.appendChild(exif(EXIF).getFirstChild());
        assertThat(extract(chunks).exif()).isEqualTo(EXIF);
        assertThat(warnings).containsExactly("Ignoring invalid eXIf chunk, which libpng rejects", "Ignoring invalid eXIf chunk, which libpng rejects",
                "Ignoring additional eXIf");
    }

    @Test
    @DisplayName("Texts end at their first NUL, as libpng stores them as C strings")
    void textsEndAtTheirFirstNul() {
        assertThat(extract(text("iTXt", "XML:com.adobe.xmp", "<x/>\0tail")).xmp()).isEqualTo(ascii("<x/>"));
        assertThat(extract(text("tEXt", "Raw profile type exif", "\nexif\n 1\n4d\n\0garbage")).exif()).containsExactly(0x4d);
        assertThatThrownBy(() -> extract(text("tEXt", "XML:com.adobe.xmp", "\0<x/>"))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Failed to process");
    }

    @Test
    @DisplayName("Plain DOM nodes carry no data, so their iCCP and eXIf chunks are too short for libpng")
    void plainDomNodesCarryNoData() throws Exception {
        var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().newDocument();
        var root = document.createElement(PNG_FORMAT);
        var ihdr = document.createElement("IHDR");
        ihdr.setAttribute("colorType", "RGB");
        root.appendChild(ihdr);
        root.appendChild(document.createElement("iCCP"));
        var chunk = document.createElement("UnknownChunk");
        chunk.setAttribute("type", "eXIf");
        root.appendChild(document.createElement("UnknownChunks")).appendChild(chunk);
        var metadata = PngMetadataExtractor.extractMetadataFromPng(root, warnings::add);
        assertThat(metadata.icc()).isNull();
        assertThat(metadata.exif()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = { "exif\n 2\n0102\n", "\nexif\n 2 \n0102\n", "\nexif\n 0\n\n", "\nexif\n -2\n0102\n", "\nexif\n 9\n0102\n",
            "\nexif\n 3\n0102\n", "\nexif\n 3\n0102", "\nexif\n 2\n01x2\n", "\nexif\n 2\n0x02\n", "\nexif\n 2\n01\r\n02\n", "\nexif\n" })
    void malformedRawProfilesAreRejected(String profile) {
        assertThatThrownBy(() -> extract(text("tEXt", "Raw profile type exif", profile))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Failed to process: 'Raw profile type exif'");
    }

    @Test
    void anEmptyXmpTextIsRejected() {
        assertThatThrownBy(() -> extract(text("iTXt", "XML:com.adobe.xmp", ""))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Failed to process");
    }
}
