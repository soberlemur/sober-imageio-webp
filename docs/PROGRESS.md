# Progress

Reference: libwebp `940c869211dd8d93ab593df546db75f47dfb86b3`, built by `tools/reference/build.sh` with
`-DWEBP_ENABLE_SIMD=OFF -O2 -ffp-contract=off` (gcc 13.3, glibc 2.39, cmake 3.31.6), run with glibc's portable libm
variant (`GLIBC_TUNABLES=glibc.cpu.hwcaps=-AVX2,-FMA`).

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
| `pow()`-built tables (`WebPInitGammaTables`, `SharpYuvInitGammaTables` sRGB) computed with `StrictMath.pow` | every entry (`LibmTablesSpikeTest`) |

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
