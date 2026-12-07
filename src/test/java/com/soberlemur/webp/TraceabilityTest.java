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
package com.soberlemur.webp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every ported libwebp function of a completed phase is named by exactly one {@code @libwebp} Javadoc tag, and every tag
 * names a mapped function (task.md porting rules, docs/DESIGN.md §3.9). Expected functions are listed per phase in
 * {@code src/test/resources/traceability/phase*.txt}, as {@code <libwebp file> [<function or type>]}.
 */
class TraceabilityTest {

    private static final Path SOURCES = Path.of("src", "main", "java");
    private static final Path EXPECTED = Path.of("src", "test", "resources", "traceability");
    private static final Pattern TAG = Pattern.compile("@libwebp\\s+(\\S+)(?:\\s+(part of\\s+)?(\\w+))?");

    /**
     * @param file   the libwebp source file
     * @param name   the function or type, empty for a file-level tag
     * @param partOf true for tags of Java methods implementing part of a C function
     */
    private record Tag(String file, String name, boolean partOf) {
        String key() {
            return name.isEmpty() ? file : file + " " + name;
        }
    }

    private static List<Tag> tags() throws IOException {
        var tags = new ArrayList<Tag>();
        try (var files = Files.walk(SOURCES)) {
            for (var file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                var matcher = TAG.matcher(Files.readString(file, StandardCharsets.UTF_8));
                while (matcher.find()) {
                    tags.add(new Tag(matcher.group(1), Objects.requireNonNullElse(matcher.group(3), ""), matcher.group(2) != null));
                }
            }
        }
        return tags;
    }

    private static Set<String> expected() throws IOException {
        try (var files = Files.list(EXPECTED)) {
            return files.filter(f -> f.getFileName().toString().endsWith(".txt")).flatMap(f -> lines(f).stream())
                    .map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).map(l -> l.replaceAll("\\s+", " "))
                    .collect(Collectors.toSet());
        }
    }

    private static List<String> lines(Path file) {
        try {
            return Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    @DisplayName("Each mapped libwebp function has exactly one full @libwebp tag, or only 'part of' tags")
    void everyExpectedFunctionIsPortedOnce() throws IOException {
        var tags = tags();
        Map<String, Long> counts = tags.stream().filter(t -> !t.partOf()).collect(Collectors.groupingBy(Tag::key, Collectors.counting()));
        // A C function may also be ported as several Java methods tagged 'part of' only (docs/DESIGN.md §3.1).
        var parts = tags.stream().filter(Tag::partOf).map(Tag::key).collect(Collectors.toSet());
        var missing = expected().stream().filter(e -> !counts.containsKey(e) && !parts.contains(e)).sorted().toList();
        var duplicated = counts.entrySet().stream().filter(e -> e.getValue() > 1).map(Map.Entry::getKey).sorted().toList();
        assertThat(missing).as("mapped functions without a @libwebp tag").isEmpty();
        assertThat(duplicated).as("functions tagged more than once").isEmpty();
    }

    @Test
    @DisplayName("Every @libwebp tag names a mapped function")
    void everyTagIsMapped() throws IOException {
        var expected = expected();
        var unknown = tags().stream().map(Tag::key).filter(key -> !expected.contains(key)).collect(Collectors.toCollection(HashSet::new));
        assertThat(unknown).as("@libwebp tags not listed in src/test/resources/traceability").isEmpty();
    }
}
