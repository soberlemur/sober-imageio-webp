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

import java.awt.Rectangle;
import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.image.BandedSampleModel;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.IndexColorModel;
import java.awt.image.Raster;
import java.awt.image.RenderedImage;
import java.awt.image.WritableRaster;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.stream.IntStream;

import javax.imageio.IIOException;

import com.soberlemur.webp.testing.SplitMix64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The row conversion against the pixel by pixel reference, for every image kind, region and subsampling.
 */
class ImageSourceTest {

    private static final int WIDTH = 23;
    private static final int HEIGHT = 17;

    static int[] read(RenderedImage image) throws IIOException {
        return read(image, new WebPWriteParam());
    }

    static int[] read(RenderedImage image, WebPWriteParam param) throws IIOException {
        var region = SourceRegion.of(ImageSource.bounds(image), param);
        return ImageSource.of(image).read(region).argb();
    }

    static int[] read(Raster raster, int[] bands) throws IIOException {
        var region = SourceRegion.of(raster.getBounds(), new WebPWriteParam());
        return ImageSource.of(raster, bands).read(region).argb();
    }

    /**
     * @return the pixels of a {@code width} pixels wide image at the given columns and rows
     */
    private static int[] select(int[] argb, int width, int[] columns, int[] rows) {
        return Arrays.stream(rows).flatMap(y -> Arrays.stream(columns).map(x -> argb[y * width + x])).toArray();
    }

    @ParameterizedTest
    @EnumSource(ImageKind.class)
    void everyKindMatchesTheReference(ImageKind kind) throws IIOException {
        var image = kind.create(WIDTH, HEIGHT, kind.ordinal());
        assertThat(read(image)).isEqualTo(ReferenceArgb.of(image));
    }

    @ParameterizedTest
    @EnumSource(ImageKind.class)
    void regionAndSubsamplingSelectTheReferencePixels(ImageKind kind) throws IIOException {
        var image = kind.create(WIDTH, HEIGHT, kind.ordinal());
        var param = new WebPWriteParam();
        param.setSourceRegion(new Rectangle(3, 2, 15, 13));
        param.setSourceSubsampling(4, 3, 1, 2);
        var expected = select(ReferenceArgb.of(image), WIDTH, new int[] { 4, 8, 12, 16 }, new int[] { 4, 7, 10, 13 });
        assertThat(read(image, param)).isEqualTo(expected);
    }

    @Test
    void renderedImagesAreReadInTheirOwnCoordinates() throws IIOException {
        var image = ImageKind.INT_ARGB.create(WIDTH, HEIGHT, 3);
        var translated = new TranslatedImage(image, 10, 20);
        assertThat(read(translated)).isEqualTo(ReferenceArgb.of(image));
        var param = new WebPWriteParam();
        param.setSourceRegion(new Rectangle(12, 21, 3, 2));
        var expected = select(ReferenceArgb.of(image), WIDTH, new int[] { 2, 3, 4 }, new int[] { 1, 2 });
        assertThat(read(translated, param)).isEqualTo(expected);
    }

