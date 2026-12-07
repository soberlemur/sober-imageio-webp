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
import java.awt.image.ColorModel;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.DirectColorModel;
import java.awt.image.IndexColorModel;
import java.awt.image.WritableRaster;
import java.util.function.BiFunction;

import com.soberlemur.webp.testing.SplitMix64;

/**
 * Every predefined {@link BufferedImage} type and the custom layouts the writer supports (the ones ImageIO reports as
 * {@code TYPE_CUSTOM}), filled with seeded random samples. Random premultiplied samples are mostly invalid (colour larger
 * than alpha), which exercises the C overflow behaviour of the un-premultiplication.
 */
enum ImageKind {
    INT_RGB(standard(BufferedImage.TYPE_INT_RGB)),
    INT_ARGB(standard(BufferedImage.TYPE_INT_ARGB)),
    INT_ARGB_PRE(standard(BufferedImage.TYPE_INT_ARGB_PRE)),
    INT_BGR(standard(BufferedImage.TYPE_INT_BGR)),
    THREE_BYTE_BGR(standard(BufferedImage.TYPE_3BYTE_BGR)),
    FOUR_BYTE_ABGR(standard(BufferedImage.TYPE_4BYTE_ABGR)),
    FOUR_BYTE_ABGR_PRE(standard(BufferedImage.TYPE_4BYTE_ABGR_PRE)),
    USHORT_565_RGB(standard(BufferedImage.TYPE_USHORT_565_RGB)),
    USHORT_555_RGB(standard(BufferedImage.TYPE_USHORT_555_RGB)),
    BYTE_GRAY(standard(BufferedImage.TYPE_BYTE_GRAY)),
    USHORT_GRAY(standard(BufferedImage.TYPE_USHORT_GRAY)),
    BYTE_BINARY(standard(BufferedImage.TYPE_BYTE_BINARY)),
    BYTE_INDEXED(standard(BufferedImage.TYPE_BYTE_INDEXED)),
    GRAY_ALPHA_8(component(ColorSpace.CS_GRAY, true, false, DataBuffer.TYPE_BYTE)),
    GRAY_ALPHA_8_PRE(component(ColorSpace.CS_GRAY, true, true, DataBuffer.TYPE_BYTE)),
    GRAY_ALPHA_16(component(ColorSpace.CS_GRAY, true, false, DataBuffer.TYPE_USHORT)),
    RGB_16(component(ColorSpace.CS_sRGB, false, false, DataBuffer.TYPE_USHORT)),
    RGBA_16(component(ColorSpace.CS_sRGB, true, false, DataBuffer.TYPE_USHORT)),
    RGBA_16_PRE(component(ColorSpace.CS_sRGB, true, true, DataBuffer.TYPE_USHORT)),
    LINEAR_RGB_8(component(ColorSpace.CS_LINEAR_RGB, false, false, DataBuffer.TYPE_BYTE)),
    GRAY_12_BITS(compatible(new ComponentColorModel(ColorSpace.getInstance(ColorSpace.CS_GRAY), new int[] { 12 }, false, false,
            Transparency.OPAQUE, DataBuffer.TYPE_USHORT))),
    ARGB_4444(compatible(new DirectColorModel(16, 0x0f00, 0x00f0, 0x000f, 0xf000))),
    RGBA_8888_INT(compatible(new DirectColorModel(32, 0xff000000, 0x00ff0000, 0x0000ff00, 0x000000ff))),
    INDEXED_2_BITS(binary(palette(2, 3, 1))),
    INDEXED_4_BITS(binary(palette(4, 11, 5))),
    INDEXED_16_BITS(compatible(palette(16, 300, 7)));

    private final BiFunction<Integer, Integer, BufferedImage> factory;

    ImageKind(BiFunction<Integer, Integer, BufferedImage> factory) {
        this.factory = factory;
    }

    /**
     * @return an image of this kind, every sample random; indices may point past the end of the colour map
     */
    BufferedImage create(int width, int height, long seed) {
        var image = factory.apply(width, height);
        fill(image, new SplitMix64(seed));
        return image;
    }

    private static void fill(BufferedImage image, SplitMix64 random) {
        var raster = image.getRaster();
        var mapSize = image.getColorModel() instanceof IndexColorModel indexed ? indexed.getMapSize() : -1;
        for (int y = 0; y < raster.getHeight(); y++) {
            for (int x = 0; x < raster.getWidth(); x++) {
                for (int b = 0; b < raster.getNumBands(); b++) {
                    var range = 1 << raster.getSampleModel().getSampleSize(b);
                    raster.setSample(x, y, b, mapSize < 0 ? random.nextInt() & (range - 1) : random.nextInt(Math.min(mapSize + 2, range)));
                }
            }
        }
    }

    private static BiFunction<Integer, Integer, BufferedImage> standard(int type) {
        return (width, height) -> new BufferedImage(width, height, type);
    }

    private static BiFunction<Integer, Integer, BufferedImage> component(int colorSpace, boolean alpha, boolean premultiplied, int dataType) {
        return compatible(new ComponentColorModel(ColorSpace.getInstance(colorSpace), alpha, premultiplied,
                alpha ? Transparency.TRANSLUCENT : Transparency.OPAQUE, dataType));
    }

    private static BiFunction<Integer, Integer, BufferedImage> compatible(ColorModel colorModel) {
        return (width, height) -> {
            WritableRaster raster = colorModel.createCompatibleWritableRaster(width, height);
            return new BufferedImage(colorModel, raster, colorModel.isAlphaPremultiplied(), null);
        };
    }

    private static BiFunction<Integer, Integer, BufferedImage> binary(IndexColorModel colorModel) {
        return (width, height) -> new BufferedImage(width, height, BufferedImage.TYPE_BYTE_BINARY, colorModel);
    }

    /**
     * @return a palette of {@code size} random colours with partial alpha, and a transparent pixel
     */
    private static IndexColorModel palette(int bits, int size, int transparent) {
        var random = new SplitMix64(bits * 31L + size);
        var colors = new int[size];
        for (int i = 0; i < size; i++) {
            colors[i] = random.nextInt();
        }
        return new IndexColorModel(bits, size, colors, 0, true, transparent, bits <= 8 ? DataBuffer.TYPE_BYTE : DataBuffer.TYPE_USHORT);
    }
}
