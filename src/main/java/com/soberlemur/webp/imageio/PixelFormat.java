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
import java.awt.image.ColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.DirectColorModel;
import java.awt.image.IndexColorModel;
import java.awt.image.Raster;
import java.awt.image.SampleModel;
import java.awt.image.SinglePixelPackedSampleModel;
import java.util.Arrays;
import java.util.Optional;
import java.util.stream.IntStream;

/**
 * How the samples of a raster become non-premultiplied 8-bit {@code 0xAARRGGBB} pixels, the input libwebp's encoder takes.
 * The rules follow what cwebp's image readers do, since libwebp itself only accepts 8-bit RGB(A) (docs/DESIGN.md §6):
 * <ul>
 * <li>samples are never colour managed: RGB colour spaces other than sRGB pass through unchanged, gray is replicated to
 * R=G=B;</li>
 * <li>samples wider than 8 bits are truncated, narrower ones are scaled up with rounding;</li>
 * <li>premultiplied alpha is reduced to 8 bits first, then un-premultiplied like cwebp's TIFF reader.</li>
 * </ul>
 * Colour spaces that are neither RGB nor gray, samples that aren't unsigned integers and samples wider than 16 bits are
 * not supported.
 */
sealed interface PixelFormat {

    int MAX_SAMPLE_BITS = 16;

    /**
     * Reads {@code span} pixels of a raster row, starting at {@code (x, y)}, in the layout {@link #toArgb} takes: the
     * interleaved samples in band order, as {@link Raster#getPixels} returns them.
     *
     * @param buffer receives the row, at least {@code span} times the number of bands long
     */
    default void readRow(Raster raster, int x, int y, int span, int[] buffer) {
        raster.getPixels(x, y, span, 1, buffer);
    }

    /**
     * Converts {@code count} pixels of a row read by {@link #readRow}, taking one pixel every {@code step}.
     *
     * @param samples the row
     * @param step    the distance in pixels between two converted pixels (the horizontal subsampling)
     * @param argb    receives the pixels
     * @param offset  where the first pixel goes in {@code argb}
     * @param count   the number of pixels to convert
     */
    void toArgb(int[] samples, int step, int[] argb, int offset, int count);

    /**
     * @param colorModel  the image colour model, or null to interpret the raster on its own as {@link #of(SampleModel)}
     * @param sampleModel the image sample model
     * @return the format of the image, or empty when it can't be converted
     */
    static Optional<PixelFormat> of(ColorModel colorModel, SampleModel sampleModel) {
        Optional<PixelFormat> format;
        if (colorModel == null) {
            format = of(sampleModel);
        } else if (colorModel instanceof IndexColorModel indexed) {
            format = Indexed.of(indexed, sampleModel);
        } else {
            format = PackedArgb.of(colorModel, sampleModel).or(() -> Components.of(colorModel, sampleModel));
        }
        return format;
    }

    /**
     * Interprets a raster without colour model by its number of bands: 1 is gray, 2 gray and alpha, 3 RGB and 4 RGBA, with
     * non-premultiplied alpha.
     *
     * @return the format of the raster, or empty when it can't be converted
     */
    static Optional<PixelFormat> of(SampleModel sampleModel) {
        var bands = sampleModel.getNumBands();
        var bits = sampleModel.getSampleSize();
        Optional<PixelFormat> format = Optional.empty();
        if (bands <= 4 && hasSupportedSamples(sampleModel, bits)) {
            format = Optional.of(new Components(bands <= 2 ? 1 : 3, bands % 2 == 0, false, bits));
        }
        return format;
    }

