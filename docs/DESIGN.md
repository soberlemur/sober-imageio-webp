# Design: pure-Java WebP ImageWriter, ported from libwebp

Status: Phase 0 approved 2026-11-25 (review answers in §12). Phases 1 and 2 done (docs/PROGRESS.md), phase 2 with
`StrictMath.log` (§3.6).

Companion documents: [LICENSING.md](LICENSING.md) (third-party code and notices) and [ENCODER_MAP.md](ENCODER_MAP.md) (which
libwebp files and functions are ported).

## 1. Fixed inputs

| Item | Value |
|---|---|
| Reference | libwebp `https://github.com/webmproject/libwebp.git`, commit **`c046d498aa287ee34477c3003099acd7b93bf508`** (encoder 1.6.0). A local libwebp checkout is only read: every build happens outside it |
| Following libwebp | master follows libwebp's main branch weekly; releases are pinned to the libwebp commit in Chrome stable (§8.7) |
| Project | Maven, **Java 25**, JPMS module |
| Coordinates (approved) | groupId `com.soberlemur`, artifactId `sober-imageio-webp` (not `imageio-webp`, which TwelveMonkeys uses), module and base package **`com.soberlemur.webp`** |
| Licence | BSD-3-Clause, Sober Lemur S.r.l.; libwebp notices kept (LICENSING.md §2) |
| Style reference | `sejda-io`: pom layout (toolchains and release profiles, central publishing), `module-info.java`, the GitHub workflow, JUnit Jupiter |
| Runtime dependencies | none (`java.desktop` only) |
| Test dependencies | JUnit Jupiter 6.1.3 (same as sejda-io), AssertJ 3.27.7, Mockito 5.24.0 (only where useful), TwelveMonkeys `imageio-webp` 3.15.3 (decoding back) |
| Build tools on the dev box | JDK 25.0.5 (Liberica), Maven 3.9.11, gcc 13.3. **cmake is missing**; the reference build script installs a pinned cmake into a venv in the cache directory |

## 2. Goals, non-goals and process

Goals:

- Encode any common `RenderedImage`/`Raster` through `ImageIO` to WebP, lossless or lossy, alpha included.
- Lossless and container output byte-identical to libwebp. Lossy output byte-identical where floating point allows,
  otherwise within the documented size and PSNR limits (§8.6).
- Separate writer instances can be used on different threads at the same time: there is no mutable static state.

Non-goals: decoding, animation, mux/demux, threading inside one encode, SIMD, cwebp's crop/resize/blend options.

How the design was reached: I prepared the source research (encoder map, libm and qsort audit, the cwebp flow), then
asked the `senior-java-architect` agent for a proposal on every topic of the project brief. This document is the result.
Where I overruled or changed the architect's proposal, §11 says so and explains why.

## 3. C to Java mapping

### 3.1 The governing rule

**A Java stage boundary is a C function boundary.** Each ported C function becomes one Java method, or for very long
functions a set of methods split along the C function's own comment sections, in the same order. Its inputs and
outputs keep the C shape: the same arrays, offsets and scalars. Any C function the harness can call or dump can
therefore drive the matching Java method directly (§8.4). Idiomatic restructuring is allowed only where it can't
change a computed value (§3.8).

### 3.2 Integer types

| C | Java | Rules |
|---|---|---|
| `uint8_t` planes and bitstreams | `byte[]` | read `b[i] & 0xff`, write `(byte) v`; locals are `int` |
| `uint8_t`/`uint16_t` small tables and scratch | `int[]` | avoids masking; memory doesn't matter here |
| `int16_t` coefficient blocks | `short[]` + offset | `int16_t[16][16]` becomes `short[256]`, index `n * 16 + i` |
| `uint32_t` | `int` | `+ - * << & \| ^ ==` behave the same. `>>` becomes `>>>`; `< > <= >=` use `Integer.compareUnsigned`; `/ %` use `Integer.divideUnsigned`/`remainderUnsigned`; widening uses `Integer.toUnsignedLong`; conversion to `double` goes through `toUnsignedLong` |
| `uint64_t` | `long` | the sentinel `WEBP_UINT64_MAX` is `-1L`, so **every comparison that can see a sentinel uses `Long.compareUnsigned`** (histogram_enc.c, backward_references_enc.c). Unsigned-to-double conversion goes through one helper |
| `size_t` | `int` for pixel indices (16383² < 2³¹); `long` for byte sizes and sentinels | |

- A `uint32` that is provably below 2³¹, such as a pixel count, may use plain `int` comparisons. Each such site gets
  a one-line comment saying why.
- Signed overflow is undefined in C and wraps in Java. To catch code that depends on undefined behaviour, the
  reference is built at `-O0` and `-O2` and both must give identical output. The live profile also runs a UBSan build
  of the harness.
- Known traps the porter must handle:
  - `HashPix` multiplies in 64 bits and masks to 32.
  - `(255u << 24) / a` needs a `long` dividend.
  - `PaletteCompareColorsForQsort` sorts as **unsigned**: flip the sign bit, sort, then flip back. A palette with
    alpha ≥ 0x80 would otherwise come out in the wrong order.
  - Compiling libwebp once with `-Wsign-compare -Wextra` lists every mixed signed/unsigned comparison. Each one is
    audited in the port.

### 3.3 Pointers, structs and memory

- `const uint8_t* p, int stride` becomes `(byte[] buf, int off, int stride)`. Pointer fields into one allocation
  become `int` offsets into one array, and pointer swaps become swaps of those ints. Negative indexing (`top[-1]`,
  `nz[-1]`) keeps the same headroom offset C allocates.
- **A C allocation is never split into several Java arrays.** libwebp relies on adjacency. In `GetResidual`, for
  example, `upper_row[width]` is `current_row[0]`. Allocate where C allocates, reuse where C reuses, and clear only
  where C clears (`calloc`/`memset`). Stale data that C deliberately carries between crunch configurations is
  reproduced exactly.
- **Per-encode mutable state** (`VP8LEncoder`, `VP8Encoder`, the iterator, histograms, the hash chain, the bit
  writers, probabilities, segment info, matrices, mode scores) becomes final classes with private mutable fields and
  **record-style accessors** (`histoBits()` / `histoBits(int)`), as decided in the review. An array field's accessor
  returns the array itself, and element writes go through it. A C function whose first argument is such a struct
  becomes an instance method on that class.
- **Immutable data** becomes records: `CrunchConfig`, `Multipliers`, bit-writer marks. A C enum becomes a Java enum
  when it is used as a name. It stays a `static final int` when it is used as an index or in arithmetic.
- **Struct copies:** `*a = *b` deep-copies embedded arrays (a `copyFrom` method) and shares pointer members, exactly
  as C does.
- **No objects per pixel or per macroblock:**
  - `PixOrCopy` is packed into a `long` (mode in bits 48–49, length in 32–47, value in 0–31), the same 8 bytes C uses.
  - `VP8MBInfo` bitfields become parallel `byte[]` arrays.
  - `CostManager` intervals become index-linked parallel arrays.
  - Per-symbol objects (Huffman tree nodes, at most about 2,600) and per-tile records are fine.
- **Representation changes that are allowed**, because order is kept and no algorithm reads across the boundary:
  1. the paged `VP8TBuffer` becomes one growable array;
  2. the block-linked `VP8LBackwardRefs` keeps its blocks, rounded up to a power of two so that an index finds its
     block with a shift; its free list becomes the blocks past the size (phase 8, which measured the earlier growable
     `long[]` at 320 MB more heap). C allocates each block at full size, but the operating system provides only the
     pages C writes, while Java zeroes a whole array: so the last block starts at 256 references and doubles up to the
     block size (second review of phase 8);
  3. the `CostManager` free list becomes index-based;
  4. growable byte buffers follow libwebp's growth policy, but their capacity is capped at the largest Java array.
     Only capacity changes, never content or size.
  5. `VP8LEncoder.transform_mem` becomes three arrays: `argb`, the predictor scratch (`int` rows plus `byte`
     `max_diffs`) and `transform_data`. C reuses this one allocation across crunch configurations with a layout that
     depends on the packed width, so stale data does move between the regions. We checked that no reader crosses
     the region boundaries, and that `ComputeResidualsForTile` and `CopyImageWithPrediction` read only scratch cells
     written earlier in the same call, so the stale contents never reach the output. C's capacity accounting
     (`transform_mem_size`) is kept, because a reallocation resets `argb_content`.
  6. `GetHuffBitLengthsAndCodes`'s single `mem_buf` becomes per-code `HuffmanTreeCode` arrays. Every reader
     indexes one code only.

  Anything else needs a new entry in this list.

### 3.4 Function pointers, macros and conditional compilation

- **A DSP pointer with one implementation** (`VP8FTransform`, `VP8LSubtractGreenFromBlueAndRed`, …) becomes a direct
  static call to the ported `_C` function.
- **Mode-indexed tables** (`VP8LPredictors[16]`, `VP8LPredictorsSub[16]`, `WebPFilters[]`) become a static
  `switch (mode)` that includes the sentinel entries (`case 0, 14, 15 -> …`). Row kernels switch once per row.
- Function-like macros and `static inline` functions become `static` methods. `#define` constants become
  `static final`. A macro-generated family (`GENERATE_PREDICTOR_SUB`) becomes one method plus the switch.
