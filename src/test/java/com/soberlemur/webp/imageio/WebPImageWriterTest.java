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

import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.color.ICC_ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.Raster;
import java.awt.image.RenderedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.imageio.IIOException;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.event.IIOWriteProgressListener;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import com.soberlemur.webp.WebPConfig;
import com.soberlemur.webp.WebPEncodingError;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.internal.bits.MemoryWriter;
import com.soberlemur.webp.internal.encode.WebPEncoder;
import com.soberlemur.webp.internal.picture.ArgbPicture;
import com.soberlemur.webp.internal.riff.MetadataWriter;
import com.soberlemur.webp.testing.MetadataReferences;
import com.soberlemur.webp.testing.RiffChunks;
import com.soberlemur.webp.testing.SplitMix64;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WebPImageWriterTest {

    private static final int WIDTH = 23;
    private static final int HEIGHT = 17;
    private static final WebPConfig LOSSLESS = WebPConfig.defaults().toBuilder().lossless(true).build();

    private static final ImageTypeSpecifier RGB = ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_INT_RGB);
    private static final WebPMetadata METADATA = metadata();

    private final WebPImageWriter writer = new WebPImageWriter(new WebPImageWriterSpi());
    private final List<String> warnings = new ArrayList<>();

    @BeforeEach
    void collectWarnings() {
        writer.addIIOWriteWarningListener((source, imageIndex, warning) -> warnings.add(warning));
    }

    private static WebPMetadata metadata() {
        var metadata = new WebPMetadata();
        metadata.icc(new byte[] { 1, 2, 3 });
        metadata.exif(new byte[] { 'M', 'M', 0, 42 });
        metadata.xmp(new byte[] { '<', 'x', '/', '>', ' ' });
        return metadata;
    }

    static WebPWriteParam param(WebPConfig config) {
        var param = new WebPWriteParam();
        param.config(config);
        return param;
    }

    /**
     * @return the file the writer produces for the image
     */
    static byte[] write(ImageWriter writer, IIOImage image, ImageWriteParam param) throws IOException {
        var out = new ByteArrayOutputStream();
        try (var stream = new MemoryCacheImageOutputStream(out)) {
            writer.setOutput(stream);
            writer.write(null, image, param);
        }
        return out.toByteArray();
    }

    private byte[] write(RenderedImage image, ImageWriteParam param) throws IOException {
        return write(writer, new IIOImage(image, null, null), param);
    }

    /**
     * @return the file the encoder produces for the pixels, without the ImageIO layer
     */
    static byte[] encode(WebPConfig config, int width, int height, int[] argb) throws WebPEncodingException {
        var memory = new MemoryWriter();
        WebPEncoder.encode(config, new ArgbPicture(width, height, argb, width), memory, null, null);
        return Arrays.copyOf(memory.mem(), memory.size());
    }

    @ParameterizedTest
    @EnumSource(ImageKind.class)
    @DisplayName("Every image kind is written as the encoder encodes its reference pixels")
    void writesTheReferencePixels(ImageKind kind) throws IOException {
        var image = kind.create(WIDTH, HEIGHT, 11);
        assertThat(write(image, param(LOSSLESS))).isEqualTo(encode(LOSSLESS, WIDTH, HEIGHT, ReferenceArgb.of(image)));
    }

    @ParameterizedTest
    @EnumSource(ImageKind.class)
    @DisplayName("Every image kind is written in lossy mode as the encoder encodes its reference pixels")
    void writesTheReferencePixelsLossy(ImageKind kind) throws IOException {
        var image = kind.create(WIDTH, HEIGHT, 13);
        var lossy = WebPConfig.defaults();
        assertThat(write(image, param(lossy))).isEqualTo(encode(lossy, WIDTH, HEIGHT, ReferenceArgb.of(image)));
    }

    @Test
    @DisplayName("The default param writes a lossy file at quality 75")
    void defaultParamIsLossy() throws IOException {
        var image = ImageKind.INT_RGB.create(WIDTH, HEIGHT, 4);
        assertThat(write(image, null)).isEqualTo(encode(WebPConfig.defaults(), WIDTH, HEIGHT, ReferenceArgb.of(image)));
    }

    @Test
    @DisplayName("Explicit lossy mode with quality 0.53 equals -q 53")
    void explicitLossyMode() throws IOException {
        var image = ImageKind.FOUR_BYTE_ABGR.create(WIDTH, HEIGHT, 2);
        var param = param(LOSSLESS.toBuilder().method(2).build());
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionType(WebPWriteParam.LOSSY);
        param.setCompressionQuality(0.53f);
        var expected = encode(WebPConfig.defaults().toBuilder().quality(53).method(2).build(), WIDTH, HEIGHT, ReferenceArgb.of(image));
        assertThat(write(image, param)).isEqualTo(expected);
    }

    @ParameterizedTest
    @EnumSource(ImageKind.class)
    void decodesBackToTheReferencePixels(ImageKind kind) throws IOException {
        var image = kind.create(WIDTH, HEIGHT, 5);
        var decoded = ImageIO.read(new ByteArrayInputStream(write(image, param(LOSSLESS.toBuilder().exact(true).build()))));
        var actual = decoded.getRGB(0, 0, WIDTH, HEIGHT, null, 0, WIDTH);
        var expected = ReferenceArgb.of(image);
        for (int i = 0; i < expected.length; i++) {
            if ((expected[i] >>> 24) == 0) {
                // decoders may return any RGB for fully transparent pixels when converting through premultiplied data
                assertThat(actual[i] >>> 24).as("alpha of pixel %d", i).isZero();
            } else {
                assertThat(actual[i]).as("pixel %d", i).isEqualTo(expected[i]);
            }
        }
    }

    @Test
    @DisplayName("Explicit lossless mode with quality 0.53 equals -lossless -q 53")
    void explicitLosslessMode() throws IOException {
        var image = ImageKind.FOUR_BYTE_ABGR.create(WIDTH, HEIGHT, 2);
        var param = param(WebPConfig.defaults().toBuilder().method(3).build());
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionType(WebPWriteParam.LOSSLESS);
        param.setCompressionQuality(0.53f);
        var expected = encode(LOSSLESS.toBuilder().quality(53).method(3).build(), WIDTH, HEIGHT, ReferenceArgb.of(image));
        assertThat(write(image, param)).isEqualTo(expected);
    }

    @Test
    @DisplayName("The file goes at the current stream position, and the caller can still seek back")
    void writesAtTheCurrentStreamPosition() throws IOException {
        var image = ImageKind.INT_ARGB.create(WIDTH, HEIGHT, 3);
        var out = new ByteArrayOutputStream();
        try (var stream = new MemoryCacheImageOutputStream(out)) {
            stream.write(new byte[] { 1, 2, 3, 4, 5 });
            writer.setOutput(stream);
            writer.write(null, new IIOImage(image, null, null), param(LOSSLESS));
            stream.seek(0);
            stream.write(9);
        }
        var bytes = out.toByteArray();
        assertThat(Arrays.copyOf(bytes, 5)).containsExactly(9, 2, 3, 4, 5);
        assertThat(Arrays.copyOfRange(bytes, 5, bytes.length)).isEqualTo(encode(LOSSLESS, WIDTH, HEIGHT, ReferenceArgb.of(image)));
    }

    @Test
    void reportsProgressUpTo100() throws IOException {
        var events = new Events(writer, null);
        writer.addIIOWriteProgressListener(events);
        write(ImageKind.INT_ARGB.create(WIDTH, HEIGHT, 3), param(LOSSLESS));
        assertThat(events.names).first().isEqualTo("started");
        assertThat(events.names).last().isEqualTo("complete");
        assertThat(events.names).doesNotContain("aborted");
        assertThat(events.percents).isNotEmpty().isSorted().endsWith(100f);
    }

    @Test
    void abortBeforeEncodingWritesNothing() throws IOException {
        var events = new Events(writer, "started");
        writer.addIIOWriteProgressListener(events);
        assertThat(write(ImageKind.INT_ARGB.create(WIDTH, HEIGHT, 3), param(LOSSLESS))).isEmpty();
        assertThat(events.names).containsExactly("started", "aborted");
    }

    @Test
    void abortDuringEncodingWritesNothing() throws IOException {
        var events = new Events(writer, "progress");
        writer.addIIOWriteProgressListener(events);
        assertThat(write(ImageKind.INT_ARGB.create(WIDTH, HEIGHT, 3), param(LOSSLESS))).isEmpty();
        assertThat(events.names).containsExactly("started", "progress", "aborted");
    }

    @Test
    void abortFromAWarningListenerWritesNothing() throws IOException {
        writer.addIIOWriteWarningListener((source, imageIndex, warning) -> writer.abort());
        var events = new Events(writer, null);
        writer.addIIOWriteProgressListener(events);
        assertThat(write(ImageKind.INT_ARGB.create(WIDTH, HEIGHT, 3), param(LOSSLESS.toBuilder().targetSize(1000).build()))).isEmpty();
        assertThat(events.names).containsExactly("started", "aborted");
    }

    @Test
    void anAbortBeforeTheWriteIsCleared() throws IOException {
        var image = ImageKind.INT_ARGB.create(WIDTH, HEIGHT, 3);
        writer.abort();
        assertThat(write(image, param(LOSSLESS))).isEqualTo(encode(LOSSLESS, WIDTH, HEIGHT, ReferenceArgb.of(image)));
    }

    @Test
    void writerCanBeReusedAfterAnAbort() throws IOException {
        var image = ImageKind.INT_ARGB.create(WIDTH, HEIGHT, 3);
        var events = new Events(writer, "started");
        writer.addIIOWriteProgressListener(events);
        write(image, param(LOSSLESS));
        writer.removeIIOWriteProgressListener(events);
        assertThat(write(image, param(LOSSLESS))).isEqualTo(encode(LOSSLESS, WIDTH, HEIGHT, ReferenceArgb.of(image)));
    }

    @Test
    void imagesWiderOrTallerThan16383PixelsAreRejected() {
        for (var image : List.of(new BufferedImage(16384, 1, BufferedImage.TYPE_BYTE_GRAY), new BufferedImage(1, 16384, BufferedImage.TYPE_BYTE_GRAY))) {
            assertThatThrownBy(() -> write(image, param(LOSSLESS))).isInstanceOf(IIOException.class).cause()
                    .isInstanceOfSatisfying(WebPEncodingException.class, e -> assertThat(e.error()).isEqualTo(WebPEncodingError.BAD_DIMENSION));
        }
    }

    @Test
    void theLimitAppliesToTheWrittenSize() throws IOException {
        var image = new BufferedImage(16384, 1, BufferedImage.TYPE_BYTE_GRAY);
        var param = param(WebPConfig.defaults().withLosslessPreset(0));
        param.setSourceSubsampling(2, 1, 0, 0);
        assertThat(ImageIO.read(new ByteArrayInputStream(write(image, param))).getWidth()).isEqualTo(8192);
    }

    @Test
    void largestSizesAreWritten() throws IOException {
        var param = param(WebPConfig.defaults().withLosslessPreset(0));
        var wide = ImageIO.read(new ByteArrayInputStream(write(new BufferedImage(16383, 1, BufferedImage.TYPE_BYTE_GRAY), param)));
        assertThat(wide.getWidth()).isEqualTo(16383);
        var tall = ImageIO.read(new ByteArrayInputStream(write(new BufferedImage(1, 16383, BufferedImage.TYPE_BYTE_GRAY), param)));
        assertThat(tall.getHeight()).isEqualTo(16383);
    }

    @Test
    void rastersAreWrittenWithTheSelectedBands() throws IOException {
        var raster = Raster.createInterleavedRaster(DataBuffer.TYPE_BYTE, WIDTH, HEIGHT, 4, null);
        var random = new SplitMix64(9);
        for (int i = 0; i < WIDTH * HEIGHT * 4; i++) {
            raster.getDataBuffer().setElem(i, random.nextInt(256));
        }
        var param = param(LOSSLESS);
        param.setSourceBands(new int[] { 2, 1, 0 });
        var selected = raster.createChild(0, 0, WIDTH, HEIGHT, 0, 0, new int[] { 2, 1, 0 });
        var expected = encode(LOSSLESS, WIDTH, HEIGHT, ReferenceArgb.of(null, selected));
        assertThat(write(writer, new IIOImage(raster, null, null), param)).isEqualTo(expected);
    }

    @Test
    void renderedImagesAreWritten() throws IOException {
        var image = ImageKind.RGBA_16.create(WIDTH, HEIGHT, 4);
        var param = param(LOSSLESS);
        param.setSourceRegion(new Rectangle(12, 21, 10, 5));
        var expected = encode(LOSSLESS, 10, 5, ReferenceArgb.of(image.getColorModel(), image.getData(new Rectangle(2, 1, 10, 5))));
        assertThat(write(new TranslatedImage(image, 10, 20), param)).isEqualTo(expected);
    }

    @Test
    void foreignParamsInDisabledModeAreRejected() {
        var param = new ImageWriteParam(null) {
            {
                canWriteCompressed = true;
            }
        };
        param.setCompressionMode(ImageWriteParam.MODE_DISABLED);
        assertThatThrownBy(() -> write(ImageKind.INT_RGB.create(2, 2, 1), param)).isInstanceOf(IIOException.class);
    }

    @Test
    void unsupportedImagesAreRejected() {
        var colorModel = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_CIEXYZ), false, false, Transparency.OPAQUE,
                DataBuffer.TYPE_BYTE);
        var image = new BufferedImage(colorModel, colorModel.createCompatibleWritableRaster(2, 2), false, null);
        assertThatThrownBy(() -> write(image, param(LOSSLESS))).isInstanceOf(IIOException.class);
    }

    @Test
    void aWebPWriteParamInDisabledModeIsRejected() {
        var param = new WebPWriteParam();
        param.setCompressionMode(ImageWriteParam.MODE_DISABLED);
        assertThatThrownBy(() -> write(ImageKind.INT_RGB.create(2, 2, 1), param)).isInstanceOf(IIOException.class)
                .hasMessage("WebP images are always compressed, MODE_DISABLED is not supported");
    }

    @Test
    @DisplayName("Inputs WebP has no place for are reported as warnings, and the file is the same")
    void ignoredInputsAreReported() throws IOException {
        var image = ImageKind.INT_RGB.create(WIDTH, HEIGHT, 3);
        var param = param(LOSSLESS);
        param.setDestinationType(RGB);
        param.setDestinationOffset(new Point(1, 2));
        param.setSourceBands(new int[] { 2, 1, 0 });
        var out = new ByteArrayOutputStream();
        try (var stream = new MemoryCacheImageOutputStream(out)) {
            writer.setOutput(stream);
            writer.write(METADATA, new IIOImage(image, List.of(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB)), null), param);
        }
        assertThat(warnings).containsExactly("Stream metadata ignored: WebP has none", "Thumbnails ignored: WebP has none", "Destination type ignored",
                "Destination offset ignored", "Source bands ignored: they apply to Raster input only");
        assertThat(out.toByteArray()).isEqualTo(write(image, param(LOSSLESS)));
    }

    @Test
    @DisplayName("What another writer's param sets and WebP can't use is reported, and its compression quality is kept")
    void ignoredSettingsOfForeignParamsAreReported() throws IOException {
        var image = ImageKind.INT_RGB.create(WIDTH, HEIGHT, 3);
        var param = new ImageWriteParam(null) {
            {
                canWriteCompressed = true;
                canWriteProgressive = true;
                canWriteTiles = true;
                compressionTypes = new String[] { "JPEG" };
            }
        };
        param.setDestinationType(RGB);
        param.setDestinationOffset(new Point(1, 2));
        param.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
        param.setTilingMode(ImageWriteParam.MODE_EXPLICIT);
        param.setTiling(8, 8, 0, 0);
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionType("JPEG");
        param.setCompressionQuality(0.9f);
        var file = write(image, param);
        assertThat(warnings).containsExactly(
                "Compression type 'JPEG' ignored, WebP has 'Lossy' and 'Lossless': encoding 'Lossy' with the compression quality",
                "Destination type ignored", "Destination offset ignored", "Progressive mode ignored: WebP has none", "Tiling ignored: WebP has none");
        assertThat(file).isEqualTo(write(image, param(WebPConfig.defaults().toBuilder().quality(90).build())));
    }

    @Test
    void progressiveAndTilingLeftToTheMetadataAreNotReported() throws IOException {
        var param = new ImageWriteParam(null) {
            {
                canWriteProgressive = true;
                canWriteTiles = true;
            }
        };
        param.setProgressiveMode(ImageWriteParam.MODE_COPY_FROM_METADATA);
        param.setTilingMode(ImageWriteParam.MODE_COPY_FROM_METADATA);
        write(ImageKind.INT_RGB.create(WIDTH, HEIGHT, 3), param);
        assertThat(warnings).isEmpty();
    }

    @Test
    @DisplayName("Lossy-only options give cwebp's warnings in lossless mode")
    void lossyOnlyOptionsAreReportedInLosslessMode() throws IOException {
        write(ImageKind.INT_RGB.create(WIDTH, HEIGHT, 3), param(LOSSLESS.toBuilder().targetSize(1000).partitionLimit(10).build()));
        assertThat(warnings).containsExactly(
                "Encoding for specified size or PSNR is not supported for lossless encoding. Ignoring such option(s)!",
                "Partition limit option is not required for lossless encoding. Ignoring this option!");
    }

    @Test
    void anOutputThatIsNotAStreamIsRejected() {
        var withoutProvider = new WebPImageWriter(null);
        withoutProvider.setOutput("file.webp");
        assertThatThrownBy(() -> withoutProvider.write(null, new IIOImage(ImageKind.INT_RGB.create(2, 2, 1), null, null), param(LOSSLESS)))
                .isInstanceOf(IllegalStateException.class).hasMessage("Output is not an ImageOutputStream: file.webp");
    }

    @Test
    void outputAndImageAreRequired() {
        var image = new IIOImage(ImageKind.INT_RGB.create(2, 2, 1), null, null);
        assertThatThrownBy(() -> writer.write(null, image, param(LOSSLESS))).isInstanceOf(IllegalStateException.class);
        writer.setOutput(new MemoryCacheImageOutputStream(new ByteArrayOutputStream()));
        assertThatThrownBy(() -> writer.write(null, null, param(LOSSLESS))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void streamMetadataIsNotSupported() {
        assertThat(writer.getDefaultStreamMetadata(null)).isNull();
        assertThat(writer.convertStreamMetadata(null, null)).isNull();
        assertThat(writer.canWriteRasters()).isTrue();
        assertThat(writer.getDefaultWriteParam()).isInstanceOf(WebPWriteParam.class);
    }

    @Test
    @DisplayName("The default image metadata carries the ICC profile of a non-sRGB RGB colour space only")
    void defaultImageMetadataCarriesTheIccProfile() {
        var linear = (ICC_ColorSpace) ColorSpace.getInstance(ColorSpace.CS_LINEAR_RGB);
        var model = new ComponentColorModel(linear, false, false, Transparency.OPAQUE, DataBuffer.TYPE_BYTE);
        var linearType = new ImageTypeSpecifier(model, model.createCompatibleSampleModel(1, 1));
        assertThat(writer.getDefaultImageMetadata(linearType, null).icc()).isEqualTo(linear.getProfile().getData());
        assertThat(writer.getDefaultImageMetadata(RGB, null).icc()).isNull();
        assertThat(writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromBufferedImageType(BufferedImage.TYPE_BYTE_GRAY), null).icc()).isNull();
        assertThat(writer.getDefaultImageMetadata(null, null).icc()).isNull();
    }

    @Test
    void imageMetadataIsConverted() throws IOException {
        var converted = writer.convertImageMetadata(METADATA, RGB, null);
        assertThat(converted).isNotSameAs(METADATA);
        assertThat(converted.exif()).isEqualTo(METADATA.exif());
        var gif = ImageIO.getImageWritersByFormatName("gif").next().getDefaultImageMetadata(RGB, null);
        assertThat(writer.convertImageMetadata(gif, RGB, null)).isNull();
        assertThatThrownBy(() -> writer.convertImageMetadata(null, RGB, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> writer.convertImageMetadata(METADATA, null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("The metadata chunks are added to the file the encoder writes, as cwebp adds them")
    void metadataIsWritten() throws IOException, WebPEncodingException {
        var image = ImageKind.INT_ARGB.create(WIDTH, HEIGHT, 3);
        var plain = write(image, param(LOSSLESS));
        var actual = write(writer, new IIOImage(image, null, METADATA), param(LOSSLESS));
        assertThat(actual).isEqualTo(MetadataReferences.withMetadata(plain, WIDTH, HEIGHT, METADATA.payloads(), MetadataWriter.METADATA_ALL));
        assertThat(RiffChunks.parse(actual).chunks()).extracting(RiffChunks.Chunk::fourCc).containsExactly("VP8X", "ICCP", "VP8L", "EXIF", "XMP ");
    }

    @Test
    @DisplayName("Without metadata, or with metadata of an unsupported format, no chunk is added")
    void noMetadataNoChunk() throws IOException {
        var image = ImageKind.INT_RGB.create(WIDTH, HEIGHT, 3);
        var plain = write(image, param(LOSSLESS));
        assertThat(RiffChunks.parse(plain).chunks()).extracting(RiffChunks.Chunk::fourCc).containsExactly("VP8L");
        var gif = ImageIO.getImageWritersByFormatName("gif").next().getDefaultImageMetadata(RGB, null);
        assertThat(write(writer, new IIOImage(image, null, gif), param(LOSSLESS))).isEqualTo(plain);
        assertThat(warnings).containsExactly("Image metadata ignored: none of its formats is supported");
        assertThat(write(writer, new IIOImage(image, null, new WebPMetadata()), param(LOSSLESS))).isEqualTo(plain);
    }

    @Test
    void theCanvasIsTheWrittenRegion() throws IOException {
        var param = param(LOSSLESS);
        param.setSourceRegion(new Rectangle(2, 1, 15, 9));
        param.setSourceSubsampling(2, 3, 0, 0);
        var riff = RiffChunks.parse(write(writer, new IIOImage(ImageKind.INT_RGB.create(WIDTH, HEIGHT, 3), null, METADATA), param));
        var vp8x = riff.chunk("VP8X").orElseThrow().payload();
        assertThat(vp8x[4] & 0xff).isEqualTo(8 - 1);
        assertThat(vp8x[7] & 0xff).isEqualTo(3 - 1);
    }

    @Test
    void theMetadataOfTheJdkReadersIsWritten() throws IOException {
        var exif = MetadataFiles.ascii("MM\0*\0\0\0\10\0\0");
        var jpeg = MetadataFiles.jpeg(true, new MetadataFiles.Segment(MetadataFiles.APP1, MetadataFiles.concat(MetadataFiles.ascii("Exif\0\0"), exif)));
        var image = new IIOImage(ImageKind.INT_RGB.create(WIDTH, HEIGHT, 3), null, MetadataFiles.read(jpeg));
        var riff = RiffChunks.parse(write(writer, image, param(LOSSLESS)));
        assertThat(riff.chunk("EXIF").orElseThrow().payload()).isEqualTo(exif);
    }

    @Test
    void invalidMetadataFailsBeforeAnythingIsWritten() throws IOException {
        var pngWriter = ImageIO.getImageWritersByFormatName("png").next();
        var png = pngWriter.getDefaultImageMetadata(RGB, null);
        var text = new IIOMetadataNode("tEXt");
        var entry = new IIOMetadataNode("tEXtEntry");
        entry.setAttribute("keyword", "Raw profile type exif");
        entry.setAttribute("value", "not a raw profile");
        text.appendChild(entry);
        var root = new IIOMetadataNode(MetadataFiles.PNG_FORMAT);
        root.appendChild(text);
        png.mergeTree(MetadataFiles.PNG_FORMAT, root);
        var events = new Events(writer, "none");
        writer.addIIOWriteProgressListener(events);
        var out = new ByteArrayOutputStream();
        try (var stream = new MemoryCacheImageOutputStream(out)) {
            writer.setOutput(stream);
            var image = new IIOImage(ImageKind.INT_RGB.create(WIDTH, HEIGHT, 3), null, png);
            assertThatThrownBy(() -> writer.write(null, image, param(LOSSLESS))).isInstanceOf(IIOException.class)
                    .hasMessageContaining("Raw profile type exif");
        }
        assertThat(out.size()).isZero();
        assertThat(events.names).isEmpty();
    }

    /**
     * Records the listener events, and aborts the write at the first event named {@code abortOn}.
     */
    private static final class Events implements IIOWriteProgressListener {

        private final ImageWriter writer;
        private final String abortOn;
        private final List<String> names = new ArrayList<>();
        private final List<Float> percents = new ArrayList<>();

        Events(ImageWriter writer, String abortOn) {
            this.writer = writer;
            this.abortOn = abortOn;
        }

        private void record(String name) {
            if (names.isEmpty() || !names.getLast().equals(name)) {
                names.add(name);
            }
            if (name.equals(abortOn)) {
                writer.abort();
            }
        }

        @Override
        public void imageStarted(ImageWriter source, int imageIndex) {
            record("started");
        }

        @Override
        public void imageProgress(ImageWriter source, float percentageDone) {
            percents.add(percentageDone);
            record("progress");
        }

        @Override
        public void imageComplete(ImageWriter source) {
            record("complete");
        }

        @Override
        public void thumbnailStarted(ImageWriter source, int imageIndex, int thumbnailIndex) {
            record("thumbnail");
        }

        @Override
        public void thumbnailProgress(ImageWriter source, float percentageDone) {
            record("thumbnail");
        }

        @Override
        public void thumbnailComplete(ImageWriter source) {
            record("thumbnail");
        }

        @Override
        public void writeAborted(ImageWriter source) {
            record("aborted");
        }
    }
}
