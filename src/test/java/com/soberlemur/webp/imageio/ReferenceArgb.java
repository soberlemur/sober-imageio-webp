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

import java.awt.image.ColorModel;
import java.awt.image.IndexColorModel;
import java.awt.image.Raster;
import java.awt.image.RenderedImage;

/**
 * The conversion rules of docs/DESIGN.md §6 applied one pixel at a time with {@link Raster#getSample} and
 * {@link IndexColorModel#getRGB(int)}: a deliberately plain reference for the row conversion of the writer.
 */
final class ReferenceArgb {

    private static final long UINT32 = 1L << 32;

    private ReferenceArgb() {
        // static helpers only
    }

    static int[] of(RenderedImage image) {
        return of(image.getColorModel(), image.getData());
    }

    /**
     * @param colorModel the colour model, or null to interpret the raster by its number of bands
     * @return the pixels of the whole raster, row by row
     */
    static int[] of(ColorModel colorModel, Raster raster) {
        var width = raster.getWidth();
        var argb = new int[width * raster.getHeight()];
        for (int y = 0; y < raster.getHeight(); y++) {
            for (int x = 0; x < width; x++) {
                var sx = raster.getMinX() + x;
                var sy = raster.getMinY() + y;
                argb[y * width + x] = colorModel instanceof IndexColorModel indexed ? indexed(indexed, raster.getSample(sx, sy, 0))
                        : components(colorModel, raster, sx, sy);
            }
        }
        return argb;
    }

    private static int indexed(IndexColorModel colorModel, int index) {
        return index < colorModel.getMapSize() ? colorModel.getRGB(index) : 0xff000000;
    }

    private static int components(ColorModel colorModel, Raster raster, int x, int y) {
        var bands = raster.getNumBands();
        var bits = colorModel == null ? raster.getSampleModel().getSampleSize() : colorModel.getComponentSize();
        var gray = colorModel == null ? bands <= 2 : colorModel.getNumColorComponents() == 1;
        var hasAlpha = colorModel == null ? bands % 2 == 0 : colorModel.hasAlpha();
        var values = new int[bands];
        for (int b = 0; b < bands; b++) {
            values[b] = reduce(raster.getSample(x, y, b), bits[b]);
        }
        var alpha = hasAlpha ? values[bands - 1] : 255;
        var red = values[0];
        var green = gray ? red : values[1];
        var blue = gray ? red : values[2];
        if (colorModel != null && colorModel.isAlphaPremultiplied() && alpha < 255) {
            red = unpremultiply(red, alpha);
            green = unpremultiply(green, alpha);
            blue = unpremultiply(blue, alpha);
        }
        return alpha << 24 | red << 16 | green << 8 | blue;
    }

    /**
     * Truncation above 8 bits (libpng {@code png_set_strip_16}), rounding expansion below.
     */
    static int reduce(int sample, int bits) {
        long max = (1L << bits) - 1;
        long value = sample & max;
        return (int) (bits > 8 ? value >> (bits - 8) : (value * 255 + max / 2) / max);
    }

    /**
     * cwebp's tiffdec.c {@code Unmult(x, GetScale(alpha))}, with its {@code uint32_t} wraparound; alpha 0 gives 0.
     */
    static int unpremultiply(int color, int alpha) {
        var result = 0L;
        if (alpha > 0) {
            var scale = (255L << 24) / alpha;
            result = Math.min(255, ((color * scale + (1L << 23)) % UINT32) >> 24);
        }
        return (int) result;
    }
}