- We port **exactly the branches the x86-64 reference build compiles**:
  - `WEBP_NEAR_LOSSLESS=1`
  - token buffer enabled
  - `USE_GAMMA_COMPRESSION`
  - the `BitsLog2Floor` branch, not `WEBP_HAVE_SLOW_CLZ_CTZ`
  - the 64-bit VP8L bit-writer accumulator
  - little-endian `CHANNEL_OFFSET`
  - the `thread_level == 0` paths only

### 3.5 Errors, assertions and statics

- `goto Error` becomes an exception, and the GC does the freeing. "The oldest error wins" (`WebPEncodingSetError`)
  becomes "the first exception thrown wins".
- Low-level writers keep C's own error reporting: the bit writers' `error` flag and the `int` (now `boolean`) results
  of `VP8BitWriterInit`, `VP8LBitWriterClone`, `WebPMemoryWrite` and similar. The exception is thrown where C calls
  `WebPEncodingSetError` or returns a `VP8_ENC_ERROR_*` code. For example, `WriteImage` throws `OUT_OF_MEMORY` when
  the bit writer's flag is set. In Java "cannot allocate" means "larger than the biggest array the JVM can hold"
  (`Integer.MAX_VALUE - 8`). Real heap exhaustion stays an `OutOfMemoryError`.

  | C | Java |
  |---|---|
  | `VP8_ENC_ERROR_OUT_OF_MEMORY` | `OutOfMemoryError` |
  | `BAD_WRITE` | the sink's `IOException` |
  | `INVALID_CONFIGURATION` | impossible: the config validates on construction (`IllegalArgumentException`) |
  | `USER_ABORT`, `BAD_DIMENSION`, `PARTITION0_OVERFLOW`, `PARTITION_OVERFLOW`, `FILE_TOO_BIG` | `WebPEncodingException` carrying a `WebPEncodingError` |

- C `assert` becomes Java `assert`, and Surefire runs with `-ea`. *Caveat:* JaCoCo counts each `assert` as a branch
  whose "disabled" side tests never take. We port only cheap invariant asserts and watch the branch gate (§9).
- **Tables:** every C table becomes `private static final`. That covers both `const` tables and lazily initialised
  ones (`InitTables` clip tables, `WebPInitGammaTables`, `SharpYuvInitGammaTables`, `dec_clip_tables.c`). Lazy tables
  are built in a static initializer, and JLS class initialization replaces C's `volatile tables_ok`. Tables are never
  handed out for writing. Per-encode state such as `VP8Random` is copied from a static seed table into an instance.
