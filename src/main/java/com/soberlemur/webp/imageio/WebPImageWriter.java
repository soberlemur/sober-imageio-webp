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

import javax.imageio.IIOException;
import javax.imageio.IIOImage;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.spi.ImageWriterSpi;
import javax.imageio.stream.ImageOutputStream;

import com.soberlemur.webp.WebPConfig;
import com.soberlemur.webp.WebPEncodingError;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.MemoryWriter;
import com.soberlemur.webp.internal.encode.WebPEncoder;
import com.soberlemur.webp.internal.picture.ArgbPicture;

import static com.soberlemur.webp.internal.encode.WebPEncoder.WEBP_MAX_DIMENSION;

/**
 * Writes one image as a WebP file, encoded like cwebp encodes the same pixels. The settings come from a
 * {@link WebPWriteParam}; any other {@link ImageWriteParam} is converted with {@link WebPWriteParam#from}.
 * <ul>
 * <li>Input: any {@link java.awt.image.RenderedImage} or {@link java.awt.image.Raster} with RGB or gray samples of up
 * to 16 bits, indexed or not, with or without (premultiplied) alpha. Samples are not colour managed.</li>
 * <li>The source region and subsampling are applied. Source bands are applied to {@code Raster} input only. The
 * destination offset and type are ignored.</li>
 * <li>Metadata is ignored, and the metadata methods return {@code null}.</li>
 * <li>The file is encoded in memory, then written with one call at the current stream position. The stream is neither
 * flushed nor closed, and nothing is written when the encoding fails or is aborted.</li>
 * <li>Width and height must be at most 16383 pixels.</li>
 * <li>Lossy encoding is not available yet and throws {@link UnsupportedOperationException}.</li>
 * </ul>
 */
public final class WebPImageWriter extends ImageWriter {

    public WebPImageWriter(ImageWriterSpi originatingProvider) {
        super(originatingProvider);
    }

    @Override
    public WebPWriteParam getDefaultWriteParam() {
        return new WebPWriteParam(getLocale());
    }

    @Override
    public IIOMetadata getDefaultStreamMetadata(ImageWriteParam param) {
        return null;
    }

    @Override
    public IIOMetadata getDefaultImageMetadata(ImageTypeSpecifier imageType, ImageWriteParam param) {
        return null;
    }

    @Override
    public IIOMetadata convertStreamMetadata(IIOMetadata inData, ImageWriteParam param) {
        return null;
    }

    @Override
    public IIOMetadata convertImageMetadata(IIOMetadata inData, ImageTypeSpecifier imageType, ImageWriteParam param) {
        return null;
    }

    @Override
    public boolean canWriteRasters() {
        return true;
    }

    @Override
    public void write(IIOMetadata streamMetadata, IIOImage image, ImageWriteParam param) throws IOException {
        var stream = outputStream();
        if (image == null) {
            throw new IllegalArgumentException("image == null");
        }
        var webpParam = webpParam(param);
        var config = webpParam.effectiveConfig();
        var source = image.hasRaster() ? ImageSource.of(image.getRaster(), webpParam.getSourceBands()) : ImageSource.of(image.getRenderedImage());
        var region = SourceRegion.of(source.bounds(), webpParam);
        requireEncodableSize(region);
        clearAbortRequest();
        processImageStarted(0);
        var writer = new MemoryWriter();
        // a listener may abort from imageStarted, before any pixel is converted
        var completed = !abortRequested() && encode(config, source.read(region), writer);
        if (completed) {
            stream.write(writer.mem(), 0, writer.size());
            processImageComplete();
        } else {
            processWriteAborted();
        }
    }

    private ImageOutputStream outputStream() {
        if (!(getOutput() instanceof ImageOutputStream stream)) {
            throw new IllegalStateException("Output has not been set");
        }
        return stream;
    }

    private WebPWriteParam webpParam(ImageWriteParam param) throws IIOException {
        if (param != null && param.canWriteCompressed() && param.getCompressionMode() == ImageWriteParam.MODE_DISABLED) {
            throw new IIOException("WebP images are always compressed, MODE_DISABLED is not supported");
        }
        return param == null ? getDefaultWriteParam() : WebPWriteParam.from(param);
    }

    /**
     * Fails before the pixels are converted, so an oversized image is never copied.
     */
    private void requireEncodableSize(SourceRegion region) throws IIOException {
        if (region.width() > WEBP_MAX_DIMENSION || region.height() > WEBP_MAX_DIMENSION) {
            var error = new WebPEncodingException(WebPEncodingError.BAD_DIMENSION);
            throw new IIOException("Image of %dx%d pixels, WebP allows at most %d pixels per side".formatted(region.width(), region.height(),
                    WEBP_MAX_DIMENSION), error);
        }
    }

    /**
     * @return false if the encoding was aborted
     * @throws IIOException wrapping the {@link WebPEncodingException} of any other failure
     */
    private boolean encode(WebPConfig config, ArgbPicture picture, MemoryWriter writer) throws IIOException {
        var completed = true;
        try {
            WebPEncoder.encode(config, picture, writer, this::reportProgress, null);
        } catch (WebPEncodingException e) {
            if (e.error() != WebPEncodingError.USER_ABORT) {
                throw new IIOException(e.getMessage(), e);
            }
            completed = false;
        }
        return completed;
    }

    private boolean reportProgress(int percent) {
        processImageProgress(percent);
        return !abortRequested();
    }
}