    /**
     * @param colorModel the image colour model, or null for a raster on its own
     * @return why {@link #of(ColorModel, SampleModel)} finds no format for the image, for an error message
     */
    static String unsupportedReason(ColorModel colorModel, SampleModel sampleModel) {
        var bySampleModel = colorModel == null || colorModel instanceof IndexColorModel;
        var bits = bySampleModel ? sampleModel.getSampleSize() : colorModel.getComponentSize();
        String reason;
        if (!isUnsignedInteger(sampleModel)) {
            reason = "samples of data type %d, only unsigned integer samples are supported".formatted(sampleModel.getDataType());
        } else if (IntStream.of(bits).anyMatch(b -> b <= 0 || b > MAX_SAMPLE_BITS)) {
            reason = "samples of %s bits, at most %d are supported".formatted(Arrays.toString(bits), MAX_SAMPLE_BITS);
        } else {
            reason = unsupportedLayout(colorModel, sampleModel);
        }
        return reason;
    }

    private static String unsupportedLayout(ColorModel colorModel, SampleModel sampleModel) {
        var bands = sampleModel.getNumBands();
        String reason;
        if (colorModel == null) {
            reason = "%d bands, at most 4 are supported".formatted(bands);
        } else if (colorModel instanceof IndexColorModel) {
            reason = "%d bands with an indexed colour model, which needs 1".formatted(bands);
        } else {
            var type = colorModel.getColorSpace().getType();
            var colour = type == ColorSpace.TYPE_RGB || type == ColorSpace.TYPE_GRAY;
            reason = colour ? "%d colour model components for %d bands".formatted(colorModel.getNumComponents(), bands)
                    : "a colour space that is neither RGB nor gray (ColorSpace type %d)".formatted(type);
        }
        return reason;
    }

    private static boolean isUnsignedInteger(SampleModel sampleModel) {
        var type = sampleModel.getDataType();
        return type == DataBuffer.TYPE_BYTE || type == DataBuffer.TYPE_USHORT || type == DataBuffer.TYPE_INT;
    }

    /**
     * @param bits the meaningful size of each band, which a colour model may set below the size of the data type
     * @return true if the samples are unsigned integers of 1 to 16 bits
     */
    private static boolean hasSupportedSamples(SampleModel sampleModel, int[] bits) {
        return isUnsignedInteger(sampleModel) && IntStream.of(bits).allMatch(b -> b > 0 && b <= MAX_SAMPLE_BITS);
    }

    /**
     * Reduces an unsigned sample of {@code bits} bits to 8 bits: truncation above 8 bits, as cwebp's PNG reader
     * ({@code png_set_strip_16}), and {@code (v * 255 + max / 2) / max} below, which equals libpng's expansion of 1, 2
     * and 4-bit samples. Bits above {@code bits} are ignored.
     */
    static int to8Bits(int sample, int bits) {
        var max = (1 << bits) - 1;
        var value = sample & max;
        return bits >= 8 ? value >>> (bits - 8) : (value * 255 + max / 2) / max;
    }

    /**
     * Pixels that are indices into a palette.
     *
     * @param palette the colours, as many as the sample size can address
     */
    record Indexed(int[] palette) implements PixelFormat {

        /**
         * Colour of the indices past the end of the colour map, as libpng returns for them.
         */
        private static final int OPAQUE_BLACK = 0xff000000;

        static Optional<PixelFormat> of(IndexColorModel colorModel, SampleModel sampleModel) {
            var bits = sampleModel.getSampleSize(0);
            Optional<PixelFormat> format = Optional.empty();
            if (sampleModel.getNumBands() == 1 && hasSupportedSamples(sampleModel, new int[] { bits })) {
                var palette = new int[Math.max(colorModel.getMapSize(), 1 << bits)];
                Arrays.fill(palette, OPAQUE_BLACK);
                colorModel.getRGBs(palette);
                format = Optional.of(new Indexed(palette));
            }
            return format;
        }

        @Override
        public void toArgb(int[] samples, int step, int[] argb, int offset, int count) {
            for (int i = 0, s = 0; i < count; i++, s += step) {
                argb[offset + i] = palette[samples[s]];
            }
        }
    }

