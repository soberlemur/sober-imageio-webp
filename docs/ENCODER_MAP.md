# libwebp encoder map

Pinned commit: `c046d498aa287ee34477c3003099acd7b93bf508` (libwebp encoder 1.6.0 + master as of 2026-12-15).

This lists the libwebp files and functions each encoder path needs. Only the plain-C code is ported. Every
`*_sse2.c`, `*_sse41.c`, `*_avx2.c`, `*_neon.c`, `*_msa.c` and `*_mips*.c` file is skipped, along with `dsp/cpu.c`
and the CPU dispatch inside the `*DspInit` functions. Each DSP function pointer becomes a direct call to the `_C`
function it points to (see DESIGN.md §3.4). Line counts are for the `.c` file in the pinned commit.

How to read the lists:

- **all** means every function in the file is needed, except the ones listed after "except".
- `Foo_C` names are the functions a DSP pointer points to.
- `(h)` marks a `static inline` function in a header.
- Functions inside `#if` branches that aren't compiled on a default x86-64 CMake build with
  `-DWEBP_ENABLE_SIMD=OFF` are left out. Examples: the `WEBP_HAVE_SLOW_CLZ_CTZ` loop in `FastSLog2Slow_C`, which
  computes the same value as the `BitsLog2Floor` branch, and the `DISABLE_TOKEN_BUFFER` alternatives in
  `frame_enc.c`.

## 0. Shared: entry point, configuration, picture, progress

| File | Lines | Needed | Notes |
|---|---|---|---|
| `src/webp/encode.h` | — | `WebPConfig`, `WebPPreset`, `WebPImageHint`, `WebPEncodingError`, the parts of `WebPPicture` the encoder reads (`use_argb`, `width`, `height`, `argb`/`argb_stride`, `y`,`u`,`v`,`a` + strides, `colorspace`, `progress_hook`), `WebPAuxStats` (optional) | data definitions only |
| `src/webp/format_constants.h` | — | all constants (chunk sizes, `VP8L_*` bit widths, `NUM_*_CODES`, `MAX_PALETTE_SIZE`, `WEBP_MAX_DIMENSION`, `MAX_CHUNK_PAYLOAD`, flags) | |
| `src/enc/config_enc.c` | 158 | **all**: `WebPConfigInitInternal` (defaults and presets), `WebPValidateConfig`, `WebPConfigLosslessPreset` (+ `kLosslessPresets`) | |
| `src/enc/webp_enc.c` | 414 | `WebPEncode`, `WebPEncodingSetError`, `WebPReportProgress`, `MapConfigToTools`, `InitVP8Encoder`, `DeleteVP8Encoder`, `ResetSegmentHeader`, `ResetFilterHeader`, `ResetBoundaryPredictions`; optional: `GetPSNR`, `FinalizePSNR`, `StoreStats` (`WebPAuxStats`) | `WebPGetEncoderVersion` becomes a constant |
| `src/enc/picture_enc.c` | 347 | the logic of `WebPPictureInitInternal`, `WebPValidatePicture`, `WebPPictureAlloc*`, `WebPPictureResetBuffers`, `WebPMemoryWriter*` | becomes the Java picture type and an in-memory output buffer; `DummyWriter` and `Encode` (the `WebPEncodeRGB*` wrappers) aren't needed |
| `src/enc/picture_tools_enc.c` | 277 | `WebPReplaceTransparentPixels` (lossless, `!exact`), `WebPCleanupTransparentArea` + `IsTransparentARGBArea`, `Flatten`, `FlattenARGB`, `SmoothenBlock` (lossy, `!exact`) | `WebPBlendAlpha`/`MakeARGB32` are cwebp `-blend_alpha` only, so not ported |
| `src/enc/picture_csp_enc.c` | 520 | `WebPPictureHasTransparency`, `CheckNonOpaque` (both paths) | the lossy part is in §2.1 |
| `src/dsp/alpha_processing.c` | 506 | `HasAlpha8b_C`, `HasAlpha32b_C`, `AlphaReplace_C`, `DispatchAlphaToGreen_C` (alpha), `ExtractAlpha_C` (lossy import) | |
| `imageio/tiffdec.c` | — | `MultARGBRow`, `Unmult`, `GetScale` | un-premultiplying `*_PRE` inputs, as cwebp does for TIFF associated alpha (DESIGN.md §6) |
| `src/utils/utils.c` | — | `WebPCopyPlane` (alpha). `WebPGetColorPalette` moves to `palette.c`. Memory helpers become Java allocation | |
| `src/utils/utils.h` | — | `BitsLog2Floor` (h), `BitsCtz` (h), `WebPMemToUint32` / `WebPUint32ToMem` (h; little-endian semantics) | `CheckStride`, `CheckPlaneBounds` and `CheckMemoryBounds` aren't needed: Java arrays are bounds-checked |

