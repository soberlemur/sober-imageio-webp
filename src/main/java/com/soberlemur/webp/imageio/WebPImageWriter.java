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

import java.awt.color.ColorSpace;
import java.awt.color.ICC_ColorSpace;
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
import com.soberlemur.webp.internal.riff.MetadataWriter;

import static com.soberlemur.webp.internal.encode.WebPEncoder.WEBP_MAX_DIMENSION;

/**
 * Writes one image as a WebP file, encoded like cwebp encodes the same pixels. The settings come from a
 * {@link WebPWriteParam}; of any other {@link ImageWriteParam}, the writer reads the source region, subsampling, source
 * bands and compression settings, and encodes a compression type other than WebP's as {@link WebPWriteParam#LOSSY} with
 * its compression quality.
 * <ul>
 * <li>Input: any {@link java.awt.image.RenderedImage} or {@link java.awt.image.Raster} with RGB or gray samples of up
 * to 16 bits, indexed or not, with or without (premultiplied) alpha. Samples are not colour managed.</li>
 * <li>The source region and subsampling are applied. Source bands are applied to {@code Raster} input only. The
 * destination offset and type, progressive mode and tiling are ignored.</li>
 * <li>What the writer ignores, and what cwebp warns about (an additional metadata marker, a profile libpng rejects,
 * options lossless encoding ignores), is reported to the {@link javax.imageio.event.IIOWriteWarningListener}s, with
 * cwebp's wording where it has one.</li>
 * <li>Image metadata: the ICC profile, EXIF and XMP payloads of a {@link WebPMetadata}, or of the metadata of the JDK's
 * JPEG, PNG and TIFF readers (see {@link #convertImageMetadata}), are written as cwebp writes them with
 * {@code -metadata all}. Without metadata, no metadata chunk is written, as with cwebp's default
 * {@code -metadata none}; {@link #getDefaultImageMetadata} carries the ICC profile of an image type with a non-sRGB
 * RGB colour space. Other metadata formats, stream metadata and thumbnails are ignored.</li>
 * <li>The file is encoded in memory, then written with one call at the current stream position. The stream is neither
 * flushed nor closed, and nothing is written when the encoding fails or is aborted.</li>
 * <li>Width and height must be at most 16383 pixels.</li>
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

    /**
     * @return metadata holding the ICC profile of {@code imageType}'s colour space when it is an RGB {@link ICC_ColorSpace}
     *         other than sRGB, empty metadata otherwise
     */
    @Override
    public WebPMetadata getDefaultImageMetadata(ImageTypeSpecifier imageType, ImageWriteParam param) {
        var metadata = new WebPMetadata();
        if (imageType != null && imageType.getColorModel().getColorSpace() instanceof ICC_ColorSpace colorSpace
                && colorSpace.getType() == ColorSpace.TYPE_RGB && !colorSpace.isCS_sRGB()) {
            metadata.icc(colorSpace.getProfile().getData());
        }
        return metadata;
    }

    @Override
    public IIOMetadata convertStreamMetadata(IIOMetadata inData, ImageWriteParam param) {
        return null;
    }

    /**
     * Converts {@link WebPMetadata} and the metadata of the JDK's JPEG, PNG and TIFF readers, taking the payloads that
     * cwebp takes from the same files (libwebp imageio/jpegdec.c, pngdec.c and tiffdec.c): the EXIF, XMP and ICC APP
     * markers of a JPEG file, the {@code eXIf}, raw profile, XMP text and {@code iCCP} chunks of a PNG file, the ICC and
     * XMP tags of a TIFF file. The XMP tag of a TIFF file is in the metadata only if the reader was asked to read unknown
     * tags.
     *
     * @return the converted metadata, or null if no format of {@code inData} is supported
     * @throws IllegalArgumentException if an argument is null, or where cwebp fails to read the metadata of the file:
     *                                  for example a corrupt segmented ICC profile, a malformed raw profile or an empty
     *                                  payload
     */
    @Override
    public WebPMetadata convertImageMetadata(IIOMetadata inData, ImageTypeSpecifier imageType, ImageWriteParam param) {
        if (inData == null || imageType == null) {
            throw new IllegalArgumentException("inData and imageType are required");
        }
        return ForeignMetadata.convert(inData, this::warning);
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
        // before any warning, whose listener may abort
        clearAbortRequest();
        var webpParam = webpParam(param);
        var config = webpParam.effectiveConfig();
        var metadata = imageMetadata(image.getMetadata());
        var bounds = image.hasRaster() ? image.getRaster().getBounds() : ImageSource.bounds(image.getRenderedImage());
        var region = SourceRegion.of(bounds, webpParam);
        requireEncodableSize(region);
        var source = image.hasRaster() ? ImageSource.of(image.getRaster(), webpParam.getSourceBands())
                : ImageSource.of(image.getRenderedImage());
        warnIgnoredInputs(streamMetadata, image);
        warnIgnoredParams(param == null ? webpParam : param, image.hasRaster());
        warnIgnoredLosslessOptions(config);
        processImageStarted(0);
        var writer = new MemoryWriter();
        // a listener may abort from a warning or imageStarted, or from another thread while the pixels are converted
        var picture = abortRequested() ? null : source.read(region);
        var completed = picture != null && !abortRequested() && encode(config, picture, writer);
        if (completed) {
            var file = metadata == null ? writer : withMetadata(writer, region, metadata);
            stream.write(file.mem(), 0, file.size());
            processImageComplete();
        } else {
            processWriteAborted();
        }
    }

    private ImageOutputStream outputStream() {
        if (getOutput() instanceof ImageOutputStream stream) {
            return stream;
        }
        throw new IllegalStateException(getOutput() == null ? "Output has not been set" : "Output is not an ImageOutputStream: " + getOutput());
    }

    private WebPWriteParam webpParam(ImageWriteParam param) throws IIOException {
        if (param != null && param.canWriteCompressed() && param.getCompressionMode() == ImageWriteParam.MODE_DISABLED) {
            throw new IIOException("WebP images are always compressed, MODE_DISABLED is not supported");
        }
        return param == null ? getDefaultWriteParam() : WebPWriteParam.from(param, this::warning);
    }

    /**
     * @return the WebP metadata of {@code metadata}, or null if there is none or its format is not supported
     */
    private WebPMetadata imageMetadata(IIOMetadata metadata) throws IIOException {
        WebPMetadata result = null;
        if (metadata != null) {
            result = convert(metadata);
            if (result == null) {
                warning("Image metadata ignored: none of its formats is supported");
            }
        }
        return result;
    }

    private WebPMetadata convert(IIOMetadata metadata) throws IIOException {
        try {
            return ForeignMetadata.convert(metadata, this::warning);
        } catch (IllegalArgumentException e) {
            throw new IIOException("Invalid image metadata: " + e.getMessage(), e);
        }
    }

    private void warnIgnoredInputs(IIOMetadata streamMetadata, IIOImage image) {
        if (streamMetadata != null) {
            warning("Stream metadata ignored: WebP has none");
        }
        if (image.getNumThumbnails() > 0) {
            warning("Thumbnails ignored: WebP has none");
        }
    }

    /**
     * @param param the caller's param, which may be another writer's
     */
    private void warnIgnoredParams(ImageWriteParam param, boolean rasterInput) {
        if (param.getDestinationType() != null) {
            warning("Destination type ignored");
        }
        if (param.getDestinationOffset().x != 0 || param.getDestinationOffset().y != 0) {
            warning("Destination offset ignored");
        }
        if (!rasterInput && param.getSourceBands() != null) {
            warning("Source bands ignored: they apply to Raster input only");
        }
        if (param.canWriteProgressive() && requested(param.getProgressiveMode())) {
            warning("Progressive mode ignored: WebP has none");
        }
        if (param.canWriteTiles() && requested(param.getTilingMode())) {
            warning("Tiling ignored: WebP has none");
        }
    }

    /**
     * @return true if a progressive or tiling mode asks for the feature, rather than leaving it to the metadata or
     * disabling it
     */
    private static boolean requested(int mode) {
        return mode == ImageWriteParam.MODE_DEFAULT || mode == ImageWriteParam.MODE_EXPLICIT;
    }

    /**
     * @libwebp examples/cwebp.c part of main
     */
    private void warnIgnoredLosslessOptions(WebPConfig config) {
        if (config.lossless()) {
            if (config.targetSize() > 0 || config.targetPsnr() > 0) {
                warning("Encoding for specified size or PSNR is not supported for lossless encoding. Ignoring such option(s)!");
            }
            if (config.partitionLimit() > 0) {
                warning("Partition limit option is not required for lossless encoding. Ignoring this option!");
            }
        }
    }

    private void warning(String message) {
        processWarningOccurred(0, message);
    }

    /**
     * @return the file in {@code webp} with the metadata chunks, as cwebp writes it
     */
    private static MemoryWriter withMetadata(MemoryWriter webp, SourceRegion region, WebPMetadata metadata) throws IIOException {
        var file = new MemoryWriter();
        try {
            new MetadataWriter(file).writeWebPWithMetadata(region.width(), region.height(), webp, metadata.payloads(), MetadataWriter.METADATA_ALL);
        } catch (WebPEncodingException e) {
            throw new IIOException(e.getMessage(), e);
        }
        return file;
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
