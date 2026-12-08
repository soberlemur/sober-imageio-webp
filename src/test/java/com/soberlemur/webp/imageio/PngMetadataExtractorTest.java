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
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.zip.Deflater;

import javax.imageio.ImageTypeSpecifier;
import javax.imageio.metadata.IIOMetadataNode;
import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static com.soberlemur.webp.imageio.MetadataFiles.PNG_FORMAT;
import static com.soberlemur.webp.imageio.MetadataFiles.ascii;
import static com.soberlemur.webp.imageio.MetadataFiles.png;
import static com.soberlemur.webp.imageio.MetadataFiles.read;

class PngMetadataExtractorTest {

    private static final byte[] EXIF = ascii("MM\0*\0\0\0\10\0\0");
    private static final String XMP = "<x:xmpmeta xmlns:x='adobe:ns:meta/'>è</x:xmpmeta>";
    private static final byte[] ICC = ICC_Profile.getInstance(ColorSpace.CS_LINEAR_RGB).getData();

    private static IIOMetadataNode node(String name, Object userObject) {
        var node = new IIOMetadataNode(name);
        node.setUserObject(userObject);
        return node;
    }

    private static IIOMetadataNode exif(byte[] exif) {
        var chunks = new IIOMetadataNode("UnknownChunks");
        var chunk = node("UnknownChunk", exif);
        chunk.setAttribute("type", "eXIf");
        chunks.appendChild(chunk);
        return chunks;
    }

    private static IIOMetadataNode iccp(byte[] compressed) {
        var iccp = node("iCCP", compressed);
        iccp.setAttribute("profileName", "profile");
        iccp.setAttribute("compressionMethod", "deflate");
        return iccp;
    }

    private static IIOMetadataNode ihdr(String colorType) {
        var ihdr = new IIOMetadataNode("IHDR");
        ihdr.setAttribute("colorType", colorType);
        return ihdr;
    }

    private static byte[] deflate(byte[] data) {
        var deflater = new Deflater();
        deflater.setInput(data);
        deflater.finish();
        var buffer = new byte[data.length + 64];
        var size = deflater.deflate(buffer);
        deflater.end();
        return Arrays.copyOf(buffer, size);
    }

    /**
     * @return a tEXt, zTXt or iTXt chunk with one text, with the attributes the JDK writer needs
     */
    private static IIOMetadataNode text(String chunk, String keyword, String text) {
        var container = new IIOMetadataNode(chunk);
        var entry = new IIOMetadataNode(chunk + "Entry");
        entry.setAttribute("keyword", keyword);
        entry.setAttribute(chunk.equals("tEXt") ? "value" : "text", text);
        entry.setAttribute("compressionMethod", chunk.equals("iTXt") ? "0" : "deflate");
        entry.setAttribute("compressionFlag", "FALSE");
        entry.setAttribute("languageTag", "");
        entry.setAttribute("translatedKeyword", "");
        container.appendChild(entry);
        return container;
    }

    /**
     * @return the payload as ImageMagick writes a raw profile: '\n<name>\n<length>(%8lu)\n<hex payload>\n'
     */
    private static String rawProfile(String name, byte[] payload) {
        var hex = new StringBuilder(HexFormat.of().formatHex(payload));
        for (int i = 72; i < hex.length(); i += 73) {
            hex.insert(i, '\n');
        }
        return "\n%s\n%8d\n%s\n".formatted(name, payload.length, hex);
    }

    /**
     * @return the payloads of a tree with these chunks, and an RGB IHDR chunk unless they have one
     */
    private static WebPMetadata extract(IIOMetadataNode... chunks) {
        var root = new IIOMetadataNode(PNG_FORMAT);
        if (Arrays.stream(chunks).noneMatch(chunk -> chunk.getNodeName().equals("IHDR"))) {
            root.appendChild(ihdr("RGB"));
        }
        for (var chunk : chunks) {
            root.appendChild(chunk);
        }
        return PngMetadataExtractor.extractMetadataFromPng(root);
    }

    @Test
    void takesTheExifIccAndXmpOfAPngFile() throws Exception {
        var file = png(root -> {
            root.appendChild(iccp(deflate(ICC)));
            root.appendChild(text("iTXt", "XML:com.adobe.xmp", XMP));
            root.appendChild(exif(EXIF));
        });
        var type = ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_INT_RGB);
        var metadata = new WebPImageWriter(new WebPImageWriterSpi()).convertImageMetadata(read(file), type, null);
        assertThat(metadata.exif()).isEqualTo(EXIF);
        assertThat(metadata.icc()).isEqualTo(ICC);
        assertThat(metadata.xmp()).isEqualTo(XMP.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void rawProfilesAreDecoded() throws Exception {
        var file = png(root -> {
            root.appendChild(text("tEXt", "Raw profile type exif", rawProfile("exif", ICC)));
            root.appendChild(text("zTXt", "Raw profile type xmp", rawProfile("xmp", EXIF)));
        });
        var metadata = PngMetadataExtractor.extractMetadataFromPng(read(file).getAsTree(PNG_FORMAT));
        assertThat(metadata.exif()).isEqualTo(ICC);
        assertThat(metadata.xmp()).isEqualTo(EXIF);
    }

    @ParameterizedTest
    @ValueSource(strings = { "Raw profile type APP1", "Raw profile type app1" })
    void app1ProfilesHoldExif(String keyword) {
        assertThat(extract(text("tEXt", keyword, rawProfile("APP1", EXIF))).exif()).isEqualTo(EXIF);
    }

    @Test
    void theExifChunkIsPreferredAndTheFirstTextWins() {
        var metadata = extract(exif(EXIF), text("iTXt", "XML:com.adobe.xmp", "first"), text("tEXt", "Raw profile type exif", rawProfile("exif", ICC)),
                text("tEXt", "XML:com.adobe.xmp", "second"));
        assertThat(metadata.exif()).isEqualTo(EXIF);
        assertThat(metadata.xmp()).isEqualTo(ascii("first"));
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
        assertThat(extract(iccp(Arrays.copyOf(deflate(ICC), 20))).icc()).isNull();
    }

    @ParameterizedTest
    @CsvSource({ "RGB, true", "Palette, true", "RGBAlpha, true", "Grayscale, false", "GrayAlpha, false" })
    void anRgbProfileNeedsAColorImage(String colorType, boolean kept) {
        assertThat(extract(ihdr(colorType), iccp(deflate(ICC))).icc()).isEqualTo(kept ? ICC : null);
    }

    @Test
    @DisplayName("Without the IHDR chunk there is no colour type, and libpng reads no profile")
    void theProfileNeedsTheIhdrChunk() {
        var root = new IIOMetadataNode(PNG_FORMAT);
        root.appendChild(iccp(deflate(ICC)));
        assertThat(PngMetadataExtractor.extractMetadataFromPng(root).icc()).isNull();
    }

    @Test
    @DisplayName("An eXIf chunk libpng rejects is skipped, and the next one is taken")
    void exifChunksLibpngRejectsAreSkipped() {
        assertThat(extract(exif(new byte[0])).exif()).isNull();
        var chunks = exif(ascii("XX\0*"));
        chunks.appendChild(exif(EXIF).getFirstChild());
        assertThat(extract(chunks).exif()).isEqualTo(EXIF);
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
        var metadata = PngMetadataExtractor.extractMetadataFromPng(root);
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
