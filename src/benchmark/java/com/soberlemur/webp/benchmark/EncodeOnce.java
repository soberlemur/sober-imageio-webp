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

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Path;
import java.util.List;

import javax.imageio.IIOImage;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import com.soberlemur.webp.imageio.WebPImageWriterSpi;
import com.soberlemur.webp.imageio.WebPWriteParam;
import com.soberlemur.webp.testing.CwebpArgs;

/**
 * Decodes a photo with ImageIO and writes it as WebP with the {@link com.soberlemur.webp.imageio.WebPImageWriter}, as an
 * application would, for {@link MinimumHeap}. Usage: {@code EncodeOnce <photo file> <cwebp options>}. The exit code is
 * 0 when the encode succeeds and not 0 when it fails, out of memory for example.
 */
public final class EncodeOnce {

    private EncodeOnce() {
        // main only
    }

    public static void main(String[] args) throws IOException {
        var image = Photos.image(Path.of(args[0]));
        var param = new WebPWriteParam();
        param.config(CwebpArgs.parse(List.of(args).subList(1, args.length)).config());
        var writer = new WebPImageWriterSpi().createWriterInstance();
        try (var output = new MemoryCacheImageOutputStream(OutputStream.nullOutputStream())) {
            writer.setOutput(output);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
    }
}
