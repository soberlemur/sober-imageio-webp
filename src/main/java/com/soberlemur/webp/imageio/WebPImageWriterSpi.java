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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Locale;
import java.util.Properties;

import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriter;
import javax.imageio.spi.ImageWriterSpi;
import javax.imageio.stream.ImageOutputStream;

import static java.util.Objects.requireNonNull;

/**
 * Service provider of {@link WebPImageWriter}, registered for the format names {@code webp}, {@code WebP} and
 * {@code WEBP}, the suffix {@code webp} and the MIME type {@code image/webp}. The native image metadata format is
 * {@link WebPMetadata}'s.
 */
public final class WebPImageWriterSpi extends ImageWriterSpi {

    private static final String VENDOR = "Sober Lemur S.r.l.";
    private static final String VERSION = version();
    private static final String[] NAMES = { "webp", "WebP", "WEBP" };
    private static final String[] SUFFIXES = { "webp" };
    private static final String[] MIME_TYPES = { "image/webp" };

    public WebPImageWriterSpi() {
        super(VENDOR, VERSION, NAMES, SUFFIXES, MIME_TYPES, WebPImageWriter.class.getName(), new Class<?>[] { ImageOutputStream.class }, null,
                false, null, null, null, null, false, WebPMetadata.NATIVE_FORMAT_NAME, WebPMetadataFormat.class.getName(), null, null);
    }

    /**
     * @return true for RGB and gray images with integer samples of up to 16 bits, indexed or not
     */
    @Override
    public boolean canEncodeImage(ImageTypeSpecifier type) {
        if (type == null) {
            throw new IllegalArgumentException("type == null");
        }
        return PixelFormat.of(type.getColorModel(), type.getSampleModel()).isPresent();
    }

    @Override
    public ImageWriter createWriterInstance(Object extension) {
        return new WebPImageWriter(this);
    }

    @Override
    public String getDescription(Locale locale) {
        return "WebP image writer";
    }

    /**
     * @return the project version, which the build writes in {@code version.properties}
     */
    private static String version() {
        var properties = new Properties();
        try (var in = WebPImageWriterSpi.class.getResourceAsStream("version.properties")) {
            properties.load(requireNonNull(in, "version.properties"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return properties.getProperty("version");
    }
}
