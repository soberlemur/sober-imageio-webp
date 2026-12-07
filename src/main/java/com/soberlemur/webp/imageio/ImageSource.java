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

import javax.imageio.IIOException;

import com.soberlemur.webp.internal.picture.ArgbPicture;

/**
 * The pixels to write: a raster and how to read its samples.
 *
 * @param raster the source samples
 * @param format how the samples become ARGB pixels
 */
record ImageSource(Raster raster, PixelFormat format) {

    /**
     * @throws IIOException when the image colour or sample model isn't supported
     */
    static ImageSource of(RenderedImage image) throws IIOException {
        // a BufferedImage gives its raster without copy; the data buffer itself is never accessed, which would stop Java2D
        // from accelerating the caller's image
        var raster = image instanceof BufferedImage buffered ? buffered.getRaster() : image.getData();
        var format = PixelFormat.of(image.getColorModel(), image.getSampleModel())
                .orElseThrow(() -> new IIOException("Unsupported image: " + image.getColorModel() + ", " + image.getSampleModel()));
        return new ImageSource(raster, format);
    }

    /**
     * @param bands the bands to write, or null for all of them
     * @throws IIOException when the raster, after the band selection, isn't supported
     */
    static ImageSource of(Raster raster, int[] bands) throws IIOException {
        var selected = raster;
        if (bands != null) {
            selected = raster.createChild(raster.getMinX(), raster.getMinY(), raster.getWidth(), raster.getHeight(), raster.getMinX(),
                    raster.getMinY(), bands);
        }
        var format = PixelFormat.of(selected.getSampleModel())
                .orElseThrow(() -> new IIOException("Unsupported raster: " + raster.getSampleModel()));
        return new ImageSource(selected, format);
    }

    Rectangle bounds() {
        return raster.getBounds();
    }

    /**
     * @return the selected pixels, as the encoder input
     */
    ArgbPicture read(SourceRegion region) {
        var width = region.width();
        var samples = new int[region.sourceSpan() * raster.getNumBands()];
        var argb = new int[width * region.height()];
        for (int row = 0; row < region.height(); row++) {
            format.readRow(raster, region.x(), region.y() + row * region.yPeriod(), region.sourceSpan(), samples);
            format.toArgb(samples, region.xPeriod(), argb, row * width, width);
        }
        return new ArgbPicture(width, region.height(), argb, width);
    }
}
