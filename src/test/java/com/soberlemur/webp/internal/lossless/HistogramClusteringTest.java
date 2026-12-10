/*
 * Created on 10/12/26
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
package com.soberlemur.webp.internal.lossless;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HistogramClusteringTest {

    private static final int RED = 0xffff0000;
    private static final int BLUE = 0xff0000ff;
    private static final int WIDTH = 8;
    private static final long COPY = PixOrCopy.createCopy(WIDTH, 4 * WIDTH);

    @Test
    @DisplayName("Remapping gives the tiles no reference starts in the cluster of the tile before them, whole tile rows included")
    void remapStreamingCarriesTheClusterOverEmptyTiles() {
        // 8x8 pixels in 2x2 tiles: rows 0-1 and 6-7 are red on the left and blue on the right, and one copy starting at
        // row 2 covers rows 2-5, so tiles 5-7 and the whole tile row 8-11 have no reference of their own
        var refs = new BackwardRefs(64);
        addHalves(refs, 2);
        refs.add(COPY);
        addHalves(refs, 2);
        var clusters = new HistogramSet(2, 0);
        clusters.histogram(0).addSinglePixOrCopy(PixOrCopy.createLiteral(RED), false, 0);
        clusters.histogram(1).addSinglePixOrCopy(PixOrCopy.createLiteral(BLUE), false, 0);
        // the copy makes cluster 1 the cheaper one for the copy's tile, unlike the default cluster 0
        clusters.histogram(1).addSinglePixOrCopy(COPY, false, 0);
        clusters.histogram(0).computeCost();
        clusters.histogram(1).computeCost();
        var out = new HistogramSet(2, 0);
        var symbols = new int[16];

        HistogramClustering.histogramRemapStreaming(WIDTH, 1, 4, 4, 0, refs, clusters, out, symbols);

        assertThat(symbols).containsExactly(0, 0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 1, 1);
        assertThat(out.size()).isEqualTo(2);
        assertThat(out.histogram(0).red()[0xff]).isEqualTo(16);
        assertThat(out.histogram(1).blue()[0xff]).isEqualTo(16);
    }

    private static void addHalves(BackwardRefs refs, int rows) {
        for (int i = 0; i < rows * WIDTH; i++) {
            refs.add(PixOrCopy.createLiteral(i % WIDTH < WIDTH / 2 ? RED : BLUE));
        }
    }
}
