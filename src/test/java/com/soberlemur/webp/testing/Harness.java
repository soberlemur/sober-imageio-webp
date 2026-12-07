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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Runs the tools of the native reference build (tools/reference/build.sh): the libwebp harness, cwebp, dwebp and
 * webpinfo. Only used by tests tagged {@code live} or {@code regenerate}.
 */
public final class Harness {

    /** System property holding the reference build directory, set by the libwebp-live Maven profile. */
    public static final String REFERENCE_DIR_PROPERTY = "webp.reference.dir";

    /**
     * glibc selects an FMA variant of log() at runtime on CPUs that support it, and its results differ from the portable
     * variant. The reference always runs with the portable variant (docs/DESIGN.md §3.6).
     */
    public static final Map<String, String> REFERENCE_ENVIRONMENT = Map.of("GLIBC_TUNABLES", "glibc.cpu.hwcaps=-AVX2,-FMA");

    /**
     * The fdlibm reference mode of the harness: libwebp's two log()-based entropy functions use fdlibm's log, the
     * algorithm of {@link StrictMath#log}, so remaining differences are port bugs (docs/DESIGN.md §3.6).
     */
    public static final Map<String, String> FDLIBM_LOG = Map.of("WEBP_HARNESS_LOG", "fdlibm");

    private final Path binDir;

    private Harness(Path referenceDir) {
        this.binDir = referenceDir.resolve("bin");
    }

    /**
     * @return the reference build named by {@value #REFERENCE_DIR_PROPERTY}, if it exists
     */
    public static Optional<Harness> find() {
        return Optional.ofNullable(System.getProperty(REFERENCE_DIR_PROPERTY)).filter(dir -> !dir.isBlank()).map(Path::of)
                .filter(dir -> Files.isExecutable(dir.resolve("bin").resolve("webp_harness"))).map(Harness::new);
    }

    /**
     * @return the reference build, failing the test when it is missing
     */
    public static Harness require() {
        return find().orElseThrow(() -> new IllegalStateException(
                "Reference build not found, run with -Plibwebp-live or set -D" + REFERENCE_DIR_PROPERTY));
    }

    /**
     * Runs a tool from the reference {@code bin} directory with the reference environment.
     *
     * @return the tool's standard output
     */
    public String run(String tool, String... args) throws IOException, InterruptedException {
        return run(Map.of(), tool, args);
    }

    /**
     * Runs a tool from the reference {@code bin} directory with the reference environment plus {@code environment},
     * e.g. {@code WEBP_HARNESS_LOG=fdlibm} for the fdlibm reference mode.
     *
     * @return the tool's standard output
     */
    public String run(Map<String, String> environment, String tool, String... args) throws IOException, InterruptedException {
        var command = new ArrayList<String>();
        command.add(binDir.resolve(tool).toString());
        command.addAll(List.of(args));
        var builder = new ProcessBuilder(command).redirectErrorStream(true);
        builder.environment().putAll(REFERENCE_ENVIRONMENT);
        builder.environment().putAll(environment);
        var process = builder.start();
        var output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (process.waitFor() != 0) {
            throw new IOException(String.join(" ", command) + " failed:\n" + output);
        }
        return output;
    }
}