## 1. Container: RIFF, VP8X and chunk writing

| File | Needed |
|---|---|
| `src/enc/syntax_enc.c` (390) | `IsVP8XNeeded`, `PutPaddingByte`, `PutRIFFHeader`, `PutVP8XHeader`, `PutAlphaChunk`, `PutVP8Header`, `PutVP8FrameHeader`, `PutWebPHeaders` (lossy container); `PutSegmentHeader`, `PutFilterHeader`, `PutQuant`, `EmitPartitionsSize`, `GeneratePartition0`, `VP8EncWrite`, `VP8EncFreeBitWriters` (VP8 frame, see §2.6) |
| `src/enc/vp8l_enc.c` | `WriteRiffHeader`, `WriteImageSize`, `WriteRealAlphaAndVersion`, `WriteImage` (lossless container and VP8L header) |
| `examples/cwebp.c` | phase 5: `WriteWebPWithMetadata`, `UpdateFlagsAndSize`, `WriteMetadataChunk`, `WriteLE`, `WriteLE24`, `WriteLE32` (ICC/EXIF/XMP chunks, VP8X flags). Metadata is added by cwebp, not by the library |
| `imageio/metadata.h`, `metadata.c` | phase 5: `Metadata` (the three payloads), `MetadataCopy` (fails on an empty payload) |
| `imageio/jpegdec.c`, `pngdec.c`, `tiffdec.c` | phase 5: `ExtractMetadataFromJPEG`, `StoreICCP`; `ExtractMetadataFromPNG`, `ProcessRawProfile`, `HexStringToBytes`; `ExtractMetadataFromTIFF`. Applied to the metadata trees of the JDK's readers, which replace libjpeg, libpng and libtiff. libpng 1.6.43's checks of `iCCP` and `eXIf` (png.c `png_icc_check_length`, `png_icc_check_header`, `png_icc_check_tag_table`; pngrutil.c `png_handle_iCCP`, `png_inflate_read`, `png_handle_eXIf`, in part) are adapted in `LibpngChunks` |

Notes:

- The lossless library output is always `RIFF + VP8L`. libwebp never writes VP8X for lossless. A VP8X header there
  appears only through cwebp's metadata path (phase 5).
- The lossy output is `RIFF + [VP8X + ALPH] + VP8`. VP8X is written only when the picture has alpha
  (`IsVP8XNeeded`).
- Odd-sized chunks get one padding byte. RIFF and chunk sizes are little-endian 32-bit.

## 2. Lossy (VP8)

### 2.1 Colour conversion: ARGB to YUV 4:2:0 (+ A)

