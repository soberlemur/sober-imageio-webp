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

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SourceRegionTest {

    private static final Rectangle BOUNDS = new Rectangle(0, 0, 10, 7);

    @Test
    void wholeImageByDefault() throws IIOException {
        assertThat(SourceRegion.of(BOUNDS, new WebPWriteParam())).isEqualTo(new SourceRegion(0, 0, 10, 7, 1, 1));
    }

    @Test
    void imageOriginIsKept() throws IIOException {
        assertThat(SourceRegion.of(new Rectangle(10, 20, 8, 6), new WebPWriteParam())).isEqualTo(new SourceRegion(10, 20, 8, 6, 1, 1));
    }

    @Test
    void sourceRegionIsClippedToTheImage() throws IIOException {
        var param = new WebPWriteParam();
        param.setSourceRegion(new Rectangle(5, 2, 100, 100));
        assertThat(SourceRegion.of(BOUNDS, param)).isEqualTo(new SourceRegion(5, 2, 5, 5, 1, 1));
    }

    @Test
    void subsamplingKeepsThePartialLastPeriod() throws IIOException {
        var param = new WebPWriteParam();
        param.setSourceSubsampling(3, 2, 0, 0);
        var region = SourceRegion.of(BOUNDS, param);
        assertThat(region).isEqualTo(new SourceRegion(0, 0, 4, 4, 3, 2));
        assertThat(region.sourceSpan()).isEqualTo(10);
    }

    @Test
    void theLargestSubsamplingSelectsTheFirstPixel() throws IIOException {
        var param = new WebPWriteParam();
        param.setSourceSubsampling(Integer.MAX_VALUE, Integer.MAX_VALUE, 0, 0);
        var region = SourceRegion.of(BOUNDS, param);
        assertThat(region).isEqualTo(new SourceRegion(0, 0, 1, 1, Integer.MAX_VALUE, Integer.MAX_VALUE));
        assertThat(region.sourceSpan()).isEqualTo(1);
    }

    @Test
    void gridOffsetsMoveTheFirstPixel() throws IIOException {
        var param = new WebPWriteParam();
        param.setSourceSubsampling(3, 2, 1, 1);
        assertThat(SourceRegion.of(BOUNDS, param)).isEqualTo(new SourceRegion(1, 1, 3, 3, 3, 2));
    }

    @Test
    void regionOutsideTheImageIsAnError() {
        var param = new WebPWriteParam();
        param.setSourceRegion(new Rectangle(20, 20, 5, 5));
        assertThatThrownBy(() -> SourceRegion.of(BOUNDS, param)).isInstanceOf(IIOException.class);
    }
}
