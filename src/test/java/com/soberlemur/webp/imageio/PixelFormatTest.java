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
import java.awt.image.IndexColorModel;
import java.awt.image.Raster;

import javax.imageio.IIOException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static com.soberlemur.webp.imageio.PixelFormat.to8Bits;
import static org.assertj.core.api.Assertions.assertThat;

class PixelFormatTest {

    @Test
    @DisplayName("Samples wider than 8 bits are truncated, as cwebp's PNG reader does")
    void wideSamplesAreTruncated() {
        assertThat(to8Bits(0x12ff, 16)).isEqualTo(0x12);
        assertThat(to8Bits(0xffff, 16)).isEqualTo(0xff);
        assertThat(to8Bits(0x7ff, 12)).isEqualTo(0x7f);
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 2, 4 })
    @DisplayName("1, 2 and 4-bit samples expand exactly like libpng's v * 255 / max")
    void narrowSamplesExpandLikeLibpng(int bits) {
        var max = (1 << bits) - 1;
        for (int v = 0; v <= max; v++) {
            assertThat(to8Bits(v, bits)).isEqualTo(v * 255 / max);
        }
    }

    @Test
    void fiveAndSixBitSamplesRoundToTheNearestValue() {
        assertThat(to8Bits(31, 5)).isEqualTo(255);
        assertThat(to8Bits(16, 5)).isEqualTo(132);
        assertThat(to8Bits(1, 5)).isEqualTo(8);
        assertThat(to8Bits(63, 6)).isEqualTo(255);
        assertThat(to8Bits(32, 6)).isEqualTo(130);
    }

    @Test
    void bitsAboveTheSampleSizeAreIgnored() {
        assertThat(to8Bits(0xf123, 12)).isEqualTo(0x12);
        assertThat(to8Bits(0x12, 4)).isEqualTo(0x22);
    }

    @Test
    @DisplayName("Gray samples are replicated unchanged, unlike BufferedImage.getRGB which applies a gamma")
    void graySamplesAreReplicated() throws IIOException {
        var image = new BufferedImage(1, 1, BufferedImage.TYPE_BYTE_GRAY);
        image.getRaster().setSample(0, 0, 0, 128);
        assertThat(ImageSourceTest.read(image)).containsExactly(0xff808080);
        assertThat(image.getRGB(0, 0)).isNotEqualTo(0xff808080);
    }

    @Test
    void premultipliedSamplesAreUnmultipliedLikeCwebpsTiffReader() throws IIOException {
        // 64 / 128 * 255 = 127.5, rounded up
        assertThat(premultiplied(128, 64)).isEqualTo(0x80808080);
        assertThat(premultiplied(255, 64)).isEqualTo(0xff404040);
        assertThat(premultiplied(0, 64)).isZero();
        // invalid data, colour above alpha: the C clamp catches 1, but 2 * GetScale(1) wraps around in uint32_t
        assertThat(premultiplied(1, 1)).isEqualTo(0x01ffffff);
        assertThat(premultiplied(1, 2)).isEqualTo(0x01fefefe);
    }

    private static int premultiplied(int alpha, int color) throws IIOException {
        var image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB_PRE);
        image.getRaster().setPixel(0, 0, new int[] { color, color, color, alpha });
        return ImageSourceTest.read(image)[0];
    }

    @Test
    @DisplayName("Indices past the colour map are opaque black, the transparent index keeps its colour with alpha 0")
    void indexedPixels() throws IIOException {
        var colorModel = new IndexColorModel(4, 3, new int[] { 0xffff0000, 0xff00ff00, 0xff0000ff }, 0, true, 1, DataBuffer.TYPE_BYTE);
        var image = new BufferedImage(5, 1, BufferedImage.TYPE_BYTE_BINARY, colorModel);
        image.getRaster().setPixels(0, 0, 5, 1, new int[] { 0, 1, 2, 3, 15 });
        assertThat(ImageSourceTest.read(image)).containsExactly(0xffff0000, 0x0000ff00, 0xff0000ff, 0xff000000, 0xff000000);
    }

    @Test
    @DisplayName("Only 8-bit ARGB and RGB packed in an int are read whole")
    void packedArgbIsSelectedForTheIntTypes() {
        for (var kind : ImageKind.values()) {
            var image = kind.create(1, 1, 1);
            var packed = kind == ImageKind.INT_RGB || kind == ImageKind.INT_ARGB || kind == ImageKind.INT_ARGB_PRE;
            assertThat(PixelFormat.of(image.getColorModel(), image.getSampleModel()).orElseThrow() instanceof PixelFormat.PackedArgb)
                    .as(kind.name()).isEqualTo(packed);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = { ColorSpace.CS_CIEXYZ, ColorSpace.CS_PYCC })
    void colorSpacesOtherThanRgbAndGrayAreRejected(int colorSpace) {
        var colorModel = new ComponentColorModel(ColorSpace.getInstance(colorSpace), false, false, Transparency.OPAQUE, DataBuffer.TYPE_BYTE);
        assertThat(PixelFormat.of(colorModel, colorModel.createCompatibleSampleModel(1, 1))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = { DataBuffer.TYPE_FLOAT, DataBuffer.TYPE_DOUBLE, DataBuffer.TYPE_SHORT })
    void samplesThatAreNotUnsignedIntegersAreRejected(int dataType) {
        var colorModel = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_sRGB), false, false, Transparency.OPAQUE, dataType);
        assertThat(PixelFormat.of(colorModel, colorModel.createCompatibleSampleModel(1, 1))).isEmpty();
    }

    @Test
    void samplesWiderThan16BitsAreRejected() {
        var colorModel = new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_GRAY), new int[] { 32 }, false, false, Transparency.OPAQUE,
                DataBuffer.TYPE_INT);
        assertThat(PixelFormat.of(colorModel, colorModel.createCompatibleSampleModel(1, 1))).isEmpty();
        assertThat(PixelFormat.of(Raster.createBandedRaster(DataBuffer.TYPE_INT, 1, 1, 1, null).getSampleModel())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 2, 3, 4 })
    void rastersOfOneToFourBandsAreAccepted(int bands) {
        assertThat(PixelFormat.of(Raster.createInterleavedRaster(DataBuffer.TYPE_BYTE, 1, 1, bands, null).getSampleModel())).isPresent();
        assertThat(PixelFormat.of(Raster.createInterleavedRaster(DataBuffer.TYPE_USHORT, 1, 1, bands, null).getSampleModel())).isPresent();
    }

    @Test
    void rastersOfFiveBandsAreRejected() {
        assertThat(PixelFormat.of(Raster.createInterleavedRaster(DataBuffer.TYPE_BYTE, 1, 1, 5, null).getSampleModel())).isEmpty();
    }
}