- **No mutable statics, enforced by two tests:**
  1. no non-final static field anywhere in the module (reflection over the module's classes);
  2. a CRC of every `static final` array, taken before and after running the golden corpus, must be unchanged. Java
     arrays are mutable, so this is the real guarantee behind "tables are never modified".

### 3.6 Floating point and libm

Java FP is strict IEEE-754 (JEP 306). The reference is x86-64 SSE scalar code with `-ffp-contract=off` and no
`-march`. So `+ - * /` and `sqrt` match exactly if types and evaluation order match. Transcription rules:

- `1.f` becomes `1f` and `1.` becomes `1.0`. `float x = 0.1;` becomes `(float) 0.1`, never `0.1f`.
- Follow C's usual arithmetic conversions literally. A `float` times a `double` is computed in `double`.
- Never reassociate an expression and never drop parentheses. `(int) (x + .5)` stays as written, never `Math.round`.
- `(uintN_t) someDouble` goes through `long` with a range assertion. Java saturates where C is undefined.
- Floating-point accumulation never uses streams, because reduction order would change the result.

libm call sites:

| Site | Domain | Plan |
|---|---|---|
| `log()` in `FastSLog2Slow_C` / `FastLog2Slow_C` (lossless entropy; the **only** FP in VP8L) | integers in [2¹⁶, 2³²) | **`StrictMath.log`, decided after the phase 1 spike, see "Spike result" and "Decision" below.** The harness (`log-blocks`, `log-values`) hashes the final integer results of both functions in 4,096 blocks of 2²⁰ values, and Java computes the same hashes. A single ulp of `log` matters here: `C·v·log(v)` reaches about 6·10¹⁶ > 2⁵³ |
| `pow()` in `WebPInitGammaTables` (yuv.c) and `SharpYuvInitGammaTables` | finite tables | Computed at class init with `StrictMath.pow`. A golden test compares them with a C dump. If any entry differs, that table becomes a literal array generated from the C dump, and the generator script is committed |
| `pow()` in `QualityToCompression`, `QualityToJPEGCompression`, `VP8SetSegmentParams` | inputs depend on quality, SNS and segment alpha | `StrictMath.pow`. The live profile runs a dense seeded comparison over the real input space; only crossings of integer truncations matter. Any residual risk is covered by the lossy fallback criteria |
| `log10()` in `frame_enc.c` `GetPSNR` (target-PSNR search) | depends on the image | `StrictMath.log10`, same treatment |
| SSIM, pass statistics, dithering | `+ - * /` and conversions only | exact if transcribed faithfully |

**Spike result (phase 1, 2026-11-25), exhaustive over [256, 2³²):**

| Java `log` | `FastLog2Slow` blocks differing | `FastSLog2Slow` blocks differing | Values differing |
|---|---|---|---|
| `StrictMath.log` (fdlibm) | 0 / 4096 | **4096 / 4096** | about 0.2–0.4% of inputs, so millions of values. An exception table is not feasible |
| `Math.log` (intrinsic) | 0 / 4096 | 4058 / 4096 | similar |
| Port of glibc's portable `log` (Arm optimized-routines `math/log.c`, the `!HAVE_FAST_FMA` main path) | 0 / 4096 | **0 / 4096** against glibc's portable variant | none |

- **glibc's own variants disagree.** On this CPU glibc uses an FMA `log` variant by default. It differs from its
  portable variant on 1 to 3 inputs per block (2,964 of 4,096 blocks), so libwebp's lossless output is, in principle,
  CPU-dependent.
- **In practice the difference rarely matters.** On 15 encodes (noise, gradients and photo-like images up to 800×600;
  lossless up to `-z 9`; lossy), the FMA and portable variants gave identical files. So did the `-O0` and `-O2` builds.
- **Gamma tables:** `StrictMath.pow` reproduces every entry of the `pow()`-built tables (`WebPInitGammaTables`, the
  sRGB and BT.709 tables of `SharpYuvInitGammaTables`). glibc gives the same tables with and without FMA. Plan
  confirmed: `StrictMath.pow` at class init (`YuvGammaTest`; the sRGB tables of SharpYuv aren't ported, §4).

**Decision (2026-11-25): option 2, `StrictMath.log`.** We measure the implications first and can switch to an Arm port
later. To keep the switch cheap and the measurement clean:

- **One call site.** The port calls `log` in exactly one place, `FastLog.log(double)`. Switching to an Arm port
  changes only that method.
- **Two references.** The harness can replace libwebp's `VP8LFastSLog2Slow`/`VP8LFastLog2Slow` pointers with
  versions that call fdlibm's `__ieee754_log`, the algorithm `StrictMath.log` specifies (environment variable
  `WEBP_HARNESS_LOG=fdlibm`, `tools/harness/harness_fdlibm.c`; inputs below 2¹⁶ still go to the original functions,
  which don't call `log`). The pointers are only set once, by `VP8LEncDspInit`, so the override sticks. A port bug shows up as a mismatch against the
  fdlibm reference. A cost of option 2 shows up as a mismatch against the glibc reference only.
- **Golden and live tests** compare with the fdlibm reference for exactness. They count and report the differences
  from the glibc reference as "libm differences" in `known-differences.tsv` and docs/PROGRESS.md.

**Phase 2 measurement (2026-11-25):** no lossless encode differs from the glibc reference: 172 goldens, 742 random
live cases and 48 encodes of real photos up to 9600×6000, including `-z 9` and near-lossless. At function level
`FastSLog2Slow` still differs in every block; those 1-ulp cost differences didn't change any choice in these encodes.

The proposal this replaced:

1. The reference is libwebp with **glibc's portable `log`**. The harness runner sets
   `GLIBC_TUNABLES=glibc.cpu.hwcaps=-AVX2,-FMA` for every reference run (already done in phase 1), which makes the
   reference reproducible on any x86-64 CPU.
2. Java's `FastSLog2Slow`/`FastLog2Slow` call a port of **Arm optimized-routines `log`** (main path only; the inputs
   are integers ≥ 65536). That code is "MIT OR Apache-2.0 WITH LLVM-exception", so it needs an extra notice.
   glibc's copy is LGPL, so we port from Arm's upstream.

The alternative is `StrictMath.log` with no third-party code. It would rely on the ties that 1-ulp cost differences
can flip being rare: the FMA experiment suggests they are, but byte identity would no longer be guaranteed on large
images.

The glibc and gcc versions of the reference build are recorded in `reference.properties` in the reference build
directory.

### 3.7 Sorting and randomness

- Both `qsort` comparators (Huffman trees; palette colours) are total orders, so any correct sort gives libwebp's
  order. Mind the unsigned palette sort above.
- `MyRand` (histogram clustering), `VP8InitRandom`/`VP8RandomBits` (dithering) are deterministic and ported exactly.

### 3.8 Reconciling the project's coding rules with a faithful port

| Coding rule | How it applies |
|---|---|
| Header on every file | Sober Lemur header; ported files get one combined header with both copyright lines, Google's per-file sentences verbatim and a paragraph pointing to `licenses/libwebp/` and `LICENSE` (LICENSING.md §2) |
| Prefer instance methods; static only for pure functions | Struct-first C functions become instance methods. Array-in/array-out kernels (predictors, transforms, costs, Huffman construction, DSP) are pure static functions, as the project brief allows. No `*Utils` classes over our own types |
| Small classes, short methods | Split C files along their own `//----` sections. 150–400 lines per class. Long C functions are split along their comment blocks in order. A function whose steps share most of its locals may stay whole, up to about 90 lines, with a "Kept whole to mirror X()" note (`VP8EncTokenLoop`, `AssignSegments`, `PickBestIntra4`, `RefineUsingDistortion`) |
| No `continue`; at most 3 branches per `if`; prefer a single return; no `return;` | `continue` is removed mechanically (`if/else`). If-ladders become `switch` expressions or nested ifs of at most 3 branches. Guard returns are allowed in ported kernels where inverting them would nest deeper than 2 levels |
| Stream API | Only in non-hot code (plugin, config, tests). Never in kernels or FP accumulation |
| Record-style accessors | Everywhere, internal per-encode state included (review decision). Inherited `ImageWriteParam` JavaBean methods stay. C `x->f += d` becomes `x.f(x.f() + d)`. In hot loops, an array field is read once into a local before the loop |
| SLF4J logging | No logger: the library has no runtime dependencies. What cwebp prints as a warning, and what the writer ignores, goes to ImageIO's `IIOWriteWarningListener`s (phase 8, §11) |
| JUnit 5 / latest Jupiter | JUnit Jupiter 6.1.3, the same Jupiter API and the version sejda-io uses (approved) |

### 3.9 Traceability

- Every class and method carries a Javadoc tag such as `@libwebp src/enc/backward_references_enc.c VP8LHashChainFill`,
  or "part of X()" for split functions. The tag is registered in `maven-javadoc-plugin` `<tags>`.
- libwebp's comments are copied with the code. Local variables keep their C names in camelCase so the two can be
  diffed side by side.
- A test scans `src/main/java` for the tags and checks them against [ENCODER_MAP.md](ENCODER_MAP.md): every mapped
  function of a finished phase must appear, and only once.

## 4. Package and class layout

The JPMS module exports only the two API packages. Everything else is internal and package-private wherever
possible. ImageIO plugins usually run on the classpath, where JPMS hides nothing, so package-private is what actually
protects the internals.

| Package | Main classes (libwebp source) |
|---|---|
| `com.soberlemur.webp` (exported) | `WebPConfig` final class + `Builder` (encode.h, config_enc.c); `WebPPreset`, `WebPImageHint`, `FilterType`, `AlphaFiltering`; `WebPEncodingException extends IOException`, `WebPEncodingError` |
| `com.soberlemur.webp.imageio` (exported) | `WebPImageWriterSpi`, `WebPImageWriter`, `WebPWriteParam` (the `-size`/`-psnr` pass rule of examples/cwebp.c), `WebPMetadata` and `WebPMetadataFormat` (the native image metadata format, §5.3). Package-private: `ImageSource` (raster and format, read row by row), `SourceRegion` (region and subsampling), `PixelFormat` with `Indexed`, `PackedArgb` and `Components` (§6), `PremultipliedAlpha` (imageio/tiffdec.c), `ForeignMetadata` (imageio/metadata.c `MetadataCopy`), `JpegMetadataExtractor`, `PngMetadataExtractor`, `TiffMetadataExtractor` (the metadata rules of imageio/jpegdec.c, pngdec.c, tiffdec.c), `RawProfile` (pngdec.c's raw-profile parser), `LibpngChunks` (libpng 1.6.43's checks of `iCCP` and `eXIf` chunks, §5.3) |
| `…internal` | `Progress` (`WebPReportProgress` + `percent_store`), `EncodeStats` (`WebPAuxStats` subset), `FormatConstants` (format_constants.h, mux_types.h), `Uint64` (C's `uint64_t` to `double`): shared by the encoders |
| `…internal.encode` | `WebPEncoder` (webp_enc.c `WebPEncode`) |
| `…internal.picture` | `ArgbPicture`, `YuvPicture` (`WebPPicture`; two types in place of the `use_argb` flag, since our input is always ARGB; `YuvPicture.cleanupTransparentArea` is picture_tools_enc.c); `YuvConversion`, `RgbAccumulation` (picture_csp_enc.c); `YuvDsp`, `YuvGamma` (dsp/yuv.c, yuv.h); `Vp8Random` (random_utils); `AlphaProcessing` (dsp/alpha_processing.c) |
| `…internal.sharpyuv` | `SharpYuv`, `SharpYuvDsp`, `SharpYuvGamma`, `SharpYuvConversionMatrix`, `ArgbBytes` (sharpyuv/*.c, BT.709 transfer function and WebP-matrix paths only) |
| `…internal.bits` | `Vp8lBitWriter`, `Vp8BitWriter` (bit_writer_utils), `MemoryWriter` (`WebPMemoryWriter`) |
| `…internal.riff` | `RiffWriter` (syntax_enc.c container functions; vp8l_enc.c `WriteRiffHeader`/`WriteImage`), `MetadataWriter` (examples/cwebp.c `WriteWebPWithMetadata`), `Metadata` (imageio/metadata.h), `FormatConstants` |
| `…internal.lossless` | `LosslessEncoder`, `CrunchLoop`, `Vp8lEncoder`, `EncoderAnalysis`, `CrunchConfig`, `ImageEncoder`, `HuffmanCodeWriter`, `TransformWriter`, `PaletteEncoder` (vp8l_enc.c); `Palette`, `PaletteSorter` (palette.c); `HuffmanEncoder` (huffman_encode_utils.c); `ColorCache`; `HashChain`, `BackwardRefs`, `PixOrCopy`, `Lz77`, `BackwardReferences` (backward_references_enc.c); `CostModel`, `CostManager`, `TraceBackwards` (backward_references_cost_enc.c); `Histogram`, `HistogramSet`, `HistogramCost`, `HistogramClustering`, `HistoQueue` (histogram_enc.c); `PredictorTransform`, `NearLosslessResidual`, `CrossColorTransform` (predictor_enc.c); `NearLossless` (near_lossless_enc.c) |
| `…internal.lossless.dsp` | `Predictors`, `FastLog`, `Entropy`, `ColorTransformDsp`, `PrefixCodes`, `VectorOps` (dsp/lossless.c, dsp/lossless_enc.c, lossless_common.h) |
| `…internal.lossy` | `LossyEncoder` (the lossy branch of `WebPEncode`); `Vp8Encoder` (vp8i_enc.h `VP8Encoder`, webp_enc.c, the alpha glue of alpha_enc.c), `Vp8EncIterator` (iterator_enc.c), `Vp8SegmentInfo`, `Vp8ModeScore`, `Vp8Constants`; `Analysis` (analysis_enc.c); `SegmentParams`, `Reconstruction`, `Trellis`, `ModeDecision` (quant_enc.c); `Costs`, `ModeCosts`, `Vp8Residual`, `Vp8EncProba` (cost_enc.c, dsp/cost.c); `TokenBuffer` (token_enc.c); `Tree` (tree_enc.c); `CoeffCoding`, `FrameProbas`, `FrameLoop` (frame_enc.c); `FilterStrength` (filter_enc.c); `Syntax` (syntax_enc.c) |
| `…internal.lossy.dsp` | `Transforms`, `IntraPredictions`, `Intra4Predictions`, `Distortion`, `BlockCopy`, `QuantizeDsp`, `Histograms`, `EncClipTables` (dsp/enc.c, quant.h), `LoopFilters`, `DecClipTables` (dsp/dec.c + dec_clip_tables.c), `Ssim` (dsp/ssim.c), `DspConstants`, `DistoStats`, `Vp8Histogram` (dsp.h), `Vp8Matrix` (vp8i_enc.h) |
| `…internal.alpha` | `AlphaEncoder` (alpha_enc.c), `AlphaFilters` (dsp/filters.c, filters_utils.c), `QuantLevels` (quant_levels_utils.c) |

(`…internal` = `com.soberlemur.webp.internal`.) The class list is indicative. The rule is to split a C file along its own
sections and never through the middle of a function.

`module-info.java`:

```java
module com.soberlemur.webp {
    // the exported writer classes extend java.desktop's ImageIO classes
    requires transitive java.desktop;
    exports com.soberlemur.webp;
    exports com.soberlemur.webp.imageio;
    provides javax.imageio.spi.ImageWriterSpi with com.soberlemur.webp.imageio.WebPImageWriterSpi;
}
```

The same SPI is also registered in `META-INF/services/javax.imageio.spi.ImageWriterSpi` for classpath users.

## 5. Public API

### 5.1 `WebPConfig`

An immutable final class that mirrors every `WebPConfig` field affecting the bitstream:

- `lossless`, `quality`, `method`, `imageHint`
- `targetSize`, `targetPsnr`, `segments`, `snsStrength`
- `filterStrength`, `filterSharpness`, `filterType`, `autofilter`
- `alphaCompression`, `alphaFiltering`, `alphaQuality`
- `pass`, `preprocessing` (bitmask 0–7, as in C), `partitions`, `partitionLimit`
- `emulateJpegSize`, `lowMemory`, `nearLossless`, `exact`, `useSharpYuv`, `qmin`, `qmax`

Behaviour:

- **Validation:** the compact constructor runs `WebPValidateConfig`'s checks with the same expressions, so
  `!(q >= 0 && q <= 100)` rejects NaN too. The `IllegalArgumentException` names the field.
- **`WebPConfig.defaults()`** = `WebPConfigInit`, which is cwebp's defaults: q75, m4, sns 50, filter 60, sharpness 0,
  strong filter, 4 segments, 1 pass, alpha q100, alpha filtering "fast", near-lossless 100, exact off.
- **`preset(WebPPreset, float quality)`** = `WebPConfigPreset`.
- **`withLosslessPreset(int level)`** = `WebPConfigLosslessPreset` (`-z 0..9`).
- **`builder()` / `toBuilder()`** have record-style setters.

Left out, with reasons:

- `thread_level`: no threading, and libwebp's output doesn't depend on it.
- `show_compressed`: it only exports the reconstructed planes and has no effect on the bitstream.
- `use_delta_palette`: reserved by libwebp.

### 5.2 `WebPWriteParam`

- Extends `ImageWriteParam`. `canWriteCompressed` is true.
- Compression types `{"Lossy", "Lossless"}`, default `"Lossy"`, default `compressionQuality` **0.75f** (cwebp's 75,
  not the inherited 1.0).
- Holds a base `WebPConfig` (`config()` / `config(WebPConfig)`, default `WebPConfig.defaults()`).
- `effectiveConfig()` applies one rule:
  - `MODE_DEFAULT` and `MODE_COPY_FROM_METADATA` (the inherited initial mode) use the base config.
  - `MODE_EXPLICIT` overrides `lossless` from the compression type and `quality` from `compressionQuality`.
  - In lossless mode, quality is libwebp's effort and `method` comes from the base config, so the result equals
    `cwebp -lossless -q X -m Y`.
- `MODE_DISABLED` can be set, as `ImageWriteParam` requires of a param whose `canWriteCompressed()` is true, and the
  write fails with `IIOException`: WebP has no uncompressed form. A foreign `ImageWriteParam` in `MODE_DISABLED` fails
  the same way.
- **Quality mapping goes through decimal text:**
  `quality = (float) new BigDecimal(Float.toString(cq)).movePointRight(2).doubleValue()`. That is what `cwebp -q`
  gets from `strtod` plus a cast to float. The naive `cq * 100f` is wrong for 7 of the 101 integer qualities (15, 27,
  30, 53, 54, 59, 60; e.g. `0.53f * 100f == 52.999996f`, checked), and lossless truncates quality to `int`.
- **cwebp's `-size`/`-psnr` rule (decided).** cwebp sets `pass = 6` when a target size or PSNR is given and
  `pass == 1` (`examples/cwebp.c:1037-1038`). `effectiveConfig()` applies the same rule, because the ImageIO layer is
  documented as "behaves like cwebp". `WebPConfig` stays pure libwebp.
- A plain `ImageWriteParam` is adapted with `WebPWriteParam.from(param, warnings)`, which copies mode, type, quality,
  region, subsampling and source bands. A compression type other than `"Lossy"` and `"Lossless"` (a JPEG writer's
  `"JPEG"`, for example) is encoded as `"Lossy"` with its quality, with a warning: `ImageWriter` says settings a writer
  doesn't support are ignored, and generic conversion code passes the source format's param (decided 2026-12-10;
  phase 8 had made it an `IIOException`).

### 5.3 `WebPImageWriterSpi` and `WebPImageWriter`

- **SPI:** format names `webp`, `WebP`, `WEBP`; suffix `webp`; MIME type `image/webp`; output type
  `ImageOutputStream`. `canEncodeImage` asks the converter whether it supports the ColorModel and SampleModel.
- **`canWriteRasters()` returns true.** Source region and subsampling are honoured inside the converter.
  `sourceBands` is honoured only for `Raster` input. Destination offset and type are ignored with a warning, as are the
  progressive mode and tiling a foreign param asks for (`MODE_DEFAULT` or `MODE_EXPLICIT`).
- **`canEncodeImage(null)`** throws `IllegalArgumentException`, as `ImageWriterSpi` specifies.
- **Metadata (phase 5):**
  - `WebPMetadata` holds the three payloads cwebp copies: ICC profile, EXIF, XMP. Its native format,
    `com_soberlemur_webp_image_1.0`, has a root with optional `ICCP`, `EXIF` and `XMP` children, each with a `byte[]` user
    object (`WebPMetadataFormat`, `CHILD_POLICY_SOME`). The standard format is not supported: it has no place for
    these payloads.
  - `write` takes the `IIOImage` metadata: a `WebPMetadata`, or the native metadata of the JDK's JPEG, PNG and TIFF
    readers, converted with the rules of cwebp's readers (below). The file is then `WriteWebPWithMetadata`'s output
    for the encoded image with `-metadata all`: VP8X added or its flags updated, ICCP before the image, EXIF and XMP
    after it. Other metadata formats, stream metadata and thumbnails are ignored.
  - **No metadata, no chunk (decided 2026-12-08).** Without metadata, as with `ImageIO.write`, nothing is added, as
    with cwebp's default `-metadata none`, even for an image whose colour space has an ICC profile.
    `getDefaultImageMetadata(type, param)` carries the profile of an RGB `ICC_ColorSpace` other than sRGB (gray
    profiles don't apply to the RGB samples WebP stores), so passing it is the equivalent of `-metadata icc`.
  - `convertImageMetadata` ports what cwebp's readers take: JPEG APP1 `Exif\0\0` and XMP markers (first of each
    wins) and the APP2 ICC segments reassembled by `StoreICCP` with its checks (the JDK reassembles them itself into
    `app2ICC` when the file has a JFIF marker); PNG `eXIf` (an unknown chunk for the JDK), the raw profile and
    `XML:com.adobe.xmp` texts with `ProcessRawProfile`'s strtol-based parsing, and the inflated `iCCP`; TIFF tags
    34675 and 700 of the first IFD (the JDK keeps 700 only when reading unknown tags), no EXIF, as in cwebp.
    Texts end at their first NUL, as libpng stores them. `iCCP` and `eXIf` chunks go through libpng 1.6.43's checks
    (`LibpngChunks`, adapted from png.c and pngrutil.c, decided 2026-12-08): libpng drops a profile that doesn't fit
    the image or is malformed, and decompresses it in three steps, so a profile is as long as its header says and
    what follows it in the stream is never checked. Differences from libpng: the chunks before and after the image
    data are one list, texts are grouped by chunk type instead of file order, and the order of the colour chunks is
    lost, so the cases where libpng skips an `iCCP` after a bad or duplicate gAMA, cHRM or sRGB chunk aren't
    reproduced (the JDK tree imposes all three); see PROGRESS.md, phase 5. An empty payload, a malformed raw profile or corrupt ICC
    segments fail the conversion as they fail cwebp's read: `IllegalArgumentException` from `convertImageMetadata`,
    `IIOException` from `write`, before anything is encoded or written.
- **Output:** the encoder writes into a `MemoryWriter`, then the writer makes **one**
  `output.write(buf, 0, size)` at the stream's current position. libwebp computes every RIFF and chunk size before
  emitting anything, so no seek or fix-up is ever needed. A stream that doesn't start at 0 is handled for free, and an
  abort or error leaves nothing written. The stream is neither flushed nor closed, so the caller can still seek back
  before the WebP data, for example to patch a header of its own.
- **Progress and abort:**
  - `clearAbortRequest()` first, before any warning, so an abort from a warning listener holds; then
    `processImageStarted(0)`. An abort requested from a warning or from `imageStarted` stops there, before any pixel is
    converted.
  - The progress hook calls `processImageProgress(percent)` and returns `!abortRequested()`.
  - `USER_ABORT` leads to `processWriteAborted()` and a normal return with nothing written.
  - The alpha encoder's inner lossless pass gets no hook, as in C, where it uses a fresh picture.
- **Dimensions** are checked (1..16383) before conversion and allocation. Too large means `IIOException`
  (`BAD_DIMENSION`).

## 6. Input conversion

Target: an `int[]` of non-premultiplied `0xAARRGGBB` with `stride == width`, which is what
`WebPPictureImportRGBA`/`WebPPictureAlloc` produce. cwebp's direct RGBA→YUVA import (lossy, `use_argb = 0`) and our
ARGB→YUVA route both end in `ImportYUVAFromRGBA` with the same arguments. So going through ARGB first still matches
cwebp byte for byte. The harness-vs-cwebp check (§8.2) verifies this.

**Rule from the review: do what libwebp and cwebp do.** The library itself accepts only 8-bit, non-premultiplied
RGB(A). Everything else is turned into that by cwebp's readers (`imageio/*dec.c`), so each case below follows those
readers, and where they disagree it says so.

Dispatch is on **ColorModel and SampleModel structure, not `getType()`**: ImageIO returns `TYPE_CUSTOM` for gray+alpha
and for 16-bit images. Rows are read with `Raster.getDataElements`/`getPixels`/`getSamples` into reusable row buffers.
`DataBuffer.getData()` is never called, because it permanently disables Java2D acceleration of the caller's image.

| Source | Rule |
|---|---|
| `IndexColorModel` (BYTE_INDEXED, BYTE_BINARY, 1/2/4/8/16-bit indexed) | LUT from `getRGBs()`, which carries alpha and the transparent index, padded to 2^bits entries with opaque black |
| Gray colour space (BYTE_GRAY, USHORT_GRAY, gray+alpha customs) | **Raw sample replicated R=G=B**, which is what every cwebp reader does (PNG `png_set_gray_to_rgb`, PNM, JPEG gray→RGB, TIFF RGBA). Never `getRGB`, which treats CS_GRAY as linear and turns 128 into about 186 |
| sRGB `DirectColorModel` (INT_ARGB/RGB/BGR/ARGB_PRE, USHORT_565/555, custom masks) | INT_ARGB, INT_ARGB_PRE and INT_RGB (8-bit masks in ARGB order, int data) are read whole with `getDataElements`; INT_RGB gets `\| 0xff000000`. Other masks go through `getPixels`, which extracts each band, then are rescaled |
| sRGB `ComponentColorModel` (3BYTE_BGR, 4BYTE_ABGR(_PRE), 8/16-bit RGB(A)) | `getPixels` returns samples in ColorModel band order, so BGR and ABGR need no special case |
| Any other RGB colour space (ICC RGB such as Adobe RGB or Display P3, CS_LINEAR_RGB), or a gray one | **Samples passed through unchanged**, with no colour conversion; gray is replicated as above. This is what libwebp and every cwebp reader do: no colour management, and the ICC profile goes into an ICCP chunk only when passed as metadata (§5.3), as cwebp's default `-metadata none` drops it |
| Colour spaces that aren't RGB or gray (CMYK, YCbCr, Lab, XYZ, HSV, …) and float/double samples | **Rejected**: `canEncodeImage` returns false, and `write` throws `IIOException`. libwebp can't take these, and cwebp has no single behaviour for them (its JPEG reader fails on CMYK, libtiff converts naively). The caller converts first |
| `Raster` without a ColorModel | 1 band = gray, 2 = gray+alpha, 3 = RGB, 4 = RGBA (non-premultiplied). Integer samples ≤ 16 bits, otherwise `IIOException` |
| `RenderedImage` that isn't a `BufferedImage` | `getData(Rectangle)` in strips of the selected rows, at most 2^22 samples each, plus its ColorModel, then the same dispatch |

Sample scaling:

- **16 bits to 8 bits: truncate (`v >>> 8`), decided in the review.** This is cwebp's PNG reader
  (`png_set_strip_16`). cwebp's PNM and TIFF readers round instead: PNM uses `(v*255 + max/2)/max` and libtiff's RGBA
  reader uses `(v + 128)/257`, which give the same result for every 16-bit value (checked). Truncation and rounding
  differ on 16,256 of the 65,536 values, by at most 1. A `BufferedImage` doesn't record its file format, and 16-bit
  images in Java come from PNG in practice. With truncation, `ImageIO.read(png16)` + write equals `cwebp png16`.
- **Other widths above 8 bits** (a 12-bit ColorModel, for example) are truncated the same way, `v >>> (bits - 8)`.
  The ColorModel's component size counts, not the data type's, and bits above it are ignored.
- **Fewer than 8 bits and 5/6-bit masks:** `(v * 255 + max / 2) / max`. For 1, 2 and 4 bits this equals libpng's
  expansion.
- **Premultiplied alpha:** reduce to 8 bits, then un-premultiply exactly like cwebp's TIFF reader does for associated
  alpha: `imageio/tiffdec.c` `MultARGBRow`, `Unmult` and `GetScale`. That code is "taken from dsp/alpha_processing":
  24-bit fixed point, alpha 0 gives RGB 0, and a clamp to 255 for invalid input where a channel is larger than
  alpha. The clamp catches only part of that input: `x * mult` is computed in `uint32_t` and wraps around (alpha 1 and
  colour 2 give 254, not 255). The port keeps the wraparound. Using cwebp's own code means this is not a deviation.
- **cwebp behaviour we can't reproduce, and don't need to:** cwebp's PNG reader applies gamma correction when a PNG has
  a `gAMA` chunk other than 1/2.2 (`png_set_gamma(png, 2.2, image_gamma)`; `sRGB` and gAMA 1/2.2 are no-ops). A
  `BufferedImage` doesn't carry `gAMA`, because Java's PNG reader leaves it in the metadata. Our equivalence contract
  is the same output for *the same pixels* (PAM input, §8.2), not for the same PNG file.
- **Subsampling** happens inside the row loop, with no intermediate image.

A deliberately slow reference converter in the tests (`getSample` per pixel plus the rules above) checks every fast
path, for every BufferedImage type.

## 7. Encoding flow (mirrors `WebPEncode`)

1. Validate the config (already done when it is built) and the dimensions.
2. **Lossless:**
   - if `!exact`, `WebPReplaceTransparentPixels(pic, 0)`;
   - `VP8LEncodeImage`: analysis, then the crunch configurations tried in order in one thread, then the smallest
     result is written;
   - output is `RIFF + VP8L`.
3. **Lossy:**
   - ARGB to YUVA: sharp YUV if `useSharpYuv` or `preprocessing & 4`; otherwise dithered when `preprocessing & 2`;
   - if `!exact`, `WebPCleanupTransparentArea` on the YUVA picture;
   - `InitVP8Encoder`, `VP8EncAnalyze`, `VP8EncStartAlpha`;
   - `VP8EncLoop`, or `VP8EncTokenLoop` when `rd_opt_level >= RD_OPT_BASIC`;
   - `VP8EncFinishAlpha`, `VP8EncWrite`;
   - output is `RIFF + [VP8X + ALPH] + VP8`.

Progress percentages follow libwebp's `WebPReportProgress` calls exactly. Tests compare the sequence of progress
values with the harness's, which catches control-flow divergence early.

## 8. Verification

### 8.1 Reference build (`tools/reference/build.sh`)

- **Source:** takes `LIBWEBP_DIR`, or clones the pinned commit into the cache. Refuses to run unless
  `git rev-parse HEAD` is the pinned commit. Builds from a `git archive` export, so the checkout is never written to.
- **Location:** `${XDG_CACHE_HOME:-~/.cache}/imageio-webp/reference/<commit>-<flags-hash>/`. It survives `mvn clean`
  and stays outside both repositories.
- **cmake:** the system one if present, otherwise `pip install cmake==<pinned>` into a venv in the cache.
- **Configuration:** `-DWEBP_ENABLE_SIMD=OFF`, `CMAKE_C_FLAGS_RELEASE="-O2 -DNDEBUG -ffp-contract=off"`, no `-march`,
  with cwebp, dwebp and webpinfo built.
  - `WEBP_ENABLE_SIMD=OFF` matters because on x86-64 `__SSE2__` is always defined, so only the config-header route
    disables SIMD. `makefile.unix` would not.
  - The harness compiles with `-DHAVE_CONFIG_H` and the generated include path. Otherwise `cpu.h` would turn SSE2 back
    on inside the harness translation unit.
- **Sanity checks:**
  - no SIMD text symbols in the library (`nm`);
  - the `-O0` build gives the same bytes as `-O2` on the smoke set;
  - harness output equals `cwebp` output for the same flags.
- **libpng:** for the PNG metadata tests the script also builds libpng 1.6.43 (`LIBPNG_DIR`, or a clone of
  `ed217e3e…`) as a static library, and a second cwebp linked with it, `bin/cwebp_png`. zlib comes from the system.
  `nm` checks that `cwebp_png` contains libpng.
- gcc, glibc and cmake versions and the libpng commit are written to `reference.properties`.

### 8.2 C harness (`tools/harness/`, our own code)

- **`encode`:** `encode --in x.pam --out y.webp [cwebp flag subset] [--progress] [--stats]`. The input is PAM or raw
  RGBA, never PNG, so there is no PNG decoding or colour conversion on either side. The flag vocabulary matches a
  test-side `CwebpArgs` parser, including preset ordering, the `-z` override and the `-size`/`-psnr` pass rule.
- **`stage`:** `stage <name> --in in.wdmp --out out.wdmp` calls libwebp's **extern internal functions** directly,
  through internal headers. Most of the pipeline is extern:
  - `VP8LCreateHuffmanTree`, `VP8LHashChainFill`, `VP8LGetBackwardReferences`, `VP8LGetHistoImageSymbols`
  - `VP8LResidualImage`, `VP8LColorSpaceTransform`, `VP8ApplyNearLossless`
  - `GetColorPalette`, `PaletteSort`, `VP8LDistanceToPlaneCode`
  - both bit writers, the picture conversions
  - `VP8CalculateLevelCosts`, `VP8EncAnalyze`, `VP8Decimate`
  - every DSP pointer after its `*DspInit`
- **`--dump`:** for what static functions hide, a **small patch (approved) is applied to the exported copy only**
  (`tools/reference/patches/`, weak no-op hooks). It dumps:
  - lossless: per crunch configuration, the transformed ARGB, transform images, final references, cache bits,
    histogram symbols, Huffman code lengths and the bitstream;
  - lossy: segment map and alphas, per-macroblock modes, skip, nz and levels, the token buffer, final probabilities.

  The patched build must produce byte-identical `.webp` files to the pristine one, checked automatically. Goldens
  always come from the pristine build. As of phase 1 the patch holds a single accessor for the static gamma tables of
  `yuv.c` (`tools/reference/patches/0001-harness-gamma-table-accessor.patch`). The hooks inside static functions
  arrive with the stages that need them.
- **Implemented in phase 1:**
  - `encode` (with `--progress`);
  - `vp8l-bits`, `vp8-bits` (operation scripts);
  - `log-blocks`, `log-values` (exhaustive libm check);
  - `tables`.

  `ReferenceBuildSanityTest` (live) checks pristine harness = patched harness = `-O0` harness = cwebp, on 21
  image/option combinations.
- **Added in phase 4:**
  - `enc-dsp <in.wdmp> <out.wdmp>`: the lossy DSP kernels through their pointers after `VP8EncDspInit`,
    `VP8DspInit` and `VP8SSIMDspInit` (`harness_enc_dsp.c`);
  - `yuv <in.pam> <out.wdmp> <argb|sharp|import> [--dithering <float>] [--cleanup]`: the YUV(A) conversions and the
    transparent-area cleanup (`harness_yuv.c`);
  - `encode --stats <file>`: every `WebPAuxStats` field, floats as bit patterns;
  - `encode -partitions <0..3>`: sets `config.partitions`, which cwebp has no flag for (the only non-cwebp option;
    `CwebpArgs` accepts it too).

  `stage` and `--dump` are still not built: the lossy files matched libwebp from the first run, as the lossless ones
  had, so there was nothing to bisect.
- **Phase 5 needs no harness change.** The reference cwebp has no PNG, JPEG or TIFF library, but it reads the ICCP,
  EXIF and XMP chunks of a WebP input. The metadata tests give it a carrier, the lossless `-exact` WebP file of the
  pixels with every payload, under options that make cwebp decode the carrier to ARGB (lossless, `-sharp_yuv`,
  `-pre`), so its picture equals the PAM one. Its output is then compared with ours (`MetadataReferences`).

### 8.3 Dump format (WDMP)

- Little-endian: `"WDMP"`, `u32 version`, then records of `u16 nameLen`, UTF-8 name, `u8 type` (u8, i16, u16, i32,
  u32, i64, u64, f64), `u32 count`, payload.
- Names are hierarchical (`crunch[2].refs`).
- Stored compressed with `gzip -n -9`, so the files are deterministic.
- Written by about 40 lines of C and read by a test-scope Java `StageDump` (about 100 lines: `ints(name)`,
  `bytes(name)`, `longs(name)`, `scalar(name)`).

### 8.4 Golden files (committed, read by pure-Java tests)

```
src/test/resources/golden/
  bits/vp8l-bits.wdmp.gz        phase 1: seed, count, per-case output length and CRC32s of 10,000 scripts
  bits/vp8-bits.wdmp.gz         phase 1: same for the VP8 boolean coder
  container/<case>.webp         phase 1: libwebp files rebuilt chunk by chunk by RiffWriter
  tables/libwebp-tables.wdmp.gz phase 1: kLog2Table, kSLog2Table, yuv.c and sharpyuv gamma tables
  lossless/cases.tsv            phase 2: id, generator spec (kind, w, h, seed), input CRC32, cwebp-style args
  lossless/<id>.webp
  lossy/cases.tsv, <id>.webp, known-differences.tsv (id, documented cause)
  metadata/cases.tsv, <id>.webp phase 5: cwebp -metadata output for the carrier, payloads generated from the seed
  stages/<stage>/<id>.wdmp.gz   stage inputs and expected outputs
```

The reference build writes its commit, flags and gcc/glibc/cmake versions to `reference.properties` in its build
directory. Each golden test names the cases it covers. Golden files are regenerated with
`tools/golden/regenerate.sh` (the tests tagged `regenerate`).

- **Inputs are regenerated in Java from the committed spec** with a self-contained SplitMix64 (not
  `SplittableRandom`, which is not guaranteed stable across JDKs). The committed CRC32 detects any drift in the
  generator. This keeps the repository small without making the inputs opaque.
- **Kinds of image:**
  - solid colour, gradients, noise, text-like, photo-like;
  - palettes of 2/16/17/224/225/255/256/257 colours, so palette mode turns on and off at its thresholds;
  - alpha: opaque, binary, gradient, fully transparent, transparent with garbage RGB;
  - sizes 1×1, 1×N, N×1, odd, 16383×1;
  - a few images of 300×300 or more, to exercise the `log` path above 65,535.
- Budget: under 10 MB.
- `tools/golden/regenerate.sh` builds the reference, runs the test-scope `GoldenCorpus` main to write the PAMs, runs
  the pristine and dump harness builds, gzips the results and writes the manifests.

### 8.5 Test layers

- **Unit tests,** the list in the project brief:
  - bit writer;
  - Huffman: 15-bit limit, canonical codes, code-length code, one- and two-symbol cases;
  - each transform;
  - colour-cache hashing;
  - distance coding with the 120-entry map;
  - chunk sizes, odd-size padding and VP8X flags;
  - SPI discovery, MIME type and suffix;
  - parameter validation;
  - every BufferedImage type;
  - edge sizes and contents.

  Maximum-size tests use 16383×1 and 1×16383. A full 16383² image is a 1 GB `int[]`; it runs only in the live
  profile, if at all. 16384 must fail.
- **Stage tests** load a WDMP, call the Java method with the same arguments and compare. For example: refs and
  `cache_bits` for `BackwardReferences`, code lengths for `HuffmanEncoder`, the transformed image for
  `PredictorTransform`. One assertion helper reports the first differing index, decodes chunk context for `.webp`
  files, and saves the actual output under `target/golden-failures/`.
- **Golden file tests:** encode each case, and compare the bytes, every statistic and the progress sequence. Lossy and
  lossless goldens store the harness `--stats` output followed by a `progress` line in `<id>.stats`.
- **Decode-back tests (TwelveMonkeys):**
  - lossless with `exact`: every pixel equal;
  - lossless without `exact`: pixels with alpha 0 must keep alpha 0, and their RGB is *unconstrained*;
    `WebPReplaceTransparentPixels` zeroes it, but the predictor may then rewrite it (`GetResidual`);
  - lossy with `alphaQuality` 100: the decoded alpha equals the source alpha.
- **Live profile** (`mvn verify -Plibwebp-live`):
  - exec-maven-plugin runs the build script, which is idempotent and cached;
  - tests tagged `@Tag("live")` call the harness with `ProcessBuilder`;
  - configured by `-Dwebp.live.seed` (fixed default, `random` allowed), `-Dwebp.live.count` (default 500) and
    `-Dwebp.live.case` (rerun one case);
  - failures save the input, both outputs and the seed to `target/live-failures/`, ready to promote to goldens;
  - it also runs the libm checks, the `pow` sampling, the UBSan pass, the `-O0`/`-O2` comparison and a few large
    images (2048² and up) that exercise `MAX_PREDICTOR_IMAGE_SIZE`, the 1<<20 window and the partition limits.
- **Coverage:** JaCoCo `check` fails the build below 80% line and 70% branch on `com/soberlemur/webp/internal/**`, which is
  the encoder.

### 8.6 Pass criteria

- **Lossless and container:** byte-identical, no exceptions.
- **Lossy:** byte-identical by default. A mismatch fails unless the case is listed in `known-differences.tsv` with a
  documented floating-point cause. A listed case must still:
  - be a valid file (webpinfo and dwebp in live runs);
  - be within 1% of libwebp's size;
  - have a PSNR within 0.05 dB of libwebp's, computed in double with the same decoder for both files (TwelveMonkeys
    for goldens, dwebp in live runs).

### 8.7 Following libwebp

- **Policy:**
  - master follows libwebp's main branch, synced every week;
  - releases are pinned to a commit, like Chromium's: each time Chrome stable moves to a newer libwebp commit, a
    release is cut at that commit. libwebp's own releases are rare (none between July 2025 and December 2026) and
    Chromium doesn't use them;
  - 1.0.0 is the one exception: it is released from master at its pin, which is ahead of Chrome stable's.
- **Watching:** `tools/reference/upstream-diff.sh [target]` keeps its own clone of libwebp under
  `~/.cache/imageio-webp/upstream` and reports:
  - for master: the commits since the pin that touch a ported file (listed in ENCODER_MAP.md or named by a `@libwebp`
    tag), the functions they change with the Java classes whose tags name them, and changes to `COPYING`, `PATENTS`
    and `AUTHORS`;
  - for releases: the libwebp commit in the current Chrome stable (from chromiumdash and the `DEPS` file at that
    Chrome version's tag) and, when it is newer than the latest release's pin, where to cut the release branch.

  It exits with 3 when either needs work. `.github/workflows/libwebp-upstream.yml` runs it every Monday, writes the
  report to the job summary and fails in that case, so GitHub notifies the maintainer.
- **Syncing master:**
  1. Port each listed upstream commit as its own commit, in upstream order, citing it as `libwebp <8-digit hash>` in
     the message: the release check finds branch points by that citation. Keep the 1:1 mapping (§3). The function
     names in the report come from hunk headers, so read each commit's diff as well. A function the encoder starts to
     need goes into ENCODER_MAP.md with its `@libwebp` tag. An upstream commit that doesn't apply to the port (SIMD,
     threading, checks that can't fail in Java) still gets its own commit, which records why in PROGRESS.md: the
     release check needs every upstream commit cited at its place in master's history.
  2. At the end of the sync, move the pin to the synced commit: `libwebp.commit` in `pom.xml` and `COMMIT` in
     `tools/reference/build.sh` (the script refuses to run when they differ). `git grep <old commit>` finds the other
     places that name it: README, DESIGN §1, ENCODER_MAP.md, PROGRESS.md, LICENSING.md and the licence URL in
     `pom.xml`.
  3. Run `tools/golden/regenerate.sh`. Every golden file that changes must be explained by a ported commit, and
     `known-differences.tsv` is re-checked. The harness patch must still apply.
  4. Run the live suite (`mvn verify -Plibwebp-live`) and the default build.
  5. If libwebp's licence files changed, refresh `licenses/libwebp/`.
  6. Record the ported commits in PROGRESS.md.
- **Releasing:** when the report says a release is due, Chrome's commit X is behind master's pin.
  1. Create a release branch from the commit the report names: the port of the newest upstream commit at or before
     X that touches ported files (or the previous release tag, if there is none).
  2. On that branch, move the pin to X, regenerate the goldens, and run the live suite and the default build.
  3. Release from the branch. The GitHub release notes name the libwebp commit and the Chrome version that ships it,
     and say whether the output changed. Master carries on unchanged.

  The release writes the same bytes as cwebp built from X without SIMD. Chrome builds libwebp with SIMD, and that
  build hasn't been compared, so no release claims to match Chrome's encoder.

## 9. Risks

| # | Risk | De-risking |
|---|---|---|
| 1 | libm `log` in lossless entropy | Exhaustive check in the phase-1 spike, before any lossless porting (M1.3) |
| 2 | Adjacency of allocations and reads past row ends | Never split an allocation; review checklist item |
| 3 | Unsigned semantics | `-Wsign-compare` site list; unsigned palette sort |
| 4 | State carried between crunch configurations | Exact buffer reuse; early per-configuration dumps at `-m 6 -q 100` |
| 5 | Tie-breaking (`<` vs `<=`) in cost and histogram merges | Mechanical transcription; stage tests across the quality grid |
| 6 | Lossy `pow`/`log10` | Dense sampling; the lossy fallback criteria |
| 7 | Reference drift (SIMD left on, FMA contraction, glibc/gcc updates) | Build sanity checks; pinned and recorded tool versions |
| 8 | Paths only reached by large images | Live large-image set |
| 9 | JaCoCo branch gate vs ported `assert`s and defensive C branches | Port only cheap invariant asserts. Unreachable defensive branches are documented, and reported if they block the gate (the gate itself isn't changed) |
| 10 | Size: about 21,000 lines of C to port | Phases with stage-level verification from day one |

## 10. Phases

Every phase ends with all tests green, the coverage gate met, and an entry in `docs/PROGRESS.md` saying what matches
libwebp byte for byte and what doesn't.

**Phase 1: infrastructure and foundations.** Done on 2026-11-25; results in docs/PROGRESS.md. M1.3 found the libm
`log` problem described in §3.6.

- M1.1 Project skeleton:
  - pom modelled on sejda-io (toolchains and release profiles, JaCoCo gate, javadoc `@libwebp` tag);
  - `module-info`, CI (pure Java);
  - licence files in the repository and in the jar's `META-INF/licenses/`.
- M1.2 Reference build script and harness `encode`/`stage`:
  - WDMP in C and Java;
  - golden and live profile wiring;
  - harness output equal to cwebp's.
- M1.3 **Risk spike:**
  - exhaustive `log` check (both glibc variants);
  - gamma and sharpyuv table comparison;
  - the outcome written to DESIGN.md before any lossless code.
- M1.4 `Vp8lBitWriter`, `Vp8BitWriter`, `RiffWriter`, `MemoryWriter`.
- *Exit:*
  - both bit writers byte-identical to C on 10,000 seeded operation scripts;
  - chunk size, padding and VP8X tests pass;
  - the libm decision is recorded.

**Phase 2: lossless (VP8L)**, in this order, each step checked on its own:

1. Primitives: `FastLog`, `PrefixCodes`, the 120-entry distance map, `ColorCache`, `PixOrCopy`/`BackwardRefs`,
   Huffman (15-bit limit, RLE optimisation, canonical codes).
2. `HashChain` over the quality grid and low effort.
3. LZ77 (standard, RLE, box), then `CostModel`/`CostManager`/`TraceBackwards`, then the full
   `VP8LGetBackwardReferences` with cache selection.
4. Histograms and clustering: entropy bins, stochastic (with `MyRand`), greedy, remap.
5. Transforms: subtract green; predictor (exact and `!exact`, with near-lossless in the residuals); cross-colour;
   `VP8ApplyNearLossless`; palette (`GetColorPalette` and every `PaletteSort` method).
6. Assembly:
   - entropy analysis and crunch configurations, `EncodeImageInternal`, storing Huffman codes, palette bundling;
   - the crunch loop with the exact Clone/Swap/Reset semantics, then `VP8LEncodeImage`;
   - verified first per configuration from `--dump` (the direct, no-transform mode first), then whole files at
     method 0, then all methods.
7. Full matrix: method 0–6 × quality {0, 25, 50, 75, 90, 100} × exact × near-lossless {100, 80, 60, 40, 20, 0} ×
   image hint, plus the edge sizes and contents.

*Exit:*

- every lossless golden byte-identical;
- a live corpus of at least 1,000 random images with zero mismatches;
- identical progress sequences.

**Phase 3: ImageIO plugin around the lossless encoder.** Done on 2026-12-07; results in docs/PROGRESS.md.

- SPI, `META-INF/services` and the module `provides`.
- `WebPConfig`/`WebPWriteParam`, the quality mapping, every input type.
- Region, subsampling and bands; writing at a stream position other than 0.
- Progress, abort and error handling.
- *Exit:* for every BufferedImage type, `ImageIO.write` (lossless) is byte-identical to `cwebp -lossless` on the
  equivalent PAM, and the decode-back and parameter tests pass.

**Phase 4: lossy (VP8) and alpha.** Done on 2026-12-07; results in docs/PROGRESS.md.

1. YUV conversion: gamma tables, `ImportYUVAFromRGBA`, dithering, sharp YUV, transparent-area cleanup on YUVA.
2. DSP kernels: seeded tests, exhaustive where the domain is small.
3. Probability tables, level costs, the token buffer, writing partitions and the frame header.
4. Analysis, the iterator and mode decisions:
   - method 0–2 (`VP8EncLoop`);
   - method 3–4 (token loop, basic RD);
   - method 5–6 (trellis);
   - then filter strength, including the SSIM autofilter.
5. `StatLoop` passes, target size and PSNR, qmin/qmax, partitions, partition limit, `emulateJpegSize`,
   preprocessing, `lowMemory`.
6. ALPH (filters none, fast and best; `QuantizeLevels`; lossless alpha through `VP8LEncodeStream`) and VP8X.

*Exit:* every lossy golden byte-identical, or listed with a documented cause and inside the §8.6 limits.

**Phase 5: ICC/EXIF/XMP metadata.** Done on 2026-12-08; results in docs/PROGRESS.md.

1. `WriteWebPWithMetadata` and its helpers from `examples/cwebp.c`: chunk order, VP8X flags, padding, RIFF size.
2. `WebPMetadata`, its native format and the writer's metadata methods (§5.3).
3. The metadata rules of cwebp's JPEG, PNG and TIFF readers, applied to the JDK readers' metadata.

*Exit:* every metadata golden and live case byte-identical to cwebp with `-metadata`.

**Phase 6: close the gaps found in phases 4 and 5.** Done on 2026-12-09; results in docs/PROGRESS.md. The limitations
listed in docs/PROGRESS.md for phases 4 and 5:

1. Partition #0 overflow: find the smallest input whose partition #0 passes the limit of `StatLoop` and
   `VP8EncTokenLoop` (about 510 KB), so that `max_i4_header_bits` is halved and the pass retried, and one where it still
   overflows (`PARTITION0_OVERFLOW`). Check them live against the harness. If the files are too large to commit, add
   golden cases that store only the output's size and CRC32.
2. Out-of-memory paths: give `Vp8BitWriter` and `Vp8lBitWriter` a size limit the tests can set (the package-private
   constructor of `Vp8BitWriter` already takes one), and check that a writer failing in each partition, in partition
   #0 and in the alpha payload ends in `WebPEncodingException(OUT_OF_MEMORY)` with nothing written.
3. Statistics and progress in the default build: store the harness `--stats` and `--progress` output for every lossy
   and lossless golden, and compare every field and the whole sequence, so they no longer depend on the live tests.
4. Fix `Wdmp.putInts`/`putLongs` (the buffer position is left at the end) and remove the round-trip workaround from
   `LossyDspReferenceTest`.
5. Go through every branch of the lossy core that the default build doesn't cover (89.5% after phase 4): add a golden
   case where it can be reached, and document it in the code where it can't (for example `i4x4_lf_delta`, which
   libwebp always leaves at 0).
6. Share the unsigned-to-double helper that `Ssim` and `HistogramClustering` each have.
7. `MetadataWriter`'s `FILE_TOO_BIG` and write-failure paths: reach them through a size limit or a failing writer the
   tests can set, or document why they can't be reached.
8. A committed live test for PNG metadata: add the libpng 1.6.43 build to `tools/reference/build.sh` (a cwebp with
   PNG support next to the harness), and turn the one-off PNG checks of phase 5 (libpng's `iCCP` checks, the zlib
   cases, randomly corrupted profiles, `eXIf`, raw profiles, XMP texts) into a live test against it. The two PNG
   differences documented in phase 5 stay as they are.

*Exit:* each item done or documented as not reachable, both overflow paths verified against libwebp, all tests green.

**Phase 7: speed.** Done on 2026-12-09; results in docs/PROGRESS.md. After phase 4, Java takes about 1.5 times the C
reference's time on large lossy photos, and 1.2 times on lossless ones (docs/PROGRESS.md).

1. A repeatable benchmark: JMH in a `benchmark` profile that isn't part of the default build. It runs the corpus photos
   and options of the PROGRESS speed tables, lossy and lossless, and also measures allocation and peak heap on the
   9600×6000 photos.
2. Profile with JFR and async-profiler, and list the hot spots with their share of the time before changing anything.
   Known candidates:
   - the 16-int scratch arrays allocated on every call of the transforms and `TTransform`;
   - per-macroblock objects (`Vp8Residual`, `Vp8ModeScore`);
   - `& 0xff` conversions and bounds checks in the inner loops.
3. Optimise one hot spot at a time, and measure each change against the benchmark. Keep a change only if it is faster,
   and keep the structure of one Java method per C function, so traceability is unchanged.
4. Threading stays a non-goal (§2, §11). If the gap can't be closed otherwise, measure what libwebp's `thread_level`
   split would gain (the analysis in two jobs, the alpha plane on its own thread, the same output) and report it, so
   the decision can be revisited. It would also need a new `WebPConfig` option.

Constraints: output stays byte-identical, so every golden and live test passes unchanged. No new mutable statics
(`StaticStateTest`). No incubator modules: the Vector API would need `--add-modules` from every user of an ImageIO
plugin.

*Exit:* the PROGRESS speed tables re-measured before and after, every change justified by a measurement, all tests green
and the output unchanged.

**Phase 8: architect review.** Done on 2026-12-09; findings and decisions in docs/PROGRESS.md. A review of the whole library before the first release, by a reviewer who didn't write
the code, as in the design reviews of §11.

1. Public API: what `module-info` exports, the names and Javadoc of `WebPImageWriter`, `WebPWriteParam`,
   `WebPMetadata` and `WebPConfig`, what should be package-private, and what 1.0 promises to keep compatible.
2. Structure: package boundaries, class and method sizes, duplicated or dead code, and whether each coding-rule
   deviation in §3.8 still holds.
3. Errors: the exception types and messages across the plugin (`IIOException`, `IllegalArgumentException`,
   `WebPEncodingException`) and their consistency.
4. Logging and warnings. Today nothing is reported: cwebp's warnings ("Ignoring additional ...", libpng's warnings,
   the metadata report) are dropped. Decide first what is worth reporting and at which level, then how:
   - nothing, as now;
   - ImageIO's own channel, `processWarningOccurred` to the registered `IIOWriteWarningListener`s: no dependency, and
     the standard way an ImageIO plugin reports warnings;
   - `System.Logger` (in `java.base`, no dependency; applications on SLF4J route it there with
     `slf4j-jdk-platform-logging`);
   - SLF4J, the coding rules' default: as a normal dependency it breaks "no runtime dependencies" (README); as an
     optional one (`requires static org.slf4j`) the code must never touch it when it is absent.
   The decision replaces the "Logging" row of §11.
5. Tests and build: test structure and naming, the size of the goldens in the repository, the live and regenerate
   profiles, CI, the release profile, the jar's contents (licences, `module-info`, sources and Javadoc jars), and the
   pom metadata Maven Central needs (`<scm>`, developers).
6. Documentation: README, DESIGN, PROGRESS and LICENSING up to date.
7. Memory: the lossless encoder needs 1.7 times cwebp's memory on a 9600×6000 photo (phase 7). Measure whether the
   doubling `BackwardRefs` arrays are the cause, and decide whether to store them in blocks as libwebp does.

*Exit:* every finding listed with a decision (fixed, deferred, or kept with the reason), the fixes done with all tests
green and the output unchanged, and the logging decision recorded in §11.

## 11. Decisions and rejected alternatives

| Topic | Decision | Rejected alternatives and why |
|---|---|---|
| Stage granularity | Java method = C function (§3.1) | Idiomatic redesign: can't be verified stage by stage against libwebp |
| DSP pointer tables | direct static calls; `switch` for mode tables | arrays of lambdas (megamorphic call sites, no inlining); 14 hand-specialised loops (duplication) |
| Allocation layout | one C allocation = one Java array, pointers become offsets | separate arrays per logical buffer: breaks adjacency-dependent reads (`GetResidual`) |
| Picture type | two classes, `ArgbPicture` and `YuvaPicture` | one class with a `use_argb` flag like C: our input is always ARGB, so the flag only adds states that can't happen |
| `PixOrCopy` | packed `long` in blocks of `long[]`, as libwebp's blocks | one object per reference: millions of objects, against "no objects per pixel" |
| Out-parameters | return values, separate pure functions, records, or fields on the owning object | `int[1]` out-arrays: unclear and allocation-heavy |
| Errors | exceptions; `OutOfMemoryError` is not caught | C-style status codes threaded through every call: noise, and easy to drop |
| libm `log` | `StrictMath` + **exhaustive check over the whole uint32 domain** with block hashes + a generated exception table | `Math.log`: intrinsic, can differ between JVMs. *Architect's version:* stream every double for [2¹⁶, 2²⁸] (2.1 GB). **I changed this:** the predictor cost functions add a tile histogram onto an accumulated one, so sums can go past the pixel count and the 2²⁸ bound isn't guaranteed. Block hashes make the full domain cheaper than the narrower stream. Porting glibc's `log` to Java: large, and would have to track glibc versions |
| Gamma tables | `StrictMath.pow` at class init, checked against a C dump; literal table if any entry differs | always-literal tables: lose traceability to the ported code without a demonstrated need |
| Output | buffer in memory, one write, no seeking | streaming with RIFF size fix-ups: needs a seekable stream, and abort/errors would leave partial files |
| Quality mapping | decimal-text mapping (§5.2) | `cq * 100f`: wrong for 7 integer qualities (checked) |
| `MODE_DISABLED` | accepted by `setCompressionMode`, `IIOException` at write time, as the JDK's JPEG writer does (phase 8) | failing in `setCompressionMode`: `ImageWriteParam` allows `UnsupportedOperationException` there only when `canWriteCompressed()` is false. Silently mapping to lossless: surprising |
| Gray input | raw replication, as every cwebp reader does | `BufferedImage.getRGB`: applies a linear-to-sRGB gamma to CS_GRAY |
| Premultiplied input | cwebp's `tiffdec.c` `MultARGBRow` (libwebp's un-premultiply plus a clamp) | `ColorModel.coerceData`: float rounding, JDK-defined, can't be traced to C. dsp `WebPMultARGBRow_C`: no clamp, so invalid input overflows into the next channel |
| Non-sRGB input | pass samples through for RGB and gray colour spaces; reject the rest | `ColorConvertOp` to sRGB (my first proposal): no C counterpart and results depend on the JDK; overruled in the review by "do what the C side does" |
| Internal state | record-style accessors (review decision) | package-private fields (the architect's proposal and mine): closer to the C text, but against the coding rules |
| Dump hooks | small patch on an exported copy, verified to produce identical output | unity build that `#include`s `.c` files (fragile linking); a maintained fork (drift); public API only (stages can't be isolated) |
| Golden inputs | spec + SplitMix64 + CRC32, committed | committed raw noise images (don't compress, bloat the repository); `SplittableRandom` (not stable across JDKs) |
| Logging | no logger; warnings go to the `IIOWriteWarningListener`s, with cwebp's wording where it has one (phase 8) | SLF4J (the coding rules' default): a runtime dependency, which the project brief forbids, or an optional one the code must never touch when absent, and a library logging per-image warnings unasked. `System.Logger`: no dependency, but prints to stderr by default and loses which file the warning is about |
| Config surface | final class mirroring `WebPConfig` plus a builder; param holds a base config. A record until phase 8: adding a component changes a record's public constructor, and libwebp's `WebPConfig` keeps growing | one setter per knob on `WebPWriteParam`: about 25 duplicate methods and two sources of truth |
| Threading | none | porting libwebp's worker threads: no output difference and much more surface |

## 12. Review answers and the remaining question

Answers from the review on 2026-11-25:

| # | Question | Answer |
|---|---|---|
| 1 | cwebp's `pass = 6` rule | applied in `WebPWriteParam.effectiveConfig()` (§5.2) |
| 2 | 16 bits to 8 bits | truncate (`v >>> 8`), like cwebp's PNG reader; its PNM and TIFF readers round (§6) |
| 3 | Gray | "do what the C side does": raw replication, which every cwebp reader does (§6) |
| 4 | Internal state classes | record-style accessors (§3.3, §3.8) |
| 5 | Dump patch on an exported copy | approved (§8.2) |
| 6 | Coordinates | `com.soberlemur:sober-imageio-webp`, module and package `com.soberlemur.webp` |
| 7 | Non-sRGB input | "do what the C side does": pass samples through for RGB and gray, reject other colour spaces, ICC only as phase-5 metadata (§6) |
| 8 | JUnit | Jupiter 6.1.3 |
| — | Premultiplied input (not asked, same rule) | cwebp's `tiffdec.c` un-premultiply (§6) |

Phase 1 was approved on 2026-11-25 and is done.

After phase 1 (2026-11-25):

- **libm `log` plan (§3.6):** `StrictMath.log` (option 2), with its implications measured against an fdlibm build of
  the reference. An Arm port remains possible later.

Before phase 5 (2026-12-08):

- **Implicit ICC profile:** no. Without metadata the writer adds no chunk, like cwebp's default `-metadata none`, even
  when the image has a non-sRGB colour space; `getDefaultImageMetadata` carries that profile for callers who pass it
  (§5.3).
- **libpng's chunk checks:** adapted from libpng 1.6.43, the version the system cwebp uses, so that a PNG's `iCCP` and
  `eXIf` chunks reach the WebP exactly when cwebp would write them. The libpng code comes with its license notice
  (LICENSING.md §3).
