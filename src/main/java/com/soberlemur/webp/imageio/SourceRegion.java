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

import javax.imageio.IIOException;
import javax.imageio.ImageWriteParam;

/**
 * The source pixels a write param selects: its source region clipped to the image, moved by the subsampling grid
 * offsets, then one pixel every {@code xPeriod} columns and {@code yPeriod} rows.
 *
 * @param x       the column of the first source pixel
 * @param y       the row of the first source pixel
 * @param width   the width of the written image
 * @param height  the height of the written image
 * @param xPeriod the horizontal subsampling
 * @param yPeriod the vertical subsampling
 */
record SourceRegion(int x, int y, int width, int height, int xPeriod, int yPeriod) {

    /**
     * @param bounds the bounds of the source image or raster
     * @throws IIOException when no pixel is selected
     */
    static SourceRegion of(Rectangle bounds, ImageWriteParam param) throws IIOException {
        var region = new Rectangle(bounds);
        if (param.getSourceRegion() != null) {
            region = region.intersection(param.getSourceRegion());
        }
        region.translate(param.getSubsamplingXOffset(), param.getSubsamplingYOffset());
        region.width -= param.getSubsamplingXOffset();
        region.height -= param.getSubsamplingYOffset();
        if (region.isEmpty()) {
            throw new IIOException("The source region selects no pixel");
        }
        var xPeriod = param.getSourceXSubsampling();
        var yPeriod = param.getSourceYSubsampling();
        return new SourceRegion(region.x, region.y, (region.width + xPeriod - 1) / xPeriod, (region.height + yPeriod - 1) / yPeriod,
                xPeriod, yPeriod);
    }

    /**
     * @return the number of source columns spanned by one written row
     */
    int sourceSpan() {
        return (width - 1) * xPeriod + 1;
    }

    /**
     * @return the source pixels the region reads, from the first selected pixel to the last
     */
    Rectangle sourceBounds() {
        return new Rectangle(x, y, sourceSpan(), (height - 1) * yPeriod + 1);
    }
}
