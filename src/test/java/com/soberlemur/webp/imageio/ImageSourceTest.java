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
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.Raster;
import java.awt.image.RenderedImage;
import java.awt.image.WritableRaster;
import java.util.Arrays;

import javax.imageio.IIOException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.soberlemur.webp.testing.SplitMix64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The row conversion against the pixel by pixel reference, for every image kind, region and subsampling.
 */
class ImageSourceTest {

    private static final int WIDTH = 23;
    private static final int HEIGHT = 17;

    static int[] read(RenderedImage image) throws IIOException {
        return read(ImageSource.of(image), new WebPWriteParam());
    }

    static int[] read(ImageSource source, WebPWriteParam param) throws IIOException {
        return source.read(SourceRegion.of(source.bounds(), param)).argb();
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
        assertThat(read(ImageSource.of(image), param)).isEqualTo(expected);
    }

    @Test
    void renderedImagesAreReadInTheirOwnCoordinates() throws IIOException {
        var image = ImageKind.INT_ARGB.create(WIDTH, HEIGHT, 3);
        var translated = new TranslatedImage(image, 10, 20);
        assertThat(read(translated)).isEqualTo(ReferenceArgb.of(image));
        var param = new WebPWriteParam();
        param.setSourceRegion(new Rectangle(12, 21, 3, 2));
        var expected = select(ReferenceArgb.of(image), WIDTH, new int[] { 2, 3, 4 }, new int[] { 1, 2 });
        assertThat(read(ImageSource.of(translated), param)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 2, 3, 4 })
    void rastersAreReadByTheirNumberOfBands(int bands) throws IIOException {
        for (int dataType : new int[] { DataBuffer.TYPE_BYTE, DataBuffer.TYPE_USHORT }) {
            var raster = randomRaster(dataType, bands);
            assertThat(read(ImageSource.of(raster, null), new WebPWriteParam())).isEqualTo(ReferenceArgb.of(null, raster));
        }
    }

    @Test
    void sourceBandsSelectAndReorderTheRasterBands() throws IIOException {
        var raster = randomRaster(DataBuffer.TYPE_BYTE, 4);
        var bgr = new int[] { 2, 1, 0 };
        var actual = read(ImageSource.of(raster, bgr), new WebPWriteParam());
        assertThat(actual).isEqualTo(ReferenceArgb.of(null, raster.createChild(0, 0, WIDTH, HEIGHT, 0, 0, bgr)));
        var first = raster.getPixel(0, 0, (int[]) null);
        assertThat(actual[0]).isEqualTo(0xff000000 | first[2] << 16 | first[1] << 8 | first[0]);
    }

    @Test
    void unsupportedImagesAndRastersAreRejected() {
        var colorModel = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_CIEXYZ), false, false, Transparency.OPAQUE,
                DataBuffer.TYPE_BYTE);
        var image = new BufferedImage(colorModel, colorModel.createCompatibleWritableRaster(2, 2), false, null);
        assertThatThrownBy(() -> ImageSource.of(image)).isInstanceOf(IIOException.class);
        var raster = Raster.createInterleavedRaster(DataBuffer.TYPE_BYTE, 2, 2, 5, null);
        assertThatThrownBy(() -> ImageSource.of(raster, null)).isInstanceOf(IIOException.class);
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
