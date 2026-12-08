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
import java.io.ByteArrayOutputStream;

import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.metadata.IIOMetadataNode;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static com.soberlemur.webp.imageio.MetadataFiles.ascii;
import static com.soberlemur.webp.imageio.MetadataFiles.read;
import static com.soberlemur.webp.imageio.MetadataFiles.tiff;

class TiffMetadataExtractorTest {

    private static final byte[] ICC = { 0, 0, 1, (byte) 200, 'l', 'c', 'm', 's' };
    private static final byte[] XMP = ascii("<x:xmpmeta/>");

    @Test
    void takesTheIccProfileAndTheXmpPacketReadAsAnUnknownTag() throws Exception {
        var metadata = ForeignMetadata.convert(read(tiff(ICC, XMP), true));
        assertThat(metadata.icc()).isEqualTo(ICC);
        assertThat(metadata.xmp()).isEqualTo(XMP);
        assertThat(metadata.exif()).isNull();
    }

    @Test
    void theJdkDropsTheXmpPacketUnlessUnknownTagsAreRead() throws Exception {
        var metadata = ForeignMetadata.convert(read(tiff(ICC, XMP), false));
        assertThat(metadata.icc()).isEqualTo(ICC);
        assertThat(metadata.xmp()).isNull();
    }

    @Test
    void aFileWithoutMetadataGivesNoPayload() throws Exception {
        var out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB), "tiff", out);
        var type = ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_INT_RGB);
        var metadata = new WebPImageWriter(new WebPImageWriterSpi()).convertImageMetadata(read(out.toByteArray()), type, null);
        assertThat(metadata.icc()).isNull();
        assertThat(metadata.xmp()).isNull();
    }

    @Test
    void anEmptyTagIsRejected() {
        var root = new IIOMetadataNode(TiffMetadataExtractor.FORMAT_NAME);
        var ifd = new IIOMetadataNode("TIFFIFD");
        var field = new IIOMetadataNode("TIFFField");
        field.setAttribute("number", "34675");
        var undefined = new IIOMetadataNode("TIFFUndefined");
        undefined.setAttribute("value", "");
        field.appendChild(undefined);
        ifd.appendChild(field);
        root.appendChild(ifd);
        assertThatThrownBy(() -> TiffMetadataExtractor.extractMetadataFromTiff(root)).isInstanceOf(IllegalArgumentException.class);
    }
}
