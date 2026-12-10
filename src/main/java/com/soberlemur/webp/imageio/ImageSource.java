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
import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.awt.image.RenderedImage;
import java.util.function.Function;

import javax.imageio.IIOException;

import com.soberlemur.webp.internal.picture.ArgbPicture;

/**
 * The pixels to write: where their samples are and how to read them.
 *
 * @param rasters gives a raster holding at least the pixels of a rectangle
 * @param bands   the number of bands of the rasters
 * @param format  how the samples become ARGB pixels
 */
record ImageSource(Function<Rectangle, Raster> rasters, int bands, PixelFormat format) {

    // the most samples copied at once from an image that isn't a BufferedImage: at most 16 MB, with int samples
    private static final int STRIP_SAMPLES = 1 << 22;

    /**
     * A {@link BufferedImage} gives its raster without copy: the data buffer itself is never accessed, which would stop
     * Java2D from accelerating the caller's image. Any other image is copied in strips of rows, so the copy of a large
     * image never holds all its samples.
     *
     * @throws IIOException when the image colour or sample model isn't supported
     */
    static ImageSource of(RenderedImage image) throws IIOException {
        var format = PixelFormat.of(image.getColorModel(), image.getSampleModel()).orElseThrow(
                () -> new IIOException("Unsupported image: " + PixelFormat.unsupportedReason(image.getColorModel(), image.getSampleModel())));
        Function<Rectangle, Raster> rasters = image instanceof BufferedImage buffered ? rectangle -> buffered.getRaster() : image::getData;
        return new ImageSource(rasters, image.getSampleModel().getNumBands(), format);
    }

    /**
     * @param bands the bands to write, or null for all of them
     * @throws IllegalArgumentException when a band index is not a band of the raster
     * @throws IIOException             when the raster, after the band selection, isn't supported
     */
    static ImageSource of(Raster raster, int[] bands) throws IIOException {
        var selected = raster;
        if (bands != null) {
            requireBands(raster, bands);
            selected = raster.createChild(raster.getMinX(), raster.getMinY(), raster.getWidth(), raster.getHeight(), raster.getMinX(),
                    raster.getMinY(), bands);
        }
        var sampleModel = selected.getSampleModel();
        var format = PixelFormat.of(sampleModel)
                .orElseThrow(() -> new IIOException("Unsupported raster: " + PixelFormat.unsupportedReason(null, sampleModel)));
        var source = selected;
        return new ImageSource(rectangle -> source, source.getNumBands(), format);
    }

    private static void requireBands(Raster raster, int[] bands) {
        for (int band : bands) {
            if (band >= raster.getNumBands()) {
                throw new IllegalArgumentException("Source band %d is out of range, the raster has %d bands".formatted(band, raster.getNumBands()));
            }
        }
    }

    /**
     * @return the bounds of {@code image}
     */
    static Rectangle bounds(RenderedImage image) {
        return new Rectangle(image.getMinX(), image.getMinY(), image.getWidth(), image.getHeight());
    }

    /**
     * @return the selected pixels, as the encoder input
     */
    ArgbPicture read(SourceRegion region) {
        var width = region.width();
        var samples = new int[region.sourceSpan() * bands];
        var argb = new int[width * region.height()];
        Raster strip = null;
        for (int row = 0; row < region.height(); row++) {
            var y = region.y() + row * region.yPeriod();
            if (strip == null || y >= strip.getMinY() + strip.getHeight()) {
                strip = rasters.apply(new Rectangle(region.x(), y, region.sourceSpan(), stripHeight(region, row, samples.length)));
            }
            format.readRow(strip, region.x(), y, region.sourceSpan(), samples);
            format.toArgb(samples, region.xPeriod(), argb, row * width, width);
        }
        return new ArgbPicture(width, region.height(), argb, width);
    }

    /**
     * @return the source rows of a strip starting at the written row {@code row}: from its source row to the last
     * selected row that fits in {@link #STRIP_SAMPLES}, at least one row
     */
    private static int stripHeight(SourceRegion region, int row, int rowSamples) {
        var selectedRows = Math.min(1 + (Math.max(1, STRIP_SAMPLES / rowSamples) - 1) / region.yPeriod(), region.height() - row);
        return (selectedRows - 1) * region.yPeriod() + 1;
    }
}
