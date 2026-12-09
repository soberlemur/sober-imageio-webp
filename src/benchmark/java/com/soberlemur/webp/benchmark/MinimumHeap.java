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
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Finds the smallest heap ({@code -Xmx}, in steps of 32 MB) with which {@link EncodeOnce} decodes and encodes a corpus
 * photo, each try in a JVM of its own. Usage: {@code MinimumHeap <photo> <cwebp options>}.
 */
public final class MinimumHeap {

    private static final int STEP_MB = 32;
    private static final int MAX_MB = 16384;

    private MinimumHeap() {
        // main only
    }

    public static void main(String[] args) throws IOException, InterruptedException {
        var photo = Photos.file(args[0]);
        var options = Arrays.asList(args).subList(1, args.length);
        if (!encodes(photo, MAX_MB, options)) {
            throw new IllegalStateException("The encode fails with " + MAX_MB + " MB of heap");
        }
        // invariant: the encode fails with low steps of heap and succeeds with high steps
        int low = 0;
        int high = MAX_MB / STEP_MB;
        while (high - low > 1) {
            int middle = (low + high) >>> 1;
            if (encodes(photo, middle * STEP_MB, options)) {
                high = middle;
            } else {
                low = middle;
            }
        }
        System.out.printf("%s [%s]: smallest heap %d MB%n", args[0], String.join(" ", options), high * STEP_MB);
    }

    private static boolean encodes(Path photo, int heapMb, List<String> options) throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Xmx" + heapMb + "m", "-cp",
                System.getProperty("java.class.path"), EncodeOnce.class.getName(), photo.toString()));
        command.addAll(options);
        var process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        return process.waitFor() == 0;
    }
}
