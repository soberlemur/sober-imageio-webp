/*
 * Created on 07/12/26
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

import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.io.IOException;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Spliterators;
import java.util.stream.StreamSupport;

import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriter;
import javax.imageio.spi.ImageWriterSpi;
import javax.imageio.stream.ImageOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

class WebPImageWriterSpiTest {

    private final WebPImageWriterSpi spi = new WebPImageWriterSpi();

    private static boolean containsWebPWriter(Iterator<ImageWriter> writers) {
        return StreamSupport.stream(Spliterators.spliteratorUnknownSize(writers, 0), false).anyMatch(WebPImageWriter.class::isInstance);
    }

    @ParameterizedTest
    @ValueSource(strings = { "webp", "WebP", "WEBP" })
    void imageIoFindsTheWriterByFormatName(String name) {
        assertThat(containsWebPWriter(ImageIO.getImageWritersByFormatName(name))).isTrue();
    }

    @Test
    void imageIoFindsTheWriterBySuffixAndMimeType() {
        assertThat(containsWebPWriter(ImageIO.getImageWritersBySuffix("webp"))).isTrue();
        assertThat(containsWebPWriter(ImageIO.getImageWritersByMIMEType("image/webp"))).isTrue();
    }

    @Test
    void theVersionIsTheProjectVersion() {
        var moduleVersion = WebPImageWriterSpi.class.getModule().getDescriptor().rawVersion().orElseThrow();
        assertThat(new WebPImageWriterSpi().getVersion()).isEqualTo(moduleVersion).doesNotContain("${");
    }

    @Test
    void theServiceFileNamesTheProvider() throws IOException {
        var services = Path.of("src", "main", "resources", "META-INF", "services", ImageWriterSpi.class.getName());
        assertThat(Files.readString(services).strip()).isEqualTo(WebPImageWriterSpi.class.getName());
    }

    @Test
    void theModuleProvidesTheService() {
        var descriptor = ModuleFinder.of(Path.of("target", "classes")).find("com.soberlemur.webp").orElseThrow().descriptor();
        assertThat(descriptor.provides()).extracting(ModuleDescriptor.Provides::service, ModuleDescriptor.Provides::providers)
                .contains(tuple(ImageWriterSpi.class.getName(), List.of(WebPImageWriterSpi.class.getName())));
        assertThat(descriptor.exports()).extracting(ModuleDescriptor.Exports::source).contains("com.soberlemur.webp.imageio");
    }

    @Test
    void describesTheFormat() {
        assertThat(spi.getFormatNames()).containsExactly("webp", "WebP", "WEBP");
        assertThat(spi.getFileSuffixes()).containsExactly("webp");
        assertThat(spi.getMIMETypes()).containsExactly("image/webp");
        assertThat(spi.getOutputTypes()).containsExactly(ImageOutputStream.class);
        assertThat(spi.getDescription(Locale.ROOT)).isEqualTo("WebP image writer");
        assertThat(spi.createWriterInstance(null)).isInstanceOf(WebPImageWriter.class)
                .satisfies(writer -> assertThat(writer.getOriginatingProvider()).isSameAs(spi));
    }

    @Test
    void describesTheImageMetadataFormat() {
        assertThat(spi.getNativeImageMetadataFormatName()).isEqualTo(WebPMetadata.NATIVE_FORMAT_NAME);
        assertThat(spi.getImageMetadataFormat(WebPMetadata.NATIVE_FORMAT_NAME)).isSameAs(WebPMetadataFormat.getInstance());
        assertThat(spi.isStandardImageMetadataFormatSupported()).isFalse();
        assertThat(spi.getNativeStreamMetadataFormatName()).isNull();
    }

    @ParameterizedTest
    @EnumSource(ImageKind.class)
    void canEncodeEveryImageKind(ImageKind kind) {
        assertThat(spi.canEncodeImage(kind.create(2, 2, 1))).isTrue();
    }

    @Test
    void cannotEncodeOtherColorSpacesOrFloatSamples() {
        var xyz = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_CIEXYZ), false, false, Transparency.OPAQUE, DataBuffer.TYPE_BYTE);
        var floats = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_sRGB), false, false, Transparency.OPAQUE, DataBuffer.TYPE_FLOAT);
        assertThat(spi.canEncodeImage(new ImageTypeSpecifier(xyz, xyz.createCompatibleSampleModel(1, 1)))).isFalse();
        assertThat(spi.canEncodeImage(new ImageTypeSpecifier(floats, floats.createCompatibleSampleModel(1, 1)))).isFalse();
        assertThat(spi.canEncodeImage(ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_INT_ARGB))).isTrue();
    }

    @Test
    void aNullTypeIsAnIllegalArgument() {
        assertThatThrownBy(() -> spi.canEncodeImage((ImageTypeSpecifier) null)).isInstanceOf(IllegalArgumentException.class);
    }
}