    /**
     * 1024 pixels of 4 bands make 4096 samples per row, so a strip of at most 2^22 samples holds 1024 source rows.
     */
    @ParameterizedTest
    @CsvSource({ "1, 1024 1024 52", "3, 1024 1024 46", "1500, 1 1" })
    void imagesAreCopiedInStripsOfRows(int yPeriod, String stripHeights) throws IIOException {
        var image = ImageKind.INT_ARGB.create(1024, 2100, 7);
        var requests = new ArrayList<Rectangle>();
        var format = PixelFormat.of(image.getColorModel(), image.getSampleModel()).orElseThrow();
        var source = new ImageSource(rectangle -> {
            requests.add(rectangle);
            return image.getData(rectangle);
        }, 4, format);
        var param = new WebPWriteParam();
        param.setSourceSubsampling(1, yPeriod, 0, 0);
        var region = SourceRegion.of(ImageSource.bounds(image), param);
        var rows = IntStream.range(0, region.height()).map(row -> row * yPeriod).toArray();
        var expected = select(ReferenceArgb.of(image), 1024, IntStream.range(0, 1024).toArray(), rows);
        assertThat(source.read(region).argb()).isEqualTo(expected);
        assertThat(requests).extracting(rectangle -> rectangle.height)
                .containsExactlyElementsOf(Arrays.stream(stripHeights.split(" ")).map(Integer::valueOf).toList());
        assertThat(requests).allSatisfy(rectangle -> assertThat(rectangle.width).isEqualTo(1024));
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 2, 3, 4 })
    void rastersAreReadByTheirNumberOfBands(int bands) throws IIOException {
        for (int dataType : new int[] { DataBuffer.TYPE_BYTE, DataBuffer.TYPE_USHORT }) {
            var raster = randomRaster(dataType, bands);
            assertThat(read(raster, null)).isEqualTo(ReferenceArgb.of(null, raster));
        }
    }

    @Test
    void sourceBandsSelectAndReorderTheRasterBands() throws IIOException {
        var raster = randomRaster(DataBuffer.TYPE_BYTE, 4);
        var bgr = new int[] { 2, 1, 0 };
        var actual = read(raster, bgr);
        assertThat(actual).isEqualTo(ReferenceArgb.of(null, raster.createChild(0, 0, WIDTH, HEIGHT, 0, 0, bgr)));
        var first = raster.getPixel(0, 0, (int[]) null);
        assertThat(actual[0]).isEqualTo(0xff000000 | first[2] << 16 | first[1] << 8 | first[0]);
    }

    @Test
    void unsupportedImagesAndRastersAreRejected() throws IIOException {
        var colorModel = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_CIEXYZ), false, false, Transparency.OPAQUE,
                DataBuffer.TYPE_BYTE);
        var image = new BufferedImage(colorModel, colorModel.createCompatibleWritableRaster(2, 2), false, null);
        assertThatThrownBy(() -> ImageSource.of(image)).isInstanceOf(IIOException.class)
                .hasMessage("Unsupported image: a colour space that is neither RGB nor gray (ColorSpace type %d)", ColorSpace.TYPE_XYZ);
        var raster = Raster.createInterleavedRaster(DataBuffer.TYPE_BYTE, 2, 2, 5, null);
        assertThatThrownBy(() -> ImageSource.of(raster, null)).isInstanceOf(IIOException.class)
                .hasMessage("Unsupported raster: 5 bands, at most 4 are supported");
    }

    @Test
    void unsupportedSamplesAreNamed() {
        var floats = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_sRGB), false, false, Transparency.OPAQUE,
                DataBuffer.TYPE_FLOAT);
        assertThat(PixelFormat.unsupportedReason(floats, floats.createCompatibleSampleModel(2, 2)))
                .isEqualTo("samples of data type %d, only unsigned integer samples are supported", DataBuffer.TYPE_FLOAT);
        var wide = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_GRAY), new int[] { 32 }, false, false, Transparency.OPAQUE,
                DataBuffer.TYPE_INT);
        assertThat(PixelFormat.unsupportedReason(wide, wide.createCompatibleSampleModel(2, 2)))
                .isEqualTo("samples of [32] bits, at most 16 are supported");
        var indexed = new IndexColorModel(8, 2, new byte[2], new byte[2], new byte[2]);
        assertThat(PixelFormat.unsupportedReason(indexed, new BandedSampleModel(DataBuffer.TYPE_BYTE, 2, 2, 2)))
                .isEqualTo("2 bands with an indexed colour model, which needs 1");
        var rgb = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_sRGB), false, false, Transparency.OPAQUE, DataBuffer.TYPE_BYTE);
        assertThat(PixelFormat.unsupportedReason(rgb, new BandedSampleModel(DataBuffer.TYPE_BYTE, 2, 2, 2)))
                .isEqualTo("3 colour model components for 2 bands");
    }

    @Test
    void sourceBandsOutOfRangeAreRejected() {
        var raster = randomRaster(DataBuffer.TYPE_BYTE, 3);
        assertThatThrownBy(() -> ImageSource.of(raster, new int[] { 0, 5 })).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Source band 5 is out of range, the raster has 3 bands");
    }

    private static WritableRaster randomRaster(int dataType, int bands) {
        var raster = Raster.createInterleavedRaster(dataType, WIDTH, HEIGHT, bands, null);
        var random = new SplitMix64(dataType * 10L + bands);
        var samples = new int[WIDTH * HEIGHT * bands];
        Arrays.setAll(samples, i -> random.nextInt() & (dataType == DataBuffer.TYPE_BYTE ? 0xff : 0xffff));
        raster.setPixels(0, 0, WIDTH, HEIGHT, samples);
        return raster;
    }
}