| File | Needed |
|---|---|
| `src/enc/picture_csp_enc.c` | `PictureARGBToYUVA`, `WebPPictureARGBToYUVADithered`, `WebPPictureSharpARGBToYUVA` (`WebPPictureSmartARGBToYUVA` is an alias), `ImportYUVAFromRGBA`, `ConvertRowToY`, `ConvertRowsToUV`, `PreprocessARGB` (sharp YUV), `ValidateAllocatedPicture` |
| `src/dsp/yuv.c` (682) | `ConvertRGBToY_C`, `ConvertBGRToY_C`, `WebPConvertRGBA32ToUV_C`, `WebPAccumulateRGBA`, `WebPAccumulateRGB`, `ImportYUVAFromRGBA_C`, `ImportYUVAFromRGBALastLine_C`, `WebPInitGammaTables` + the `USE_GAMMA_COMPRESSION` versions of `GammaToLinear`, `LinearToGamma`, `Interpolate`, `LinearToGammaWeighted` (all YUV→RGB samplers are decoder-only and skipped; `ConvertARGBToY_C` and `WebPConvertARGBToUV_C` are only called by the lossless decoder, so they are not ported either) |
| `src/dsp/yuv.h` | `VP8RGBToY`, `VP8RGBToU`, `VP8RGBToV`, `VP8ClipUV` (h) |
| `src/utils/random_utils.c/.h` | `VP8InitRandom`, `VP8RandomBits`, `VP8RandomBits2` (h), `kRandomTable` (dithering, `preprocessing & 2`) |
| `sharpyuv/sharpyuv.c` (663) | `SharpYuvConvert`, `SharpYuvConvertWithOptions`, `SharpYuvOptionsInitInternal`, `DoSharpArgbToYuv`, `ImportOneRow`, `InterpolateTwoRows`, `UpdateW`, `UpdateChroma` (BT.709 branch), `StoreGray`, `Filter2`, `Shift`, `ConvertWRGBToYUV`, `GetPrecisionShift`, `clip_bit_depth` (the overflow-checked `Safe*` helpers become Java allocation with explicit checks; `SharpYuvInit`/`SharpYuvGetVersion` are CPU/version plumbing; `ScaleDown` can't be reached) |
| `sharpyuv/sharpyuv_dsp.c` (264) | `SharpYuvUpdateY_C`, `SharpYuvUpdateRGB_C`, `SharpYuvFilterRow_C`, `SharpYuvUpdateW709_C`, `SharpYuvUpdateChroma709_C`, `UpdateW_C`, `UpdateChroma_C`, `ScaleDown_C`, `SharpYuvConvertRowY_C`, `SharpYuvConvertRowUV_C` (8-bit output only). The sRGB variants can't be reached from WebP |
| `sharpyuv/sharpyuv_csp.c` (116) | `SharpYuvGetConversionMatrix` (`kSharpYuvMatrixWebp` only; `SharpYuvComputeConversionMatrix`/`ToFixed16` can't be reached) |
| `sharpyuv/sharpyuv_gamma.c` (442) | `SharpYuvInitGammaTables`, `Shift`, `FixedPointInterpolation`, `ToLinear`/`FromLinear`, `SharpYuvGammaToLinear`, `SharpYuvLinearToGamma`, BT.709 path only: `SharpYuvConvert` takes the default options, and `SharpYuvOptionsInitInternal` sets `transfer_type = kSharpYuvTransferFunctionBt709` (checked in phase 4; an earlier version of this map said sRGB). The other transfer functions (`*470M`, `*Pq`, `*Hlg`, …) can't be reached from `WebPPictureSharpARGBToYUVA` |

### 2.2 Encoder set-up, analysis and segmentation

| File | Needed |
|---|---|
| `src/enc/analysis_enc.c` (493) | **all** (single-threaded: `DoSegmentsJob` runs inline, `MergeJobs`/`InitSegmentJob` stay because the single-job path uses them). Includes `SmoothSegmentMap` (`preprocessing & 1`), `SetSegmentAlphas`, `AssignSegments` (k-means), `MBAnalyze*`, `FastMBAnalyze` |
| `src/enc/iterator_enc.c` (468) | **all** (macroblock iterator: import/export of 16×16 / 8×8 blocks, boundary samples, non-zero bitmaps, I4 iteration) |
| `src/dsp/enc.c` (866) | `CollectHistogram_C`, `VP8SetHistogramData`, `InitTables` + `clip_8b`/`clip_max` |

### 2.3 Prediction, transforms, quantisation and RD decisions

| File | Needed |
|---|---|
| `src/enc/quant_enc.c` (1388) | **all** except `PrintBlockInfo` (debug). `VP8SetSegmentParams`, `SetupMatrices`, `SetupFilterStrength`, `QualityToCompression`, `QualityToJPEGCompression`, `SimplifySegments`, `VP8MakeLuma16Preds`/`VP8MakeChroma8Preds`/`MakeIntra4Preds`, `TrellisQuantizeBlock`, `Reconstruct*`, `QuantizeSingle`, `CorrectDCValues`, `StoreDiffusionErrors`, `PickBestIntra16/Intra4/UV`, `SimpleQuantize`, `RefineUsingDistortion`, `VP8Decimate`, plus `kZigzag`, `VP8Scan`, `kWeightY`/`kWeightTrellis`, the `kDcTable`/`kAcTable`/`kAcTable2` quantiser tables and the bias tables |
| `src/dsp/enc.c` | `ITransformOne`, `ITransform_C`, `FTransform_C`, `FTransform2_C`, `FTransformWHT_C`, `Intra16Preds_C`, `IntraChromaPreds_C`, `Intra4Preds_C` with `Fill`, `VerticalPred`, `HorizontalPred`, `TrueMotion`, `DCMode`, `VE4`, `HE4`, `DC4`, `RD4`, `LD4`, `VR4`, `VL4`, `HU4`, `HD4`, `TM4`; `SSE16x16_C`, `SSE16x8_C`, `SSE8x8_C`, `SSE4x4_C`, `GetSSE`, `Mean16x4_C`, `TTransform`, `Disto4x4_C`, `Disto16x16_C`, `QuantizeBlock_C`, `Quantize2Blocks_C`, `Copy4x4_C`, `Copy16x8_C`, `Copy`; `VP8DspScan`, `kZigzag`. From `src/dsp/dec.c`: `TransformWHT_C` (the inverse WHT of `ReconstructIntra16`). From `src/dsp/dsp.h`: `WEBP_TRANSFORM_AC3_MUL1`/`MUL2`, `VP8DistoStats`, `VP8Histogram` |
| `src/dsp/quant.h` | `IsFlat`, `IsFlatSource16` (h), plain-C versions |
| `src/enc/vp8i_enc.h` | `QUANTDIV`, `BIAS` and the encoder structs |

### 2.4 Coefficient costs, tokens and probabilities

| File | Needed |
|---|---|
| `src/enc/cost_enc.c` (345) + `cost_enc.h` | **all**: `VP8CalculateLevelCosts`, `VariableLevelCost`, `VP8InitResidual`, `VP8GetCostLuma4`, `VP8GetCostLuma16`, `VP8GetCostUV`, `VP8RecordCoeffs`, `VP8LevelCodes`; `VP8RecordStats`, `VP8BitCost`, `VP8LevelCost` (h) |
| `src/dsp/cost.c` (328) | `GetResidualCost_C`, `SetResidualCoeffs_C`, `VP8EntropyCost[256]`, `VP8LevelFixedCosts[2048]`, `VP8EncBands[17]` |
| `src/enc/token_enc.c` (262) | **all** (token pages: `VP8TBufferInit/Clear`, `TBufferNewPage`, `AddToken`, `AddConstantToken`, `VP8RecordCoeffTokens`, `VP8EmitTokens`, `VP8EstimateTokenSize`) |
| `src/enc/tree_enc.c` (435) | **all**: `VP8DefaultProbas`, `VP8CodeIntraModes`, `PutI4Mode`, `PutI16Mode`, `PutUVMode`, `PutSegment`, `VP8WriteProbas`, `VP8CoeffsProba0`, `VP8CoeffsUpdateProba`, `kBModesProba` |

### 2.5 Loop-filter strength

| File | Needed |
|---|---|
| `src/enc/filter_enc.c` (239) | **all**: `VP8FilterStrengthFromDelta`, `GetILevel`, `VP8InitFilter`, `VP8StoreFilterStats`, `VP8AdjustFilterStrength`, `DoFilter`, `GetMBSSIM`, `kLevelsFromDelta`. Everything except `VP8FilterStrengthFromDelta`/`GetILevel` is used only with `autofilter` |
| `src/dsp/dec.c` (decoder dsp) | the in-loop filters, autofilter only: `SimpleVFilter16i_C`, `SimpleHFilter16i_C`, `VFilter16i_C`, `HFilter16i_C`, `VFilter8i_C`, `HFilter8i_C` and their helpers `DoFilter2_C`, `DoFilter4_C`, `NeedsFilter_C`, `NeedsFilter2_C`, `Hev`, `FilterLoop24_C`, `SimpleVFilter16_C`/`SimpleHFilter16_C` (called by the `*i` variants). The macroblock-edge filters (`FilterLoop26_C`, `DoFilter6_C`) aren't used by the encoder |
| `src/dsp/dec_clip_tables.c` | `VP8ksclip1`, `VP8ksclip2`, `VP8kclip1`, `VP8kabs0` |
| `src/dsp/ssim.c` (160) | `VP8SSIMFromStats`, `VP8SSIMFromStatsClipped`, `SSIMCalculation`, `SSIMGet_C`, `SSIMGetClipped_C`, `kWeight` (autofilter only) |

### 2.6 Frame loop, rate control and bitstream

| File | Needed |
|---|---|
| `src/enc/frame_enc.c` (924) | **all** (token-buffer build): `VP8EncLoop`, `VP8EncTokenLoop`, `StatLoop`, `OneStatPass`, `SetLoopParams`, `ComputeNextQ`, `InitPassStats`, `CalcSkipProba`, `FinalizeSkipProba`, `CalcTokenProba`, `BranchCost`, `FinalizeTokenProbas`, `ResetTokenStats`, `GetProba`, `ResetSegments`, `SetSegmentProbas`, `PutCoeffs`, `CodeResiduals`, `RecordResiduals`, `RecordTokens`, `SetBlock`, `ResetSSE`, `StoreSSE`, `StoreSideInfo`, `ResetSideInfo`, `GetPSNR`, `InitBitWriters`, `PostLoopFinalize`, `ResetAfterSkip` |
| `src/enc/syntax_enc.c` | see §1 (`VP8EncWrite` and partition-0 generation) |
| `src/utils/bit_writer_utils.c/.h` (344) | VP8 boolean coder: `BitWriterResize`, `Flush`, `VP8PutBit`, `VP8PutBitUniform`, `VP8PutBits`, `VP8PutSignedBits`, `VP8BitWriterInit`, `VP8BitWriterFinish`, `VP8BitWriterAppend`, `VP8BitWriterWipeOut`, `kNorm`, `kNewRange`, `VP8BitWriterPos`/`Buf`/`Size` (h) |
| `src/enc/vp8i_enc.h` | encoder structs (`VP8Encoder`, `VP8SegmentInfo`, `VP8Matrix`, `VP8EncProba`, `VP8EncIterator`, `VP8ModeScore`, `VP8Residual`, `VP8TBuffer`), constants (`BPS`, `Y_OFF_ENC`, `MAX_LF_LEVELS`, `MAX_COST`, `RD_OPT_*`, `NUM_*`) |

## 3. Alpha: the ALPH chunk, lossy pictures with transparency

| File | Needed |
|---|---|
| `src/enc/alpha_enc.c` (456) | **all**, run synchronously: `VP8EncInitAlpha`, `VP8EncStartAlpha`, `VP8EncFinishAlpha`, `VP8EncDeleteAlpha`, `EncodeAlpha`, `CompressAlphaJob`, `EncodeAlphaInternal`, `EncodeLossless`, `GetNumColors`, `GetFilterMap`, `InitFilterTrial`, `ApplyFiltersAndEncode`. The worker becomes a plain call |
| `src/utils/filters_utils.c` (84) | `WebPEstimateBestFilter`, `GradientPredictor` |
| `src/dsp/filters.c` (267) | `HorizontalFilter_C`, `VerticalFilter_C`, `GradientFilter_C` with `PredictLine_C`, `DoHorizontalFilter_C`, `DoVerticalFilter_C`, `DoGradientFilter_C`, `GradientPredictor_C` (the `*Unfilter_C` functions are decoder-only) |
| `src/utils/quant_levels_utils.c` (148) | `QuantizeLevels` (`alpha_quality < 100`) |
| VP8L encoder | `VP8LEncodeStream` and everything below it (§4), with the alpha-specific `WebPConfig` built in `EncodeLossless` |

## 4. Lossless (VP8L)

### 4.1 Top level and crunch configurations

| File | Needed |
|---|---|
| `src/enc/vp8l_enc.c` (1979) | **all**, single-threaded: `VP8LEncodeImage`, `VP8LEncodeStream`, `EncodeStreamHook` (all crunch configs in order, in one thread), `EncoderAnalyze`, `AnalyzeEntropy`, `AddSingleSubGreen`, `AddSingle`, `HashPix`, `AddPaletteSortingConfigs`, `ClampBits`, `GetHistoBits`, `GetTransformBits`, `EncoderInit`, `VP8LEncoderNew`/`Delete`, `GetHuffBitLengthsAndCodes`, `StoreHuffmanTreeOfHuffmanTreeToBitMask`, `ClearHuffmanTreeIfOnlyOneSymbol`, `StoreHuffmanTreeToBitMask`, `StoreFullHuffmanCode`, `StoreHuffmanCode`, `WriteHuffmanCode`, `WriteHuffmanCodeWithExtraBits`, `StoreImageToBitMask`, `EncodeImageNoHuffman`, `EncodeImageInternal`, `ApplySubtractGreen`, `ApplyPredictFilter`, `ApplyCrossColorFilter`, `ClearTransformBuffer`, `AllocateTransformBuffer`, `MakeInputImageCopy`, `SearchColorGreedy`, `ApplyPaletteHash0/1/2`, `ApplyPalette`, `MapImageFromPalette`, `EncodePalette`, plus the container writers in §1 |
| `src/enc/vp8li_enc.h` | `VP8LEncoder`, `VP8LEncoderARGBContent`, constants (`MAX_HUFF_IMAGE_SIZE`, `MIN/MAX_TRANSFORM_BITS`, `MAX_PREDICTOR_IMAGE_SIZE`, …) |

### 4.2 Transforms, palette and near-lossless

| File | Needed |
|---|---|
| `src/enc/predictor_enc.c` (1206) | **all**: predictor transform (`VP8LResidualImage`, `GetBestPredictorForTile`, `ComputeResidualsForTile`, `CopyImageWithPrediction`, `PredictBatch`, `GetResidual`, `PredictionCostBias`, `PredictionCostSpatialHistogram`, `UpdateHisto`, `GetHistoArgb*`, `GetAccumulatedHisto`, `VP8LOptimizeSampling`, `GetBestPredictorsAndSubSampling`), near-lossless inside the predictor (`MaxDiffBetweenPixels`, `MaxDiffAroundPixel`, `AddGreenToBlueAndRed`, `MaxDiffsForRow`, `NearLosslessComponent`, `NearLosslessDiff`, `NearLossless`, `GetPlaneDiffMask`), cross-colour transform (`VP8LColorSpaceTransform`, `MultipliersClear`, `ColorCodeToMultipliers`, `PredictionCostCrossColor`, `GetPredictionCostCrossColorRed/Blue`, `GetBestGreenToRed`, `GetBestGreenRedToBlue`, `GetBestColorTransformForTile`, `CopyTileWithColorTransform`), `GetMin`, `GetMax` |
| `src/enc/near_lossless_enc.c` (154) | **all**: `VP8ApplyNearLossless`, `NearLossless`, `IsSmooth`, `IsNear`, `ClosestDiscretizedArgb`, `FindClosestDiscretized` (`VP8LNearLosslessStub` is a build stub) |
| `src/utils/palette.c` (614) | **all**: `GetColorPalette`, `PaletteSort`, `PrepareMapToPalette`, `SearchColorNoIdx`, `PaletteCompareColorsForQsort`, `PaletteComponentDistance`, `PaletteColorDistance`, `SwapColor`, `PaletteHasNonMonotonousDeltas`, `PaletteSortMinimizeDeltas`, `PaletteSortModifiedZeng`, `CoOccurrenceFindMax`, `CoOccurrenceBuild`, `MinLACutProfile`, `MinLABestSlot`, `PaletteMinLARefine`, `PaletteMinLARefineColors` |
| `src/dsp/lossless_enc.c` (838) | **all `_C`**: `VP8LSubtractGreenFromBlueAndRed_C`, `VP8LTransformColor_C`, `ColorTransformDelta`, `U32ToS8`, `TransformColorRed`, `TransformColorBlue`, `VP8LCollectColorRedTransforms_C`, `VP8LCollectColorBlueTransforms_C`, `VP8LBundleColorMap_C`, `PredictorSub0_C` … `PredictorSub13_C` (14 and 15 map to 0), `VectorMismatch_C` |
| `src/dsp/lossless.c` (728) | `VP8LPredictor0_C` … `VP8LPredictor13_C` with `Average2`, `Average3`, `Average4`, `Clip255`, `AddSubtractComponentFull`, `ClampedAddSubtractFull`, `AddSubtractComponentHalf`, `ClampedAddSubtractHalf`, `Sub3`, `Select`; the `VP8LPredictors[16]` table (near-lossless reconstruction in `predictor_enc.c`). Inverse transforms and colour converters are decoder-only |
| `src/dsp/lossless_common.h` | `VP8LSubSampleSize`, `VP8LNearLosslessBits`, `VP8LFastLog2`, `VP8LFastSLog2`, `DivRound`, `VP8LPrefixEncode`, `VP8LPrefixEncodeBits`, `VP8LPrefixEncodeNoLUT`, `VP8LPrefixEncodeBitsNoLUT`, `VP8LAddPixels`, `VP8LSubPixels`, `VP8GetARGBIndex`, `VP8GetARGBValue` (h) |

### 4.3 Colour cache, backward references and costs

| File | Needed |
|---|---|
| `src/utils/color_cache_utils.c/.h` (62) | `VP8LColorCacheInit`, `VP8LColorCacheClear`, `VP8LColorCacheCopy`; `kHashMul`, `VP8LHashPix`, `VP8LColorCacheLookup`, `VP8LColorCacheSet`, `VP8LColorCacheInsert`, `VP8LColorCacheGetIndex`, `VP8LColorCacheContains` (h) |
| `src/enc/backward_references_enc.c` (1047) | **all**: `VP8LDistanceToPlaneCode` + `plane_to_code_lut` (the 120-entry distance map), `FindMatchLength`, `VP8LBackwardRefs*`, `VP8LRefsCursor*`, `BackwardRefsNewBlock`, `BackwardRefsClone`, `BackwardRefsSwap`, `VP8LHashChainInit`/`Clear`/`Fill`, `GetMaxItersForQuality`, `GetWindowSizeForHashChain`, `MaxFindCopyLength`, `AddSingleLiteral`, `BackwardReferencesRle`, `BackwardReferencesLz77`, `BackwardReferencesLz77Box`, `BackwardReferences2DLocality`, `CalculateBestCacheSize`, `BackwardRefsWithLocalCache`, `GetBackwardReferencesLowEffort`, `GetBackwardReferences`, `VP8LGetBackwardReferences` |
| `src/enc/backward_references_enc.h` | `PixOrCopy` encoding and accessors, `VP8LHashChainFindOffset/Length/Copy`, `VP8LRefsCursorOk/Next` (h), `VP8LHashChain`, `VP8LBackwardRefs`, `VP8LRefsCursor`, `PixOrCopyBlock` structs |
| `src/enc/backward_references_cost_enc.c` (794) | **all**: `VP8LBackwardReferencesTraceBackwards`, `BackwardReferencesHashChainDistanceOnly`, `TraceBackwards`, `BackwardReferencesHashChainFollowChosenPath`, `CostModelBuild`, `ConvertPopulationCountTableToBitEstimates`, `GetLiteral/Cache/Length/DistanceCost`, `AddSingleLiteralWithCostModel`, and the cost manager and interval list (`CostManager*`, `CostInterval*`, `UpdateCost*`, `ConnectIntervals`, `PopInterval`, `PositionOrphanInterval`, `InsertInterval`, `PushInterval`, `DeleteIntervalList`) |

### 4.4 Histograms, entropy and clustering

| File | Needed |
|---|---|
| `src/enc/histogram_enc.c` (1315) + `histogram_enc.h` | **all**: histogram and set allocation (`VP8LAllocateHistogram(Set)`, `VP8LHistogramCreate/Init/SetClear`, `HistogramSet*`), `VP8LHistogramStoreRefs`, `HistogramAddSinglePixOrCopy`, entropy (`VP8LBitsEntropy`, `BitsEntropyRefine`, `InitialHuffmanCost`, `FinalHuffmanCost`, `PopulationCost`, `GetPopulationInfo`, `GetCombinedEntropy`, `VP8LHistogramEstimateBits`, `GetCombinedHistogramEntropy`), combining (`SaturateAdd`, `HistogramAdd`, `HistogramAddEval`, `HistogramAddThresh`, `UpdateHistogramCost`), entropy bins (`DominantCostRangeInit`, `UpdateDominantCostRange`, `ComputeHistogramCost`, `GetBinIdForEntropy`, `GetHistoBinIndex`, `HistogramBuild`, `HistogramAnalyzeInPlace`, `HistogramAnalyzeEntropyBin`, `HistogramCombineEntropyBin`), greedy/stochastic clustering (`MyRand`, `HistoQueue*`, `HistogramCombineGreedy`, `HistogramCombineStochastic`), `HistogramSwap`, `HistogramRemapStreaming`, `GetCombineCostFactor`, `VP8LGetHistoImageSymbols`, `VP8LHistogramNumCodes` (h) |
| `src/dsp/lossless_enc.c` | `FastSLog2Slow_C`, `FastLog2Slow_C` (libm `log` for v ≥ 65536, DESIGN.md §3.6), `kLog2Table`, `kSLog2Table`, `kPrefixEncodeCode`, `kPrefixEncodeExtraBitsValue`, `CombinedShannonEntropy_C`, `ShannonEntropy_C`, `VP8LBitEntropyInit`, `VP8LBitsEntropyUnrefined`, `GetEntropyUnrefinedHelper`, `GetEntropyUnrefined_C`, `GetCombinedEntropyUnrefined_C`, `ExtraCost_C`, `AddVector_C`, `AddVectorEq_C` |

### 4.5 Huffman coding and bit writer

| File | Needed |
|---|---|
| `src/utils/huffman_encode_utils.c/.h` (438) | **all**: `VP8LCreateHuffmanTree`, `VP8LCreateCompressedHuffmanTree`, `OptimizeHuffmanForRle`, `ValuesShouldBeCollapsedToStrideAverage`, `CompareHuffmanTrees` (total order), `SetBitDepths`, `GenerateOptimalTree` (15-bit limit by count flattening), `ConvertBitDepthsToSymbols`, `ReverseBits` + `kReversedBits`, `HuffmanTreeCode`, `HuffmanTreeToken`, `HuffmanTree` structs |
| `src/utils/bit_writer_utils.c/.h` | VP8L writer: `VP8LBitWriterResize`, `VP8LBitWriterInit`, `VP8LBitWriterClone`, `VP8LBitWriterWipeOut`, `VP8LBitWriterReset`, `VP8LBitWriterSwap`, `VP8LPutBitsFlushBits`, `VP8LPutBitsInternal`, `VP8LBitWriterFinish`, `VP8LPutBits`, `VP8LBitWriterNumBytes` (h) |

## 5. Not ported

| Area | Files | Why |
|---|---|---|
| Decoder | `src/dec/*`, most of `src/dsp/dec.c` (all but the loop filters above), `upsampling*.c`, `rescaler*.c`, `utils/bit_reader*`, `utils/huffman_utils.c`, `utils/quant_levels_dec_utils.c`, `utils/rescaler_utils.c` | reading is TwelveMonkeys (test scope) |
| Mux, demux, animation | `src/mux/*`, `src/demux/*`, `anim_encode`, `gif2webp`, `img2webp` | out of scope |
| Threading | `utils/thread_utils.c`, the worker set-up in `vp8l_enc.c`, `alpha_enc.c`, `analysis_enc.c` | single-threaded output is identical (libwebp NEWS 1.6.0: "`-mt` returns same results as single-threaded lossless") |
| SIMD and CPU dispatch | `*_sse2`, `*_sse41`, `*_avx2`, `*_neon`, `*_msa`, `*_mips*`, `dsp/cpu.c`, `sharpyuv_cpu.c` | plain C only |
| Picture utilities | `picture_rescale_enc.c` (crop and resize), `picture_psnr_enc.c` (`WebPPictureDistortion`), `WebPBlendAlpha`, `WebPPictureImport*`, `WebPPictureYUVAToARGB` | cwebp-only features. Java input conversion replaces the importers (our input is always ARGB). PSNR is computed by test code |
| Unused colour-space code | sharpyuv transfer functions other than BT.709, `SharpYuvComputeConversionMatrix`, 10/12-bit sharpyuv input | can't be reached from `WebPEncode` |
| Command-line tools | `examples/*`, `imageio/*` | reference for behaviour only: cwebp defaults and the `-size`/`-psnr` pass rule, how the readers turn gray, 16-bit and colour-managed input into 8-bit RGB(A). The exceptions are the un-premultiply in `imageio/tiffdec.c` (§0) and the metadata functions of §1 |

## 6. Size estimate

About 15,300 lines of C in `src/enc`, plus roughly 6,000 lines of needed `dsp`, `utils` and `sharpyuv` code, so
about 21,000 lines in scope. By path: VP8L ≈ 9,000 (vp8l, predictor, histogram, backward references and costs,
huffman, palette, lossless dsp), VP8 ≈ 8,500 (quant, frame, analysis, iterator, syntax, token, tree, cost, filter,
csp, dsp/enc, sharpyuv), alpha ≈ 1,000, shared and container ≈ 1,500.
