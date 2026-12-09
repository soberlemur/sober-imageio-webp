/*
 * Created on 09/12/26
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
package com.soberlemur.webp.benchmark;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;

import javax.imageio.ImageIO;

import com.soberlemur.webp.testing.Pam;

/**
 * The corpus photos of the speed tables in docs/PROGRESS.md, Linux Mint wallpapers by default.
 */
final class Photos {

    /** System property naming the corpus directory */
    static final String CORPUS_DIR_PROPERTY = "webp.corpus.dir";
    /** 2560x1600 */
    static final String SMALL = "jbaer_wave.jpg";
    /** 9600x5400 */
    static final String LARGE = "jpanchal_building.jpg";

    private Photos() {
        // static helpers only
    }

    /**
     * @return the decoded photo of the corpus directory as an RGBA image, as the speed tables encode it
     */
    static Pam pam(String photo) throws IOException {
        var image = image(file(photo));
        int width = image.getWidth();
        int height = image.getHeight();
        return Pam.fromArgb(width, height, image.getRGB(0, 0, width, height, null, 0, width));
    }

    /**
     * @return the file of a photo of the corpus directory, which the benchmark profile passes as a system property
     */
    static Path file(String photo) {
        var directory = System.getProperty(CORPUS_DIR_PROPERTY, "");
        if (directory.isBlank()) {
            throw new IllegalStateException("No corpus directory: set -D%s to the directory of the Linux Mint wallpapers %s and %s".formatted(
                    CORPUS_DIR_PROPERTY, SMALL, LARGE));
        }
        return Path.of(directory).resolve(photo);
    }

    /**
     * @return the photo decoded by ImageIO
     */
    static BufferedImage image(Path file) throws IOException {
        var image = ImageIO.read(file.toFile());
        if (image == null) {
            throw new IOException("Not an image ImageIO can read: " + file);
        }
        return image;
    }
}
