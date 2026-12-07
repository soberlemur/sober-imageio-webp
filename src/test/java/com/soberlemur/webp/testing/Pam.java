/*
 * Created on 25/11/26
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
package com.soberlemur.webp.testing;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * An 8-bit RGB or RGBA image in memory, written as a PAM (P7) file: the input format of the harness and of cwebp.
 *
 * @param width  image width
 * @param height image height
 * @param depth  3 (RGB) or 4 (RGB_ALPHA)
 * @param pixels interleaved samples, {@code width * height * depth} bytes
 */
public record Pam(int width, int height, int depth, byte[] pixels) {

    public Pam {
        if (pixels.length != width * height * depth) {
            throw new IllegalArgumentException("Expected " + width * height * depth + " samples, got " + pixels.length);
        }
    }

    /**
     * @param argb non-premultiplied 0xAARRGGBB pixels, row by row
     * @return the pixels as an RGBA image
     */
    public static Pam fromArgb(int width, int height, int[] argb) {
        var pixels = new byte[width * height * 4];
        for (int i = 0, s = 0; i < argb.length; i++, s += 4) {
            pixels[s] = (byte) (argb[i] >>> 16);
            pixels[s + 1] = (byte) (argb[i] >>> 8);
            pixels[s + 2] = (byte) argb[i];
            pixels[s + 3] = (byte) (argb[i] >>> 24);
        }
        return new Pam(width, height, 4, pixels);
    }

    /**
     * @param keepAlpha false to drop the alpha channel (cwebp -noalpha)
     * @return the pixels as 0xAARRGGBB, as WebPPictureImportRGBA/RGB produce for an ARGB picture
     */
    public int[] argb(boolean keepAlpha) {
        var argb = new int[width * height];
        for (int i = 0, s = 0; i < argb.length; i++, s += depth) {
            int alpha = depth == 4 && keepAlpha ? pixels[s + 3] & 0xff : 0xff;
            argb[i] = alpha << 24 | (pixels[s] & 0xff) << 16 | (pixels[s + 1] & 0xff) << 8 | (pixels[s + 2] & 0xff);
        }
        return argb;
    }

    public void write(Path path) throws IOException {
        var header = "P7\nWIDTH %d\nHEIGHT %d\nDEPTH %d\nMAXVAL 255\nTUPLTYPE %s\nENDHDR\n".formatted(width, height, depth,
                depth == 4 ? "RGB_ALPHA" : "RGB");
        var bytes = header.getBytes(StandardCharsets.US_ASCII);
        var content = new byte[bytes.length + pixels.length];
        System.arraycopy(bytes, 0, content, 0, bytes.length);
        System.arraycopy(pixels, 0, content, bytes.length, pixels.length);
        Files.write(path, content);
    }
}
