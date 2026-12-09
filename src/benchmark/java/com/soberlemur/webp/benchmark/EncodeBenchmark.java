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
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Warmup;
import com.soberlemur.webp.WebPEncodingException;
import com.soberlemur.webp.testing.CwebpArgs;
import com.soberlemur.webp.testing.Harness;
import com.soberlemur.webp.testing.Pam;
import com.soberlemur.webp.testing.ReferenceEncodes;

/**
 * Encodes the photos of the speed tables in docs/PROGRESS.md, from the decoded pixels to the WebP file: {@link #java}
 * with the port, {@link #libwebp} with the reference build's {@code webp_harness encode}, timed as a whole process as
 * the tables are. The options are the tables' rows.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.SingleShotTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 2)
@Measurement(iterations = 3)
@Fork(value = 1, jvmArgsAppend = "-Xmx8g")
public class EncodeBenchmark {

    @Param({ Photos.SMALL, Photos.LARGE })
    public String photo;

    @Param({ "-q 75 -m 4", "-q 0 -m 0", "-q 90 -m 6 -af", "-lossless -q 75 -m 4", "-lossless -q 0 -m 0" })
    public String options;

    private Pam pam;
    private Path directory;

    @Setup(Level.Trial)
    public void load() throws IOException {
        pam = Photos.pam(photo);
        directory = Files.createTempDirectory("webp-benchmark");
        pam.write(directory.resolve("photo.pam"));
    }

    @TearDown(Level.Trial)
    public void delete() throws IOException {
        Files.deleteIfExists(directory.resolve("photo.pam"));
        Files.deleteIfExists(directory.resolve("photo.webp"));
        Files.delete(directory);
    }

    @Benchmark
    public byte[] java() throws WebPEncodingException {
        return ReferenceEncodes.encode(pam, CwebpArgs.parse(List.of(options.split(" "))));
    }

    @Benchmark
    public String libwebp() throws IOException, InterruptedException {
        var command = new ArrayList<>(List.of("encode", directory.resolve("photo.pam").toString(), directory.resolve("photo.webp").toString()));
        command.addAll(List.of(options.split(" ")));
        return Harness.require().run("webp_harness", command.toArray(String[]::new));
    }
}
