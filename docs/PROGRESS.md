# Progress

Reference: libwebp `c046d498aa287ee34477c3003099acd7b93bf508`, built by `tools/reference/build.sh` with
`-DWEBP_ENABLE_SIMD=OFF -O2 -ffp-contract=off` (gcc 13.3, glibc 2.39, cmake 3.31.6), run with glibc's portable libm
variant (`GLIBC_TUNABLES=glibc.cpu.hwcaps=-AVX2,-FMA`).

## Sync with libwebp main (2026-12-15)

The upstream commits after `c0eab7b9` that touch ported files, one commit each in upstream order (DESIGN §8.7):

| libwebp | What it changes | In the port |
|---|---|---|
| `5c32b345` | 1-colour images skip the analysis, LZ77 and clustering: `EncoderAnalyze` picks `kLZ77None`, and `EncodeImageInternal` writes the five Huffman headers directly, for smaller files | ported in `EncoderAnalysis` and `ImageEncoder`. The output changes for 1-colour images and constant alpha planes; checked against the reference built from this commit, where all the goldens match. TwelveMonkeys 3.15.3 fails with an `EOFException` on some of these files, which dwebp reads |
| `5137a539` | Rolls `5c32b345` back | rolled back too; the output is that of `c0eab7b9` again |
| `ad9b7513` | `PickBestIntra4` skips a mode when its header cost and the cheapest possible residual already cost more than the best mode so far | ported in `ModeDecision`; same output, as upstream says: no golden changed, and 303 random live cases match the reference built from this commit. Speed not measured again |
| `5beb026c` | Fixes the animation encoder, and `MKFOURCC` casts its arguments so that signed chars do not corrupt a tag | doesn't apply: animation isn't ported, and `RiffWriter` and `MetadataWriter` write the chunk names as ASCII bytes |
| `94827721` | `-fbounds-safety` annotations on the parameters of two qsort comparators, `CompareHuffmanTrees` and `PaletteCompareColorsForQsort` | doesn't apply: C compiler annotations, the order is the same |
| `a93e57f1` | Overflow and bounds checks in the image readers and writers of the command-line tools; in `tiffdec.c`, in the callbacks libtiff reads the file with | doesn't apply: the JDK's readers decode the input. The functions ported from `tiffdec.c` (`MultARGBRow`, `Unmult`, `GetScale`, `ExtractMetadataFromTIFF`) are unchanged |
| `b6521e8f` | `CheckMemoryBounds` moves from `picture_enc.c` to `utils.h`, next to the new `CheckPlaneBounds`, and rejects a negative stride that lands on NULL | doesn't apply: address checks that Java arrays make unnecessary. ENCODER_MAP.md follows the move |

The pin moved from `c0eab7b9` to `c046d498`, main's latest commit, which only touches the decoder. No golden file
changed. `known-differences.tsv` is unchanged, the harness patch still applies, and libwebp's COPYING, PATENTS and
AUTHORS are unchanged. The line counts in ENCODER_MAP.md are those of the new pin. The live suite (4,050 tests, the
corpus test skipped) and the default build (2,616 tests) pass, and so do 489 live tests with another seed.

## Second review of phase 8 (2026-12-10)

Three reviewers read the phase 8 changes again before the first release: the public API, the writer flow and the
block-based backward references. Every finding was fixed; none changes the encoder's output.

| Finding | Decision |
|---|---|
| `isCompressionLossless()` was true for near-lossless, whose output isn't lossless | fixed: true only with `nearLossless` 100 |
| `WebPEncodingException` wasn't final and had no `serialVersionUID` | fixed |
| A source subsampling close to `Integer.MAX_VALUE` overflowed the written size | fixed |
| A param of another writer lost its destination offset and type in the copy, so their warnings never fired; its progressive mode and tiling weren't reported | fixed: the warnings read the caller's param, and report a progressive mode or tiling it asks for |
| A compression type of another writer (`JPEG`, `Deflate`) failed the write with `IIOException`, a phase 8 choice | changed: encoded as `Lossy` with its quality, with a warning; `ImageWriter` says settings a writer doesn't support are ignored |
| The abort request was cleared after the first warnings, so an abort from a warning listener was lost | fixed: cleared at the start of `write` |
| `canEncodeImage(null)` threw `NullPointerException`, where `ImageWriterSpi` specifies `IllegalArgumentException` | fixed |
| A null enum reached `build()`, whose Javadoc promises `IllegalArgumentException`; the qmin > qmax message didn't name qmax | fixed: the setters reject null with `NullPointerException`; the message names both |
| `toBuilder()` repeated every field, and its test left 11 of the 26 at their defaults, so a field forgotten in 1.x would reset silently | fixed: the builder copies the values; the test sets every field and fails when an accessor has no value in it |
| `-0.0` and `0.0` gave configurations that weren't equal | fixed: -0.0 becomes 0.0, which encodes the same |
| Each block of backward references was allocated at full size, a sixteenth of the image: the pages C never writes cost nothing, but Java zeroes the whole array | fixed: the last block starts at 256 references and doubles up to the block size |
| The crunch loop emptied the backward references where libwebp frees them (`VP8LBackwardRefsClear`) | fixed: `BackwardRefs.free()` |
| The distance array of the trace-backwards pass was an `int[]`, a `uint16_t` array in C | fixed: `char[]` |
| A `RenderedImage` that isn't a `BufferedImage` was copied whole, even with subsampling | fixed: copied in strips of the selected rows, at most 2^22 samples each |
| `setFromTree` with an invalid tree removed every payload first, as `IIOMetadata`'s default does | fixed: an invalid tree changes nothing |
| An empty ICC, EXIF or XMP payload is accepted | documented: it isn't written, as cwebp skips one |
| `cloneFrom` and `swap` of backward references assume one block size | asserted |
| The hash chain's progress overflows in C (an `int` and a `uint32_t` multiplication) when the percent range times the pixel count exceeds 2^31, on the largest images | fixed with a `long` multiplication, so the percent stays in its range; below that size the values are C's |

Memory: the smallest heap for the lossless encode of the 9600×6000 photo (`-q 75 -m 4`, decoding with ImageIO
included, steps of 32 MB, `MinimumHeap`) goes from 1,568 MB before these fixes to 1,472 MB, against cwebp's peak of
1,148 MB. The growing blocks, the references freed between crunch configurations and the 16-bit distance array account
for it together; they weren't measured one by one.

Results: 2,616 tests in the default build and 4,050 in the live profile (one skipped, the corpus test, as before), all
passing with the output unchanged.

## Sync with libwebp main (2026-12-10)

The upstream commits after `940c8692` that touch ported files, ported one commit each in upstream order (DESIGN §8.7):

| libwebp | What it changes | In the port |
|---|---|---|
| `f5750d97` | `SharpYuvUpdateRGB_C` saturates to the int16 range instead of wrapping, on high-contrast input | ported in `SharpYuvDsp.updateRgb`; no golden changed |
| `81fddbc0` | SIMD speed-ups; the C clamp moves into the new `SharpYuvClipS16` | ported as `SharpYuvDsp.clipS16`; the SIMD part doesn't apply |
| `98c5cfc3` | `CheckStride` rejects an `INT_MIN` stride, which the decoder's `WebPFlipBuffer` can't negate | doesn't apply: `ArgbPicture` already rejects any stride below the width, and the port has no decoder |
| `bf6d7ec6` | `VP8LGetHistoImageSymbols` builds the tile histograms in place and remaps the tiles one row at a time (`HistogramAnalyzeInPlace`, `HistogramRemapStreaming`), so the second full set of tile histograms is gone | ported in `HistogramClustering`; same output, as upstream says |
| `44e6664b` | Overflow checks on strides in `WebPPlaneDistortion` and `CheckMemoryBounds`; `WebPPictureHasTransparency` validates the picture first | doesn't apply: `picture_psnr_enc.c` and `CheckMemoryBounds` aren't ported, Java arrays are bounds-checked, an `ArgbPicture` is validated when it is built and the encoder allocates its `YuvPicture` |
| `b7bd6648` | The 2D coefficient arrays of the VP8 encoder (`y_ac_levels`, `uv_levels`, the `tmp` blocks) become flat arrays indexed with `n * 16` | doesn't apply: the port has used flat arrays with offsets from the start (`Vp8ModeScore`, `Reconstruction`) |
| `c0eab7b9` | `VP8LGetHistoImageSymbols` merges 2 to 8 clusters into one when that costs less than a lower bound on the histogram image it saves | ported in `HistogramClustering`; two goldens changed (below) |