    /**
     * 8-bit RGB packed as {@code 0xAARRGGBB} in one int per pixel, with or without alpha in the top byte, as in
     * {@code TYPE_INT_RGB}, {@code TYPE_INT_ARGB} and {@code TYPE_INT_ARGB_PRE}. Pixels are read whole instead of sample by
     * sample, which makes these common types several times faster to read; the result equals {@link Components}.
     *
     * @param alpha         true if the top byte is alpha, false if it is unused
     * @param premultiplied true if the colour is premultiplied by alpha
     */
    record PackedArgb(boolean alpha, boolean premultiplied) implements PixelFormat {

        private static final int OPAQUE = 0xff000000;
        private static final int[] RGB_MASKS = { 0xff0000, 0xff00, 0xff };
        private static final int[] ARGB_MASKS = { 0xff0000, 0xff00, 0xff, OPAQUE };

        static Optional<PixelFormat> of(ColorModel colorModel, SampleModel sampleModel) {
            Optional<PixelFormat> format = Optional.empty();
            if (colorModel instanceof DirectColorModel direct && sampleModel instanceof SinglePixelPackedSampleModel packed
                    && isPackedArgb(direct, packed)) {
                format = Optional.of(new PackedArgb(direct.hasAlpha(), direct.isAlphaPremultiplied()));
            }
            return format;
        }

        private static boolean isPackedArgb(DirectColorModel colorModel, SinglePixelPackedSampleModel sampleModel) {
            var masks = sampleModel.getBitMasks();
            return sampleModel.getDataType() == DataBuffer.TYPE_INT && Arrays.equals(masks, colorModel.getMasks())
                    && (Arrays.equals(masks, RGB_MASKS) || Arrays.equals(masks, ARGB_MASKS));
        }

        @Override
        public void readRow(Raster raster, int x, int y, int span, int[] buffer) {
            raster.getDataElements(x, y, span, 1, buffer);
        }

        @Override
        public void toArgb(int[] samples, int step, int[] argb, int offset, int count) {
            // without alpha the top byte is undefined
            var opaque = alpha ? 0 : OPAQUE;
            for (int i = 0, s = 0; i < count; i++, s += step) {
                argb[offset + i] = samples[s] | opaque;
            }
            if (premultiplied) {
                PremultipliedAlpha.multArgbRow(argb, offset, count);
            }
        }
    }

    /**
     * Pixels made of one sample per component: gray or RGB, optionally followed by alpha.
     *
     * @param colorBands    1 for gray, 3 for RGB
     * @param alpha         true if the last band is alpha
     * @param premultiplied true if the colour samples are premultiplied by alpha
     * @param bits          the size of each band, in bits
     */
    record Components(int colorBands, boolean alpha, boolean premultiplied, int[] bits) implements PixelFormat {

        static Optional<PixelFormat> of(ColorModel colorModel, SampleModel sampleModel) {
            var colorBands = switch (colorModel.getColorSpace().getType()) {
                case ColorSpace.TYPE_RGB -> 3;
                case ColorSpace.TYPE_GRAY -> 1;
                default -> 0;
            };
            var bits = colorModel.getComponentSize();
            Optional<PixelFormat> format = Optional.empty();
            if (colorBands > 0 && colorModel.getNumComponents() == sampleModel.getNumBands() && hasSupportedSamples(sampleModel, bits)) {
                format = Optional.of(new Components(colorBands, colorModel.hasAlpha(), colorModel.isAlphaPremultiplied(), bits));
            }
            return format;
        }

        @Override
        public void toArgb(int[] samples, int step, int[] argb, int offset, int count) {
            var bands = bits.length;
            var stride = step * bands;
            for (int i = 0, s = 0; i < count; i++, s += stride) {
                var red = to8Bits(samples[s], bits[0]);
                var green = colorBands == 3 ? to8Bits(samples[s + 1], bits[1]) : red;
                var blue = colorBands == 3 ? to8Bits(samples[s + 2], bits[2]) : red;
                var alphaValue = alpha ? to8Bits(samples[s + bands - 1], bits[bands - 1]) : 0xff;
                argb[offset + i] = alphaValue << 24 | red << 16 | green << 8 | blue;
            }
            if (premultiplied) {
                PremultipliedAlpha.multArgbRow(argb, offset, count);
            }
        }
    }
}