With the last port the pin moved from `940c8692` to `c0eab7b9`. Two golden files changed, both because of
`c0eab7b9`: the progress of `palette_large_61x37` at `-q 100 -m 6` and at `-z 9` no longer reports 43%. One of the
trials of that encode now merges its clusters into one, so it writes no histogram image and skips that image's
progress step; it isn't the trial whose output is kept, so no `.webp` golden changed. `known-differences.tsv` is
unchanged, the harness patch still applies, and libwebp's COPYING, PATENTS and AUTHORS are unchanged. No golden has a
row of tiles that no backward reference starts in, so `HistogramClusteringTest` covers that path of the streaming
remap in the default build; the live suite reaches it and matches libwebp. The live suite (4,035 tests, the corpus
test skipped) and the default build (2,601 tests) pass.

## Phase 8: architect review (2026-12-09)

Three reviewers read the library before the first release: one for the public API and errors, one for the
structure, one for the tests, build and documentation. Every finding, with its decision:

### Public API

| Finding | Decision |
|---|---|
| `WebPConfig` was a public record: adding a component, as libwebp's `WebPConfig` keeps doing, changes its public constructor | fixed: a final class with the same accessors, builder and factories, over a private record |
| `setCompressionMode(MODE_DISABLED)` threw `UnsupportedOperationException`, which `ImageWriteParam` allows only when `canWriteCompressed()` is false | fixed: the mode can be set and the write fails with `IIOException`, as with the JDK's JPEG writer |
| `WebPWriteParam.from` was public and threw `IllegalArgumentException` for a foreign compression type | fixed: package-private, `IIOException` naming the two types |
| A source band out of range failed deep in the conversion with `ArrayIndexOutOfBoundsException` | fixed: `IllegalArgumentException` naming the band |
| The rejection of an unsupported image didn't say why | fixed: the message names the colour space, sample type, sample size or band count |
| `module-info` required `java.desktop` without `transitive`, though the exported classes extend ImageIO's | fixed |
| The chunk names of `WebPMetadata`'s native format were literals | fixed: public constants `ICCP`, `EXIF`, `XMP` |
| The service provider's version was a literal | fixed: the build writes it from the project version |
| 21 internal classes and a dozen members were public without need | fixed: package-private |
| Nothing said what 1.0 keeps compatible | fixed: package Javadoc and README (the two exported packages; the output for a given libwebp commit) |

### Structure

| Finding | Decision |
|---|---|
| Package cycles: `internal.encode` with `lossless` and `lossy` through `Progress` and `EncodeStats`; `lossy` with `lossy.dsp` through `Vp8Matrix` | fixed: `Progress` and `EncodeStats` moved to `internal`, `Vp8Matrix` to `lossy.dsp` |
| Dead code: 16 unused constants of `FormatConstants`, `FastLog.rightShiftRound`, `ColorCache.hashBits`, `Progress.none` | removed |
| `PngMetadataExtractor` also held the raw-profile parser of pngdec.c | fixed: `RawProfile` |
| `VP8EncTokenLoop`, `AssignSegments`, `PickBestIntra4`, `RefineUsingDistortion` are 86 to 90 lines | kept whole with a note (DESIGN §3.8): their steps share most of their locals |
| `subSampleSize` (lossless_common.h) lives in `HistogramClustering`; `ArgbBytes` in `sharpyuv`; `PredictorTransform` is 710 lines | kept: lossless_common.h is already spread over the classes that use it, `ArgbBytes` makes no cycle, and `PredictorTransform` follows predictor_enc.c's sections |
| `LibmTablesSpikeTest` checked formulas copied into the test, two of them for SharpYuv's sRGB tables, which aren't ported | removed; `YuvGammaTest` checks the production tables and regenerates the dump |

### Errors, logging and warnings

| Finding | Decision |
|---|---|
| `WebPEncodingException` messages were the bare error names | fixed: each `WebPEncodingError` has cwebp's message, adapted to the port (for example, "an encoder buffer would exceed its maximum size of 2 GB"); the exception says "WebP encoding failed, OUT_OF_MEMORY: ..." |
| A write without output, or with an output that isn't an `ImageOutputStream`, failed with an unclear message | fixed |
| cwebp's warnings were dropped | fixed: the writer reports them to the `IIOWriteWarningListener`s, with cwebp's wording where it has one: an additional JPEG marker, PNG `eXIf` chunk or text; an `eXIf` chunk or ICC profile libpng rejects; an EXIF IFD in a TIFF; the lossy-only options in lossless mode. It also reports what it ignores: stream metadata, thumbnails, the destination type and offset, source bands on a `RenderedImage`, image metadata of an unsupported format |
| Logging | decided: no logger (DESIGN §11). SLF4J would be a runtime dependency, and `System.Logger` prints to stderr by default without saying which file a warning is about |

### Tests, build and documentation

| Finding | Decision |
|---|---|
| `tools/` was gitignored, so nobody else could rebuild the reference, run the live tests or regenerate the goldens | fixed: committed, with headers and licence notes |
| CI ran on push only, on Linux | fixed: Linux, Windows and macOS, a check that the release profile builds the Javadoc and sources jars, and a weekly live job. It ran on pull requests too until 2026-12-15, when that was dropped so that code from others doesn't run before review |
| No `.gitattributes`: the goldens could be altered by line-ending conversion | fixed: binary for `.webp`, `.alph`, `.gz`; LF for text |
| The pom lacked `<url>`, `<scm>`, `<issueManagement>` and the third-party licences; builds weren't reproducible; some plugin versions came from Maven's defaults | fixed: the metadata, `project.build.outputTimestamp`, pinned plugins, and the enforcer requiring Maven 3.9 |
| Mockito was a test dependency no test used | removed |
| `autoPublish` was `true`: a deploy went public on Maven Central at once | fixed: `false`, so a deployment waits for a manual release in the Central Portal |
| The coverage gate covered `internal` only | fixed: the whole bundle, 95% lines and 90% branches |
| `KernelBenchmark` fed the kernels random coefficients, whose random signs made `quantizeBlock` look 5 times slower than C | fixed: both sides take the forward transforms of the blocks; new figures below |
| The C times of `EncodeBenchmark` include process start and reading the PAM | measured and documented below |
| Long test names | deferred: renaming hundreds of tests gains little |
| README, DESIGN and PROGRESS had drifted, and named local paths and files outside the repository | fixed; README rewritten for 1.0. DESIGN §10 and §12 stay as the record of how the port was built |

### Memory

`BackwardRefs` now keeps libwebp's blocks, rounded up to a power of two, in place of a doubling `long[]` (DESIGN
§3.3). Smallest heap for the lossless encode of the 9600×6000 photo (`-q 75 -m 4`, decoding with ImageIO included,
steps of 32 MB): 1,888 MB before, 1,568 MB after; cwebp's peak is 1,148 MB. The time is unchanged (2560×1600
lossless `-q 75 -m 4`, best of 8, twice: 1.725 and 1.747 s before, 1.749 and 1.739 s after) and so is the output.
Most of the rest is the decoded `BufferedImage` (about 173 MB, which cwebp doesn't hold next to its own copy) and
transient copies; going further would mean departing from libwebp's allocation, so it is left as is.

### Speed

Kernels with the new data, best of 2 runs for C, JMH for Java (µs per pass over 4,096 blocks):

| Kernel | C | Java | Java / C |
|---|---|---|---|
| `tDisto4x4` | 104.8 | 179.8 | 1.72 |
| `fTransform` | 81.4 | 121.0 | 1.49 |
| `quantizeBlock` | 115.7 | 108.4 | 0.94 |
| `iTransform` | 131.6 | 107.1 | 0.81 |
| `sse4x4` | 33.1 | 32.6 | 0.98 |

The C side of `EncodeBenchmark` is the harness process, which also starts and reads the PAM. `cwebp -v` on the same
files gives the encode alone: about 0.02 s less on the 2560×1600 photo and 0.2 s less on the 9600×5400 one. Against
the encode alone, Java's phase 7 times give:

| Image | Options | C encode | Java | Java / C |
|---|---|---|---|---|
| 2560×1600 photo | `-q 75 -m 4` | 0.47 s | 0.70 s | 1.48 |
| 2560×1600 photo | `-q 0 -m 0` | 0.064 s | 0.15 s | 2.3 |
| 2560×1600 photo | lossless `-q 75 -m 4` | 1.49 s | 1.73 s | 1.16 |
| 2560×1600 photo | lossless `-q 0 -m 0` | 0.153 s | 0.17 s | 1.11 |
| 9600×5400 photo | `-q 75 -m 4` | 5.97 s | 8.65 s | 1.45 |
| 9600×5400 photo | `-q 0 -m 0` | 0.81 s | 1.63 s | 2.0 |
| 9600×5400 photo | lossless `-q 0 -m 0` | 2.35 s | 2.80 s | 1.19 |

The slow options barely change: 0.2 s is about 1% of the `-q 90 -m 6 -af` and lossless `-q 75 -m 4` times.

### Results

- 2,599 tests in the default build and 4,033 in the live profile (3.7 minutes, one skipped as before), all passing
  with the output unchanged. Coverage of the whole library: 99.2% lines, 95.5% branches.

## Phase 7: speed (2026-12-09)

### Done

- **Benchmark** (`mvn verify -Pbenchmark`, outside the default build; JMH 1.37, sources in `src/benchmark`):
  - `EncodeBenchmark` encodes the two photos of the speed tables with their five options, in Java and with the
    harness (whose time is the whole process, as before): single shots, 2 warmups and 3 measurements in one JVM with
    `-Xmx8g`;
  - `MinimumHeap` finds the smallest `-Xmx` with which `EncodeOnce` decodes a photo with ImageIO and writes it with
    the `WebPImageWriter`, as an application would;
  - `KernelBenchmark` times the hot lossy kernels on 4,096 blocks, and `src/benchmark/c/kernels.c` the same loops on
    the reference build.

  `-Dbenchmark.args` passes JMH's options and `-Dbenchmark.main` runs another main class.
- **Profiles:** JFR for Java. For C, gprof on a copy of the harness built with `-pg` (perf needs a lower
  `perf_event_paranoid`, and async-profiler isn't installed). Shares of the Java time at the start, on the
  9600×5400 photo:
  - lossy `-q 75 -m 4`: `quantizeBlock` 20%, `tTransform` 19%, `fTransform` 15%, `iTransformOne` 7%, `getSse` 5%,
    `store` 4%;
  - lossy `-q 90 -m 6 -af`: `ssimGetClipped` 35%, `trellisQuantizeBlock` 12%, `tTransform` 9%, `fTransform` 7%;
  - lossless `-q 75 -m 4`: `findBestMatches` 17%, `updateHisto` 12%, `vectorMismatch` 12%,
    `collectColorBlueTransforms` 8%;
  - lossless `-q 0 -m 0`: `findBestMatches` 23%, `vectorMismatch` 21%, `Predictors.select` 9%.

  Function by function against the C (gprof scaled to the real time), SSIM and the inverse transform already run as
  fast as C. The gap is in `quantizeBlock` (2.6 times C's time), `tTransform` (2.1), `fTransform` (1.6) and `getSse`.
  On the kernels alone: `quantizeBlock` 5.1 times C's time, `tDisto4x4` 1.7, `fTransform` 1.5, `iTransform` 1.0,
  `sse4x4` 0.7.
- **Changes kept**, each measured A/B with the output unchanged:

  | Change | Measured on | Before | After |
  |---|---|---|---|
  | `QuantizeDsp.quantizeBlock`: `Math.abs` for C's `sign ? -in[j] : in[j]`, which C2 compiles to a branch the random signs make unpredictable; the coefficient read once; the always-true `level != 0` test dropped | kernel; 9600×5400 `-q 75 -m 4` | 563 µs; 9.69 s | 345 µs; 8.76 s |
  | `Trellis`: the same `Math.abs` | 2560×1600 `-q 90 -m 6 -af`, 10 shots | 1.983 s | 1.956 s |
  | `Trellis`: the node and score arrays, allocated 11 times per block, are fields of a `Trellis` owned by the encoder | the same, 15 shots, twice | 1.948 s, 1.935 s | 1.932 s, 1.902 s |
  | `IntraPredictions`: rows of 8 and 16 samples filled by a loop rather than `Arrays.fill` | 9600×5400 `-q 0 -m 0`, 8 shots | 1.736 s | 1.633 s |
  | `VectorOps.vectorMismatch`: `Arrays.mismatch`, which compares several pixels per instruction | 2560×1600 lossless `-q 0 -m 0` and `-q 75 -m 4`, 20 shots | 182 ms, 1.778 s | 175 ms, 1.755 s |

- **Tried and dropped**, no measurable gain:
  - the SSIM moments in local variables rather than `DistoStats` fields (`-af`: 23.8 s before and after);
  - `tTransform` with 16 locals rather than its `int[16]`: the allocation goes (160 bytes per call), the time stays
    (kernel 180 and 178 µs; `-q 75 -m 4` −0.8%, within the noise);
  - `quantizeBlock` without branches, every coefficient quantized and the level selected: slower (364 µs);
  - the loop rather than `Arrays.fill` for the 4-sample rows of `HE4`: `-q 75 -m 4` unchanged.
- **Why the dense kernels stay slower:** C2's code for `tTransform` (printed with `-XX:CompileCommand=print` and
  disassembled with objdump, as there is no hsdis) unrolls both loops, forwards the values of `tmp` and keeps about
  thirty of them live, spilling to the stack: 2,032 bytes of code. gcc keeps the loops rolled and `tmp` in memory, in
  83 instructions. gcc 13 also vectorizes `FTransform_C` and `ITransformOne` with SSE2 at `-O2`, though libwebp's own
  SIMD is off; `TTransform` and `QuantizeBlock_C` stay scalar. Closing these gaps would need the Vector API, excluded,
  or code much harder to read.
- **The candidates of the plan:** the `int[16]` scratch arrays aren't the cost (above); the per-macroblock objects
  (`Vp8Residual`, `Vp8ModeScore`) take under 1% of the time each; C2 merges the bounds checks of the unrolled loads
  and `& 0xff` costs nothing (`movzbl`).
- **Threading:** cwebp with `-mt` on the 9600×5400 photo, best of 2, the same bytes: `-q 75 -m 4` 6.47 → 6.15 s
  (−5%), `-q 0 -m 0` 1.14 → 1.06 s (−7%), `-q 90 -m 6 -af` 16.66 → 16.60 s (0%), lossless `-q 75 -m 4` 24.2 →
  22.9 s (−5%), lossless `-q 0 -m 0` 2.70 → 2.70 s (0%). Too little for a new option: threading stays a non-goal.
- **Memory**, on the 9600×6000 photo:
  - smallest heap to decode it with ImageIO and write it with the `WebPImageWriter`: 512 MB lossy, 1,920 MB lossless
    (`-q 75 -m 4`, steps of 32 MB); cwebp's peak resident memory on the same pixels as PAM: 524 MB and 1,148 MB;
  - allocated per encode: 20.4 GB lossy, 5.3 GB lossless, mostly short-lived scratch arrays.
- 2,580 tests in the default build and 4,014 in the live profile (3.4 minutes, one skipped as before), all passing
  with the output unchanged. Coverage of `com.soberlemur.webp.internal`: 99.3% lines, 95.7% branches.

### Speed

Mean of 3 single shots after 2 warmups (JMH), in the same run for C (the harness process) and Java (JDK 25):

| Image | Options | C | Java before | Java after | Java / C after |
|---|---|---|---|---|---|
| 2560×1600 photo | `-q 75 -m 4` | 0.49 s | 0.78 s | 0.70 s | 1.44 |
| 2560×1600 photo | `-q 0 -m 0` | 0.09 s | 0.17 s | 0.15 s | 1.6 |
| 2560×1600 photo | `-q 90 -m 6 -af` | 1.36 s | 1.98 s | 1.90 s | 1.40 |
| 2560×1600 photo | lossless `-q 75 -m 4` | 1.52 s | 1.77 s | 1.73 s | 1.14 |
| 2560×1600 photo | lossless `-q 0 -m 0` | 0.17 s | 0.18 s | 0.17 s | 1.0 |
| 9600×5400 photo | `-q 75 -m 4` | 6.13 s | 9.69 s | 8.65 s | 1.41 |
| 9600×5400 photo | `-q 0 -m 0` | 0.99 s | 1.88 s | 1.63 s | 1.65 |
| 9600×5400 photo | `-q 90 -m 6 -af` | 16.1 s | 23.8 s | 22.4 s | 1.39 |
| 9600×5400 photo | lossless `-q 75 -m 4` | 21.4 s | 24.5 s | 23.4 s | 1.09 |
| 9600×5400 photo | lossless `-q 0 -m 0` | 2.55 s | 2.94 s | 2.80 s | 1.10 |

The 2560×1600 rows vary by up to ±15% between shots; the A/B measurements above use more shots.

### Not done, or done differently

- The lossy encoder stays at about 1.4 times C's time (1.65 at `-q 0 -m 0`), for the reasons above.
- The lossless encoder needs 1.7 times cwebp's memory. The likely cause, not measured further: its four
  `BackwardRefs` are growable arrays that double, where libwebp shares fixed-size blocks through a free list. Left to
  phase 8.
- Profiled with JFR and gprof instead of async-profiler and perf, which aren't available here.

## Phase 6: closing the gaps of phases 4 and 5 (2026-12-09)

### Done

- **Partition #0 overflow** (`Partition0LimitTest`): the default build encodes a 3968×3968 noise picture at
  `-q 100 -m 1`, whose partition #0 passes 512 KB and ends in `PARTITION0_OVERFLOW`; live, libwebp fails on it too.
  Starting over needs `RD_OPT_BASIC` and about 16 million pixels, so the two cases that do it run live only, byte for
  byte against the harness: 4096×4096 at `-q 100 -m 4 -low_memory` halves `max_i4_header_bits` twice in `StatLoop`,
  5632×5632 at `-q 70 -m 3` once in `VP8EncTokenLoop`.
- **Out of memory:** every buffer of an encode takes the limit of the output `MemoryWriter`, as all of libwebp's
  allocations share `WEBP_MAX_ALLOCABLE_MEMORY`. `OutOfMemoryTest` (19 tests) makes each token partition fail while
  it grows and while it finishes, and fails partition #0, the token loop, the alpha stream, the uncompressed alpha
  payload and the lossless stream: each ends in `OUT_OF_MEMORY` with nothing written. The few writer checks that can't
  fail say so in the code.
- **Statistics and progress in the default build:** each of the 413 lossy and lossless goldens has an `<id>.stats`
  file (the harness's `--stats` lines and the progress sequence, about 200 KB in all), compared in the default build.
  The lossless statistics, never compared with libwebp before, all matched.
- **`Wdmp.putInts`/`putLongs`** rewind the buffer, and `LossyDspReferenceTest` no longer needs its workaround
  (`WdmpTest`).
- **Branches of the lossy core:** 95.2% covered by the default build, up from 89.5%. 18 new lossy goldens
  (`LossyGoldenTest.branchCases`, 241 cases in all) reach branches the others missed, among them a skipped intra 4×4
  macroblock, a skippable macroblock with the skip probability off, a flat macroblock next to a gradient, a JPEG-like
  alpha above 0.85, a segment moved after a merge, passes without a target, and targets with methods 0 to 2. Of the
  72 branches still missed, 29 are the failing side of `assert`s. The others are:
  - unreachable, with a comment in the code saying why (for example `i4x4_lf_delta`, which libwebp leaves at 0, and
    `tlambda`, which `CheckLambdaValue` keeps at 1 or more);
  - live only: starting over after a partition #0 overflow;
  - reachable only with pictures of tens of millions of pixels: a 16 MB token partition (`PARTITION_OVERFLOW`) and the
    intra 4×4 header limit of method 2.

  Unused code removed: `Costs.entropyCost` and `levelFixedCost` and `Trellis.zigzag` (their tags moved to the tables
  they read), `Vp8EncProba.dirty()`, `Vp8EncIterator.mb()` and `mbAlpha()`, `Vp8Encoder.alphaData(byte[], int)`.
- **`Uint64`:** the C conversion from `uint64_t` to `double`, shared by `Ssim` and `HistogramClustering`
  (`Uint64Test`).
- **`MetadataWriter`:** `FILE_TOO_BIG` is reached through a package-private payload limit, and `BAD_WRITE` through a
  writer that runs out of space (`MetadataWriterTest`).
- **PNG metadata against cwebp:** `tools/reference/build.sh` builds libpng 1.6.43 (`-Dlibpng.dir`, or a clone) and
  `bin/cwebp_png`, cwebp linked with it. The live `PngMetadataReferenceTest` (579 cases, 5 seconds) compares the
  payloads the writer takes from JDK-written PNG files with cwebp's: every libpng rejection and warning-only case,
  profiles on RGB, RGBA, palette and gray images, the zlib cases, 500 profiles with random bytes in the header and tag
  table (194 kept, 306 dropped), `eXIf` byte order marks and duplicates, raw profiles, XMP texts, NULs and malformed
  raw profiles. All match. The profile and chunk builders moved to `IccProfiles` and `PngChunks`, which the unit tests
  share.
- 2,580 tests in the default build. The whole live profile passed: 4,014 tests, the default ones included, in 3.5
  minutes, with one skipped (`LosslessCorpusTest`, which needs `-Dwebp.corpus.dir`). Coverage of
  `com.soberlemur.webp.internal`: 99.2% lines, 95.7% branches; of `com.soberlemur.webp.imageio`: 99.1% lines, 92.9% branches.

### Matches libwebp byte for byte

| What | Evidence |
|---|---|
| Starting over after a partition #0 overflow, in `StatLoop` and `VP8EncTokenLoop`, and the overflow itself | 3 live cases against the harness and libwebp; the overflow also in the default build |
| Statistics and progress sequence of every lossy and lossless golden | 413 `.stats` files, default build |
| The 18 branch cases | lossy goldens, default build |
| The payloads taken from PNG files | 579 live cases against `cwebp_png` |

### Not done, or done differently

- Starting over after a partition #0 overflow is tested live only: it needs about 16 million pixels and 15 to 25
  seconds per case.
- `PARTITION_OVERFLOW` and the intra 4×4 header limit of method 2 have no test: they need pictures of tens of
  millions of pixels.
- The PNG live test leaves out the known differences of phase 5: texts of one keyword in chunks of different types,
  whose file order the JDK's tree loses (the first run of the test hit it), a zlib window smaller than the data uses,
  and an empty `iCCP`.

## Phase 5: ICC, EXIF and XMP metadata (2026-12-08)

### Done

- Ported:
  - `com.soberlemur.webp.internal.riff.MetadataWriter`: cwebp's `WriteWebPWithMetadata`, with `UpdateFlagsAndSize`,
    `WriteMetadataChunk` and the `WriteLE*` helpers (examples/cwebp.c), and `Metadata` (imageio/metadata.h);
  - `com.soberlemur.webp.imageio`: `JpegMetadataExtractor`, `PngMetadataExtractor`, `TiffMetadataExtractor` and
    `ForeignMetadata`, the metadata rules of cwebp's readers (`ExtractMetadataFromJPEG`, `StoreICCP`,
    `ExtractMetadataFromPNG`, `ProcessRawProfile`, `HexStringToBytes`, `ExtractMetadataFromTIFF`, `MetadataCopy`),
    applied to the metadata trees of the JDK's readers.
- Adapted from libpng 1.6.43: `LibpngChunks`, the checks that
  decide which `iCCP` and `eXIf` chunks libpng hands to cwebp (`png_icc_check_length`, `png_icc_check_header`,
  `png_icc_check_tag_table`, and the relevant parts of `png_handle_iCCP`, `png_inflate_read`, `png_handle_eXIf`). The
  profile is decompressed in libpng's three steps, so it is as long as its header says and the rest of the stream,
  checksum included, is never checked. libpng's licence ships in `licenses/libpng/` and the jar (LICENSING.md §3).
- Public API: `WebPMetadata` (ICC, EXIF and XMP payloads; native format `com_soberlemur_webp_image_1.0`) and
  `WebPMetadataFormat`. `WebPImageWriter` writes the metadata of the `IIOImage` as cwebp writes it with
  `-metadata all`; `convertImageMetadata` converts `WebPMetadata` and the JDK's JPEG, PNG and TIFF metadata;
  `getDefaultImageMetadata` carries the ICC profile of a non-sRGB RGB colour space. Without metadata nothing is added
  (decided on 2026-12-08), so the output of `ImageIO.write` is unchanged.
- No harness change: cwebp reads the metadata of a WebP input, so the tests give it a carrier (DESIGN.md §8.2,
  `testing.MetadataReferences`). `CwebpArgs` parses `-metadata`.
- Tests:
  - goldens, checked by the default build: `golden/metadata/` (64 cases, 268 KB): lossless, near-lossless,
    `-sharp_yuv` and `-pre 2`, with 6 `-metadata` selections on 2 kinds, and 1×1 and 37×23 images of 2 more kinds;
  - live: `ImageIoReferenceTest.metadataMatchesCwebpOnTheCarrier`, 26 image kinds × 3 option sets × 4 selections;
  - unit: `MetadataWriterTest`, `WebPMetadataTest`, `JpegMetadataExtractorTest`, `PngMetadataExtractorTest`,
    `LibpngChunksTest` (every rejection reason and warning-only case, the zlib edge cases), `TiffMetadataExtractorTest`,
    and metadata cases in `WebPImageWriterTest` and `WebPImageWriterSpiTest`.
- Traceability: `phase5.txt` (14 entries).
- 2,534 tests in the default build. The 852 live tests passed with no libm difference; they last ran before
  `LibpngChunks`, which they don't use. Coverage of `com.soberlemur.webp.internal`: 98.2% lines, 93.8% branches; of
  `com.soberlemur.webp.imageio`: 99.1% lines, 92.9% branches.

### Matches libwebp byte for byte

| What | Evidence |
|---|---|
| Files with metadata in the four layouts (lossless with and without alpha and lossy without alpha get a new VP8X chunk, lossy with alpha has its VP8X flags updated), every `-metadata` selection, odd and even payload sizes, 1×1 images | 64 committed goldens |
| Files with metadata written through ImageIO, 26 image kinds × 3 option sets × 4 selections | 312 live cases against cwebp |
| The payloads taken from PNG files: libpng's `iCCP` checks (every rejection reason), zlib edge cases, 1,800 profiles corrupted at random, `eXIf` byte order marks and precedence, raw profiles (every malformed variant of the unit tests) and XMP texts | 1,947 one-off cases against the pinned cwebp built with libpng 1.6.43; two differences, below |
| The payloads taken from JPEG files with and without JFIF (ICC in one or two segments) and from TIFF files, with 7 ICC profiles from colord | one-off cases against the system cwebp 1.3.2 (libjpeg-turbo, libtiff), whose JPEG and TIFF metadata code is the pinned commit's |

### Not done, or done differently

- **Container size limit:** cwebp computes it from `~0` as an `int`, so on 64-bit builds the check never fails and
  the RIFF size is truncated. The port uses the 32-bit limit (`MAX_CHUNK_PAYLOAD`) and throws `FILE_TOO_BIG`. No test
  reaches it: it needs more than 4 GB of payloads.
- **The reader rules have no committed test against cwebp.** The reference cwebp has no libjpeg, libpng or libtiff;
  the checks in the table above are one-off runs. For PNG, the pinned commit's cwebp was built with libpng 1.6.43 in
  a scratch directory. The JDK readers replace those libraries, with these differences:
  - PNG: the chunks before and after the image data are one list, texts are grouped by chunk type instead of file
    order, and the order of the colour chunks is lost, so libpng skipping an `iCCP` that follows a bad or duplicate
    gAMA, cHRM or sRGB chunk isn't reproduced;
  - PNG: libpng's limit for a profile is 8,000,000 bytes, which cwebp raises to the file size for larger files; the
    port keeps 8,000,000;
  - PNG, the two differences found: a zlib stream whose header declares a smaller window than its data uses (invalid
    under RFC 1950) fails in libpng and decodes in Java, whose `Inflater` always has a 32 KB window; and the JDK reader
    itself fails on an `iCCP` chunk with no compressed data, which libpng skips;
  - JPEG: the JDK reader itself rejects corrupt ICC segments when it reads the pixels, so `StoreICCP`'s checks only
    see metadata built in other ways. With a JFIF marker the profile comes from the JDK's `ICC_Profile`, which gave
    back the bytes of the file for every profile tested;
  - TIFF: the JDK reader keeps the XMP tag only when asked to read unknown tags.
- **libpng version:** the checks are those of libpng 1.6.43. The ICC profile checks are the same in every 1.6 release
  up to the latest, 1.6.59, but 1.6.59 no longer skips an `iCCP` after a bad colour chunk, sizes the "too short" check
  differently, and checks an `eXIf` chunk's whole TIFF header (`II*\0` or `MM\0*`) instead of its byte order mark. A
  cwebp built with a newer libpng differs from the port in those cases.
- **Fixed after review:** a PNG `iCCP` compressed with a preset dictionary made the extractor loop forever, and texts
  kept what follows a NUL (libpng stores them as C strings).
- **Lossy files on the YUV route** (no `-sharp_yuv` or `-pre`) aren't compared with cwebp: it decodes a WebP carrier
  straight to YUV with the decoder's conversion. Their layouts are the ones the sharp-YUV and `-pre 2` cases check.
- Not ported: `PrintMetadataInfo` and `metadata_written`, the "Ignoring additional ..." warnings, the WIC reader
  (Windows) and the WebP reader's metadata (the JDK has no WebP reader; `WebPMetadata` takes its place).

## Phase 4: lossy (VP8) and alpha (2026-12-07)

### Done

- Ported, single-threaded (`WebPConfig` has no `thread_level`, which doesn't change the output):
  - `com.soberlemur.webp.internal.lossy`, the encoder core: `LossyEncoder` (the lossy branch of `WebPEncode`),
    `Vp8Encoder` (webp_enc.c and the alpha glue of alpha_enc.c), `Vp8EncIterator` (iterator_enc.c), `Analysis`
    (analysis_enc.c), `SegmentParams`, `Reconstruction`, `Trellis`, `ModeDecision` (quant_enc.c), `Costs`,
    `ModeCosts`, `Vp8Residual`, `Vp8EncProba` (cost_enc.c, dsp/cost.c), `TokenBuffer` (token_enc.c), `Tree`
    (tree_enc.c), `CoeffCoding`, `FrameProbas`, `FrameLoop` (frame_enc.c), `FilterStrength` (filter_enc.c), `Syntax`
    (syntax_enc.c) and the vp8i_enc.h structs;
  - `com.soberlemur.webp.internal.lossy.dsp`: transforms, intra predictions, distortion metrics, quantization, histograms
    (dsp/enc.c, quant.h), the in-loop filters and clip tables of the decoder dsp (dsp/dec.c, dec_clip_tables.c), SSIM
    (dsp/ssim.c);
  - `com.soberlemur.webp.internal.picture` and `com.soberlemur.webp.internal.sharpyuv`: the ARGB to YUV(A) 4:2:0 conversion,
    plain, dithered (`-pre 2`) and sharp (`-sharp_yuv`, `-pre 4`), and the transparent-area cleanup on YUV(A);
  - `com.soberlemur.webp.internal.alpha`: the ALPH payload (alpha_enc.c, dsp/filters.c, filters_utils.c,
    quant_levels_utils.c), with lossless alpha through the phase 2 `VP8LEncodeStream`.
- `WebPEncoder` encodes lossy configurations, and `EncodeStats` gained the lossy `WebPAuxStats` fields. In lossy mode
  the `ArgbPicture` is no longer modified: the encoder works on its YUV(A) conversion.
- ImageIO: lossy works, so `ImageIO.write(image, "webp", file)` now writes like `cwebp -q 75`.
- Harness: `enc-dsp` and `yuv` commands, `encode --stats` (every `WebPAuxStats` field) and `encode -partitions`
  (`config.partitions`, which cwebp has no flag for); see DESIGN.md §8.2.
- Test helpers shared by the lossless and lossy tests: `testing.ReferenceEncodes` (random live cases, harness encodes,
  the comparison) and `testing.EncodeGoldens` (golden cases, comparison, regeneration).
- Tests:
  - goldens, checked by the default build: `golden/lossy/` (223 cases, 1.0 MB), `golden/alpha/` (377 ALPH payloads,
    283 KB), `golden/stages/lossy-dsp/` (9 kernel groups, 228 KB), `golden/stages/yuv/` (988 cases, 106 KB);
  - live: `LossyReferenceTest` (random sizes and 29 option sets, plus the full progress sequence and every statistic
    against the harness), `AlphaReferenceTest`, `LossyDspReferenceTest`, `YuvReferenceTest`, and
    `ImageIoReferenceTest` now with 8 lossy option sets; `LosslessCorpusTest` takes lossy options too;
  - unit: `LossyEncoderTest` (abort at every stage, progress, the ARGB input left untouched), `AlphaEncoderTest`,
    `AlphaFiltersTest` (each filter reversed with an unfilter written from RFC 9649), `QuantLevelsTest`,
    `EncClipTablesTest`, `YuvPictureTest`, `Vp8RandomTest`, `SharpYuvTest`, `YuvGammaTest`, `YuvDspTest`, and lossy
    cases in `WebPImageWriterTest`.
- Traceability: `phase4.txt` (core, 191 entries), `phase4-dsp.txt` (76), `phase4-yuv.txt` (80), `phase4-alpha.txt`
  (25).
- 2,366 tests in the default build, 2,896 with the live tests. Coverage of `com.soberlemur.webp.internal`: 98.2% lines,
  93.7% branches (the lossy core alone: 96.6% lines, 89.5% branches); of `com.soberlemur.webp.imageio`: 99.1% lines, 91.6%
  branches.

### Matches libwebp byte for byte

The exit gate is met with no exception: every lossy and alpha golden is byte-identical, and both
`known-differences.tsv` files are empty.

| What | Evidence |
|---|---|
| Lossy files: the 7 synthetic kinds, sizes 1×1 to 256×192 and 240×224, methods 0–6 at qualities 0–100, `-low_memory`, `-af` (with the simple filter and sharpness 6 too), `-sharp_yuv`, `-pre 1/2/4`, `-size`, `-psnr`, `-pass`, `-qrange`, `-partition_limit`, `-jpeg_like`, 1 to 8 partitions, `-segments`, `-sns`, `-f`, `-sharpness`, `-nostrong`, presets, `-exact`, `-noalpha`, alpha options | 223 committed goldens |
| Lossy files, random sizes up to 300×200, 29 option sets | 3,080 live cases (seeds 7 and 11–15) |
| Lossy files of 12 real photos, 2560×1600 to 9600×6000, with `-q 75 -m 4`, `-q 0 -m 0`, `-q 90 -m 6 -af`, `-q 50 -m 2 -sharp_yuv`, `-size 400000 -m 4 -pass 4` | 60 corpus encodes (Linux Mint wallpapers) |
| Lossy files written through ImageIO, 26 image kinds × 8 option sets | 208 live cases against cwebp on the equivalent PAM |
| Progress sequences and every `WebPAuxStats` field (PSNR compared as float bits) | 9 and 10 configurations, live |
| ALPH payloads: `-alpha_q` 0–100, `-alpha_method` 0/1, `-alpha_filter` none/fast/best, `-m` 0–6, sizes 1×1 to 1023×767 | 377 goldens, about 2,800 live cases |
| DSP kernels | about 3,000 seeded golden cases in 9 groups, up to 50,000 live cases per group, and exhaustive sweeps: `DoFilter2_C` on all 33.5M inputs, `DoFilter4_C` on all 16.7M, `NeedsFilter_C` on 65,536 pairs × 640 thresholds, the four clip tables. The live run also passed against libwebp built with UBSan |
| YUV(A) conversion and cleanup: plain, dithered at q 0/50/75/100, sharp; both cwebp import routes | 988 golden cases, 23,000 live cases; the gamma tables of yuv.c and the BT.709 tables of sharpyuv against the C dump |

### libm

No lossy or alpha encode differs between the fdlibm and the glibc reference: the lossy code uses `pow` and `log10`
only for quality mapping, PSNR and the gamma tables, and none of the cases above changed.

### Speed

Java (JDK 25, best of 3 in one JVM) against the reference C build (SIMD off, `-O2`, the time of the harness process):

| Image | Options | C | Java |
|---|---|---|---|
| 2560×1600 photo | `-q 75 -m 4` | 0.50 s | 0.77 s |
| 2560×1600 photo | `-q 0 -m 0` | 0.09 s | 0.14 s |
| 2560×1600 photo | `-q 90 -m 6 -af` | 1.4 s | 2.0 s |
| 9600×5400 photo | `-q 75 -m 4` | 6.2 s | 9.9 s |
| 9600×5400 photo | `-q 0 -m 0` | 1.0 s | 1.8 s |
| 9600×5400 photo | `-q 90 -m 6 -af` | 16.2 s | 23.9 s |

### Not done, or done differently

- **Not reached by any test:** the partition #0 overflow retry (`max_i4_header_bits` halved when partition #0 passes
  about 510 KB) and the out-of-memory paths of the bit writers. They are ported line by line.
- **Statistics are checked live only.** The ImageIO writer never asks for them; the default build covers them through
  the code paths shared with the bitstream.
- **The alpha plane is compressed before the main loop**, where libwebp may run it on a worker thread; the output is
  the same.
- Not ported on purpose: `VP8IteratorExport` and the `extra_info` map (nothing is written back to the picture), the
  `SEGMENT_VISU` and `PrintBlockInfo` debug code, the memory-freeing functions, threading, the SIMD and MIPS variants,
  the sRGB and other sharp-YUV transfer functions (only BT.709 is reachable).
- `docs/ENCODER_MAP.md` corrected: sharp YUV uses the BT.709 transfer function (the map said sRGB);
  `ConvertARGBToY_C`/`WebPConvertARGBToUV_C` are decoder-only; added `TransformWHT_C` (dec.c), `QUANTDIV`, the dsp.h
  structs, `SharpYuvConvertRowY_C`/`UV_C`.
- Known issue in shared test code: `Wdmp.putInts`/`putLongs` leave the buffer position at the end, so reading a record
  back from the same in-memory `Wdmp` fails. The DSP test works around it with a serialize-and-parse round trip.
- Possible optimisation: the transforms and `TTransform` allocate a 16-int scratch array per call, as C declares it
  locally.
- `stage` and `--dump` (DESIGN.md §8.2) are still not built: the lossy files matched from the first run.

## Phase 3: ImageIO plugin around the lossless encoder (2026-12-07)

### Done

- `com.soberlemur.webp.imageio`, exported and registered both by the module's `provides` and by
  `META-INF/services/javax.imageio.spi.ImageWriterSpi`:
  - `WebPImageWriterSpi`: names `webp`/`WebP`/`WEBP`, suffix `webp`, MIME type `image/webp`; `canEncodeImage` accepts
    RGB and gray images with integer samples of up to 16 bits, indexed or not;
  - `WebPImageWriter`: source region, subsampling, source bands (`Raster` input only); one write at the current stream
    position, with no flush; progress and abort; the 16383-pixel limit checked before any pixel is converted; failures
    as `IIOException` wrapping the `WebPEncodingException`; metadata methods return `null`;
  - `WebPWriteParam`: types `Lossy` (default) and `Lossless`, default quality 0.75, a base `WebPConfig`, the decimal
    quality mapping, cwebp's `-size`/`-psnr` pass rule (examples/cwebp.c), `MODE_DISABLED` rejected, `from()` for
    other params.
- Package-private: `ImageSource`, `SourceRegion`, `PixelFormat` (`Indexed`, `PackedArgb`, `Components`) and
  `PremultipliedAlpha`, ported from cwebp's `imageio/tiffdec.c` (`MultARGBRow`, `Unmult`, `GetScale`), `uint32_t`
  wraparound included (DESIGN.md §6).
- Tests:
  - `ImageIoReferenceTest` (tag `live`): ImageIO against cwebp, described below;
  - `ImageSourceTest`: the row conversion against `ReferenceArgb`, a per-pixel reference built on `Raster.getSample`,
    for every image kind, with region and subsampling, translated `RenderedImage`s and rasters of 1 to 4 bands;
  - `PixelFormatTest`: sample scaling, gray replication, un-premultiplication (hand-computed values, invalid input
    included), palette padding and the transparent index, rejected colour spaces and sample types;
  - `WebPImageWriterTest`: every image kind written equal to the encoder's output for its reference pixels and decoded
    back by TwelveMonkeys, stream position, progress, abort, size limits, rasters, unsupported input;
  - `WebPWriteParamTest`: all 101 integer qualities against cwebp's float, the overrides per mode, `from()`;
  - `WebPImageWriterSpiTest`: discovery through ImageIO, the service file, the module descriptor.
- `traceability/phase3.txt` (4 entries). `ImageKind` lists the 26 image kinds: the 13 predefined `BufferedImage`
  types and 13 custom layouts (gray+alpha 8/16-bit and premultiplied, RGB(A) 16-bit and premultiplied, linear RGB,
  12-bit gray, ARGB 4444, RGBA in an int, 2-, 4- and 16-bit indexed).
- 671 tests in the default build. Coverage of `com.soberlemur.webp.internal`: 98.3% lines, 95.8% branches; of
  `com.soberlemur.webp.imageio`, which the gate doesn't cover: 99.1% lines, 90.2% branches.

### Matches libwebp byte for byte

| What | Evidence |
|---|---|
| Lossless files written through ImageIO for the 26 image kinds × 5 option sets (`-q`/`-m` from 0/0 to 100/6, `-exact`, `-near_lossless 60`), 37×29 random samples | 130 live cases: `ImageIoReferenceTest` against cwebp on the equivalent PAM (the reference pixels as 8-bit RGBA). No libm difference |
| The same kinds in the default build | `WebPImageWriterTest`: equal to `WebPEncoder` on the reference pixels, and the encoder matches libwebp's goldens (phase 2) |

### Speed of the conversion

Converting a 3840×2160 photo, against a whole ImageIO write at the fastest setting (`-z 0`); at default settings
the encode takes seconds and the conversion is about 1% of it:

| Type | Conversion | Whole write (`-z 0`) |
|---|---|---|
| `TYPE_INT_ARGB` | 6.5 ms | 296 ms |
| `TYPE_INT_RGB` | 7.0 ms | 299 ms |
| `TYPE_3BYTE_BGR` | 28 ms | 328 ms |

### Not done, or done differently

- **Lossless needs an explicit param until phase 4.** The default mode encodes like cwebp's default, which is lossy,
  so `ImageIO.write(image, "webp", file)` throws `UnsupportedOperationException` for now.
- **One fast path, not one per 8-bit layout** (DESIGN.md §6): only `INT_ARGB`, `INT_ARGB_PRE` and `INT_RGB` are read
  whole. They went from 66 ms to 6.5 ms in the table above. The byte layouts stay on the generic `getPixels` path.
- **A `RenderedImage` that isn't a `BufferedImage` is copied whole** with `getData()`, not just the source region.
- No new golden files: the default build checks the plugin against the golden-verified encoder, and the live test
  checks it against cwebp.

## Phase 2: lossless (VP8L) (2026-11-25)

### Done

- Ported (`com.soberlemur.webp.internal.lossless[.dsp]`), single-threaded:
  - `vp8l_enc.c`: `LosslessEncoder` (`VP8LEncodeImage`), `CrunchLoop` (`VP8LEncodeStream`, `EncodeStreamHook`),
    `EncoderAnalysis`, `CrunchConfig`, `Vp8lEncoder` (the `VP8LEncoder` state), `ImageEncoder`, `HuffmanCodeWriter`,
    `TransformWriter`, `PaletteEncoder`;
  - `palette.c`: `Palette`, `PaletteSorter` (minimize-delta, modified Zeng, MinLA refinements);
  - `predictor_enc.c`: `PredictorTransform`, `NearLosslessResidual`, `CrossColorTransform`; `near_lossless_enc.c`:
    `NearLossless`;
  - `histogram_enc.c`, `backward_references_enc.c`, `backward_references_cost_enc.c`, `huffman_encode_utils.c`,
    `color_cache_utils.c` and the lossless DSP (`dsp/lossless_enc.c`, `dsp/lossless.c`, `lossless_common.h`).
- Public API: `WebPConfig` (record, `Builder`, `defaults()`, `preset()`, `withLosslessPreset()`, the
  `WebPValidateConfig` checks), `WebPImageHint`, `WebPPreset`, `FilterType`, `AlphaFiltering`.
- `internal.encode.WebPEncoder` (`WebPEncode`, lossless branch; the lossy branch throws
  `UnsupportedOperationException` until phase 4), `EncodeStats` (the lossless part of `WebPAuxStats`).
- `internal.picture.ArgbPicture` (`WebPValidatePicture`, `WebPPictureHasTransparency`,
  `WebPReplaceTransparentPixels`) and `AlphaProcessing`.
- `module-info` now `requires java.desktop` (ImageIO, for the corpus test now and the plugin in phase 3).
- Harness: the fdlibm mode (`WEBP_HARNESS_LOG=fdlibm`, `tools/harness/harness_fdlibm.c`, DESIGN.md §3.6).
- DESIGN.md §3.3 gained entries 5 (`transform_mem` as three arrays) and 6 (per-code Huffman arrays).
- Tests:
  - goldens: `golden/lossless/` (172 cases, 340 KB), checked by the default build;
  - live: `LosslessReferenceTest` (random sizes and options, `-Dwebp.live.seed`, `-Dwebp.live.count`),
    `LosslessCorpusTest` (opt-in, `-Dwebp.corpus.dir`), `FastLogExhaustiveTest` (tags `live`, `exhaustive`);
  - unit: `HuffmanEncoderTest` (15-bit and 7-bit limits, canonical codes, code-length tokens),
    `HuffmanCodeWriterTest` (empty, one- and two-symbol codes, full code read back), `TransformsTest` (subtract
    green, predictor, cross color and color indexing, each inverted per RFC 9649), `ColorCacheTest`,
    `DistanceCodingTest` (all 120 plane codes against the decoder's `kCodeToPlane`, prefix codes),
    `LosslessDecodeBackTest` (edge sizes up to 16383, edge contents, `exact`, errors above 16383, stats, progress and
    abort, decoded by TwelveMonkeys), `WebPConfigTest`;
  - `TraceabilityTest` reads `traceability/phase2.txt` (311 entries); a C function split into several Java methods
    may now be covered by `part of` tags only.
- 368 tests in the default build. Coverage of `com.soberlemur.webp.internal`: 98.3% lines, 95.4% branches.

### Matches libwebp byte for byte

| What | Evidence |
|---|---|
| Lossless files: 7 synthetic kinds (noise with and without alpha, gradients, 11- and 230-color palettes, solid), sizes 1×1 to 256×192, `-q`/`-m` grid, `-z 9`, `-exact`, near-lossless, `-hint graph` | 172 committed goldens |
| Lossless files, random sizes up to 300×200 and 13 option sets incl. `-noalpha`, `-z 8`, near-lossless 20 and 80 | 742 live cases (seeds 2026 and 99) |
| Lossless files of 12 real photos, 2560×1600 to 9600×6000, with `-q 75 -m 4`, `-q 0 -m 0`, `-z 9`, `-near_lossless 60` | 48 corpus encodes (Linux Mint wallpapers) |
| `FastSLog2Slow`, `FastLog2Slow` on every input in [256, 2³²) | `FastLogExhaustiveTest` against the fdlibm harness |

### libm: the implications of option 2 so far

- **No encode differs from the glibc reference.** All of the above match the reference with glibc's portable `log`
  as well as the fdlibm reference: `golden/lossless/known-differences.tsv` is empty and the live tests reported no
  libm difference.
- At function level the difference is real: `FastSLog2Slow` differs from glibc in all 4,096 blocks, `FastLog2Slow`
  in none (the 23-bit rounding hides it). The 1-ulp cost differences didn't change any choice in these encodes.

### Speed

Java (JDK 25, single encode in a warm JVM) against the reference C build (SIMD off, `-O2`):

| Image | Options | C | Java |
|---|---|---|---|
| 2560×1600 photo | `-lossless -q 75 -m 4` | 1.5 s | 2.1 s |
| 2560×1600 photo | `-lossless -q 0 -m 0` | 0.19 s | 0.23 s |
| 9600×5400 photo | `-lossless -q 75 -m 4` | 21.4 s | 25.5 s |
| 9600×5400 photo | `-lossless -q 0 -m 0` | 2.6 s | 3.0 s |

### Not done, or done differently

- **Harness `stage` commands and the `--dump` hooks were not built.** Whole files matched from the first run, so there
  was nothing to bisect. They are deferred to phase 4, where the lossy stages will need them (DESIGN.md §8.2).
- Not ported on purpose (do not look for them): threading (`thread_level` doesn't change the output), the 16-bit
  VP8L writer variant (`VP8LPutBitsInternal`), the refs block free list and cursor (replaced by `BackwardRefs`),
  `VP8LNearLosslessStub`.

## Phase 1: infrastructure and foundations (2026-11-25)

### Done

- Maven project modelled on sejda-io:
  - JPMS module `com.soberlemur.webp`, JUnit Jupiter 6.1.3, AssertJ;
  - JaCoCo gate (80% line, 70% branch on `com/soberlemur/webp/internal/**`);
  - licence files in `META-INF/LICENSE` and `META-INF/licenses/libwebp/`;
  - GitHub workflow.
- Reference tooling:
  - `tools/reference/build.sh` exports the pinned commit with `git archive`, installs a pinned cmake if needed, and
    builds pristine, patched and `-O0` trees plus the harness. It checks that no SIMD code is compiled in.
  - `tools/harness/` is the C harness: `encode`, `vp8l-bits`, `vp8-bits`, `log-blocks`, `log-values`, `tables`, with
    WDMP I/O.
  - `tools/golden/regenerate.sh` regenerates the goldens.
  - Maven profile `libwebp-live` builds the reference and runs the live tests.
- Ported:
  - `VP8LBitWriter`, `VP8BitWriter` and the `WebPMemoryWriter` and `WebPMemoryWrite` functions, from
    `bit_writer_utils.c/.h` and `picture_enc.c`;
  - the container writers `PutRIFFHeader`, `PutVP8XHeader`, `PutAlphaChunk`, `PutVP8Header`, `PutVP8FrameHeader`,
    `PutWebPHeaders` and `PutPaddingByte`;
  - `WriteRiffHeader` and `WriteImage`, `PutLE16/24/32`, and `format_constants.h`.

### Matches libwebp byte for byte

| What | Evidence |
|---|---|
| VP8L bit writer: puts of 0–32 bits, reset, clone, swap, finish, buffer growth | 10,000 seeded scripts against golden CRCs (output bytes and `NumBytes` after every op), plus 2,000 fresh random scripts per live run against the harness |
| VP8 boolean coder: `PutBit`, `PutBitUniform`, `PutBits`, `PutSignedBits`, `Finish`, `Append` | the same, with `VP8BitWriterPos` and the return value after every op |
| Container: RIFF size, chunk headers, VP8X flags and 24-bit sizes, ALPH and VP8L padding (odd and even), VP8 frame header | 12 libwebp-encoded files (lossless, lossy, lossy with compressed and raw alpha) rebuilt chunk by chunk by `RiffWriter` |
| Reference build | harness = patched harness = `-O0` harness = cwebp on 21 image/option combinations |
| `pow()`-built tables (`WebPInitGammaTables`) computed with `StrictMath.pow` | every entry (`YuvGammaTest`) |

### Doesn't match, or not decided yet

- **libm `log` in lossless entropy.** `StrictMath.log` differs from glibc on about 0.3% of the inputs of
  `FastSLog2Slow` (all 4,096 blocks of the exhaustive check). A port of glibc's portable `log` (Arm optimized-routines)
  matches on every input. This decision was pending at the end of phase 1 (DESIGN.md §3.6); it was then decided:
  option 2, `StrictMath.log` (see phase 2).
- glibc's default (FMA) `log` differs from its portable variant on a few inputs per million. No encode tried so far
  produced a different file, but the reference uses the portable variant to be safe.

### Not ported yet

- Everything else: the lossless and lossy encoders, alpha encoding, the ImageIO plugin.
- The dump patch hooks inside static functions arrive with phase 2.

### Tests and coverage

- 55 tests in the default build, 76 with `-Plibwebp-live`.
- Coverage on `com/soberlemur/webp/internal/**`: 100% lines, 97.1% branches.
