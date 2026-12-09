/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 * Copyright 2011 Google Inc. All Rights Reserved.
 *
 * Use of this source code is governed by a BSD-style license
 * that can be found in the COPYING file in the root of the source
 * tree. An additional intellectual property rights grant can be found
 * in the file PATENTS. All contributing project authors may
 * be found in the AUTHORS file in the root of the source tree.
 *
 * Contains code adapted from libwebp examples/cwebp.c. In this repository libwebp's COPYING, PATENTS and AUTHORS
 * files are in licenses/libwebp/; Sober Lemur's contributions are licensed under the BSD-3-Clause license in
 * LICENSE.
 */
// 'encode': the same encode path as cwebp on a PAM input, for the subset of cwebp options that map onto WebPConfig.
// Options are applied in command-line order with cwebp's semantics (examples/cwebp.c at the pinned commit),
// including -preset resetting the config, -z being disabled by -q/-m, and the -size/-psnr pass rule.
// One option is not cwebp's: -partitions <0..3> sets config.partitions, which cwebp cannot set.

#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "harness.h"
#include "src/webp/encode.h"

typedef struct {
  int width;
  int height;
  int depth;  // 3 (RGB) or 4 (RGB_ALPHA)
  unsigned char* pixels;
} Pam;

static int ReadToken(FILE* file, char* token, size_t size) {
  int c;
  size_t n = 0;
  do {
    c = fgetc(file);
  } while (c == ' ' || c == '\n' || c == '\r' || c == '\t');
  while (c != EOF && c != ' ' && c != '\n' && c != '\r' && c != '\t' && n + 1 < size) {
    token[n++] = (char)c;
    c = fgetc(file);
  }
  token[n] = '\0';
  return n > 0;
}

// Reads 8-bit P7 files with DEPTH 3 or 4 (MAXVAL 255): the only inputs the tests generate.
static int ReadPam(const char* path, Pam* pam) {
  FILE* const file = fopen(path, "rb");
  char token[64];
  int maxval = 0;
  int ok = 0;
  size_t size;
  memset(pam, 0, sizeof(*pam));
  if (file == NULL) return 0;
  if (!ReadToken(file, token, sizeof(token)) || strcmp(token, "P7")) goto End;
  while (ReadToken(file, token, sizeof(token)) && strcmp(token, "ENDHDR")) {
    char value[64];
    if (!ReadToken(file, value, sizeof(value))) goto End;
    if (!strcmp(token, "WIDTH")) pam->width = atoi(value);
    if (!strcmp(token, "HEIGHT")) pam->height = atoi(value);
    if (!strcmp(token, "DEPTH")) pam->depth = atoi(value);
    if (!strcmp(token, "MAXVAL")) maxval = atoi(value);
  }
  if (pam->width <= 0 || pam->height <= 0 || maxval != 255 || (pam->depth != 3 && pam->depth != 4)) goto End;
  size = (size_t)pam->width * pam->height * pam->depth;
  pam->pixels = (unsigned char*)malloc(size);
  ok = pam->pixels != NULL && fread(pam->pixels, 1, size, file) == size;
End:
  fclose(file);
  return ok;
}

typedef struct {
  int values[1024];
  int count;
} Progress;

static Progress progress;

static int RecordProgress(int percent, const WebPPicture* picture) {
  (void)picture;
  if (progress.count < (int)(sizeof(progress.values) / sizeof(progress.values[0]))) {
    progress.values[progress.count++] = percent;
  }
  return 1;
}

typedef struct {
  WebPConfig config;
  int keep_alpha;
  int lossless_preset;
  int use_lossless_preset;  // -1 unset, 0 don't use, 1 use
} Options;

static int ParsePreset(const char* name, WebPPreset* preset) {
  static const struct {
    const char* name;
    WebPPreset preset;
  } kPresets[] = {{"default", WEBP_PRESET_DEFAULT}, {"photo", WEBP_PRESET_PHOTO}, {"picture", WEBP_PRESET_PICTURE},
                  {"drawing", WEBP_PRESET_DRAWING}, {"icon", WEBP_PRESET_ICON},   {"text", WEBP_PRESET_TEXT}};
  size_t i;
  for (i = 0; i < sizeof(kPresets) / sizeof(kPresets[0]); ++i) {
    if (!strcmp(name, kPresets[i].name)) {
      *preset = kPresets[i].preset;
      return 1;
    }
  }
  return 0;
}

static int ParseFilter(const char* name, int* filter) {
  static const char* const kFilters[] = {"none", "fast", "best"};
  int i;
  for (i = 0; i < 3; ++i) {
    if (!strcmp(name, kFilters[i])) {
      *filter = i;
      return 1;
    }
  }
  return 0;
}

static int ParseHint(const char* name, WebPImageHint* hint) {
  if (!strcmp(name, "photo")) {
    *hint = WEBP_HINT_PHOTO;
  } else if (!strcmp(name, "picture")) {
    *hint = WEBP_HINT_PICTURE;
  } else if (!strcmp(name, "graph")) {
    *hint = WEBP_HINT_GRAPH;
  } else {
    return 0;
  }
  return 1;
}

static float ToFloat(const char* value) { return (float)strtod(value, NULL); }

static int ToInt(const char* value) { return (int)strtol(value, NULL, 0); }

// Returns the number of extra arguments consumed, or -1 on error.
static int ParseOption(Options* const opt, const char* name, int remaining, const char* const* next) {
  WebPConfig* const config = &opt->config;
  int consumed = 0;
  if (!strcmp(name, "-q") && remaining > 0) {
    config->quality = ToFloat(next[0]);
    opt->use_lossless_preset = 0;
    consumed = 1;
  } else if (!strcmp(name, "-m") && remaining > 0) {
    config->method = ToInt(next[0]);
    opt->use_lossless_preset = 0;
    consumed = 1;
  } else if (!strcmp(name, "-z") && remaining > 0) {
    opt->lossless_preset = ToInt(next[0]);
    if (opt->use_lossless_preset != 0) opt->use_lossless_preset = 1;
    consumed = 1;
  } else if (!strcmp(name, "-alpha_q") && remaining > 0) {
    config->alpha_quality = ToInt(next[0]);
    consumed = 1;
  } else if (!strcmp(name, "-alpha_method") && remaining > 0) {
    config->alpha_compression = ToInt(next[0]);
    consumed = 1;
  } else if (!strcmp(name, "-alpha_cleanup")) {
    config->exact = 0;
  } else if (!strcmp(name, "-exact")) {
    config->exact = 1;
  } else if (!strcmp(name, "-alpha_filter") && remaining > 0) {
    consumed = ParseFilter(next[0], &config->alpha_filtering) ? 1 : -1;
  } else if (!strcmp(name, "-noalpha")) {
    opt->keep_alpha = 0;
  } else if (!strcmp(name, "-lossless")) {
    config->lossless = 1;
  } else if (!strcmp(name, "-near_lossless") && remaining > 0) {
    config->near_lossless = ToInt(next[0]);
    config->lossless = 1;
    consumed = 1;
  } else if (!strcmp(name, "-hint") && remaining > 0) {
    consumed = ParseHint(next[0], &config->image_hint) ? 1 : -1;
  } else if (!strcmp(name, "-size") && remaining > 0) {
    config->target_size = ToInt(next[0]);
    consumed = 1;
  } else if (!strcmp(name, "-psnr") && remaining > 0) {
    config->target_PSNR = ToFloat(next[0]);
    consumed = 1;
  } else if (!strcmp(name, "-sns") && remaining > 0) {
    config->sns_strength = ToInt(next[0]);
    consumed = 1;
  } else if (!strcmp(name, "-f") && remaining > 0) {
    config->filter_strength = ToInt(next[0]);
    consumed = 1;
  } else if (!strcmp(name, "-af")) {
    config->autofilter = 1;
  } else if (!strcmp(name, "-jpeg_like")) {
    config->emulate_jpeg_size = 1;
  } else if (!strcmp(name, "-mt")) {
    ++config->thread_level;
  } else if (!strcmp(name, "-low_memory")) {
    config->low_memory = 1;
  } else if (!strcmp(name, "-strong")) {
    config->filter_type = 1;
  } else if (!strcmp(name, "-nostrong")) {
    config->filter_type = 0;
  } else if (!strcmp(name, "-sharpness") && remaining > 0) {
    config->filter_sharpness = ToInt(next[0]);
    consumed = 1;
  } else if (!strcmp(name, "-sharp_yuv")) {
    config->use_sharp_yuv = 1;
  } else if (!strcmp(name, "-pass") && remaining > 0) {
    config->pass = ToInt(next[0]);
    consumed = 1;
  } else if (!strcmp(name, "-qrange") && remaining > 1) {
    config->qmin = ToInt(next[0]);
    config->qmax = ToInt(next[1]);
    if (config->qmin < 0) config->qmin = 0;
    if (config->qmax > 100) config->qmax = 100;
    consumed = 2;
  } else if (!strcmp(name, "-pre") && remaining > 0) {
    config->preprocessing = ToInt(next[0]);
    consumed = 1;
  } else if (!strcmp(name, "-segments") && remaining > 0) {
    config->segments = ToInt(next[0]);
    consumed = 1;
  } else if (!strcmp(name, "-partition_limit") && remaining > 0) {
    config->partition_limit = ToInt(next[0]);
    consumed = 1;
  } else if (!strcmp(name, "-partitions") && remaining > 0) {  // not a cwebp option: sets config.partitions
    config->partitions = ToInt(next[0]);
    consumed = 1;
  } else if (!strcmp(name, "-preset") && remaining > 0) {
    WebPPreset preset;
    consumed = (ParsePreset(next[0], &preset) && WebPConfigPreset(config, preset, config->quality)) ? 1 : -1;
  } else {
    consumed = -1;
  }
  return consumed;
}

static int ParseOptions(Options* const opt, int argc, const char* argv[], const char** progress_file,
                        const char** stats_file) {
  int c;
  opt->keep_alpha = 1;
  opt->lossless_preset = 6;
  opt->use_lossless_preset = -1;
  if (!WebPConfigInit(&opt->config)) return 0;
  for (c = 0; c < argc; ++c) {
    int consumed;
    if (!strcmp(argv[c], "--progress") && c + 1 < argc) {
      *progress_file = argv[++c];
      consumed = 0;
    } else if (!strcmp(argv[c], "--stats") && c + 1 < argc) {
      *stats_file = argv[++c];
      consumed = 0;
    } else {
      consumed = ParseOption(opt, argv[c], argc - c - 1, argv + c + 1);
    }
    if (consumed < 0) {
      fprintf(stderr, "encode: bad option '%s'\n", argv[c]);
      return 0;
    }
    c += consumed;
  }
  if (opt->use_lossless_preset == 1 && !WebPConfigLosslessPreset(&opt->config, opt->lossless_preset)) return 0;
  // If a target size or PSNR was given, but somehow the -pass option was omitted, force a reasonable value.
  if (opt->config.target_size > 0 || opt->config.target_PSNR > 0) {
    if (opt->config.pass == 1) opt->config.pass = 6;
  }
  return WebPValidateConfig(&opt->config);
}

static int ImportPam(const Pam* pam, int keep_alpha, WebPPicture* picture) {
  const int stride = pam->width * pam->depth;
  int ok;
  picture->width = pam->width;
  picture->height = pam->height;
  if (pam->depth == 4 && keep_alpha) {
    ok = WebPPictureImportRGBA(picture, pam->pixels, stride);
  } else if (pam->depth == 4) {
    // like imageio/pnmdec.c: drop the alpha channel, then import RGB
    const size_t pixels = (size_t)pam->width * pam->height;
    unsigned char* const rgb = (unsigned char*)malloc(pixels * 3);
    size_t i;
    if (rgb == NULL) return 0;
    for (i = 0; i < pixels; ++i) memcpy(rgb + 3 * i, pam->pixels + 4 * i, 3);
    ok = WebPPictureImportRGB(picture, rgb, pam->width * 3);
    free(rgb);
  } else {
    ok = WebPPictureImportRGB(picture, pam->pixels, stride);
  }
  return ok;
}

static int WriteFile(const char* path, const void* data, size_t size) {
  FILE* const file = fopen(path, "wb");
  int ok;
  if (file == NULL) return 0;
  ok = fwrite(data, 1, size, file) == size;
  ok &= fclose(file) == 0;
  return ok;
}

static int WriteProgress(const char* path) {
  FILE* const file = fopen(path, "w");
  int i;
  if (file == NULL) return 0;
  for (i = 0; i < progress.count; ++i) fprintf(file, "%d\n", progress.values[i]);
  return fclose(file) == 0;
}

// One "name value..." line per WebPAuxStats field, floats as their IEEE-754 bit patterns in hex.
static int WriteStats(const char* path, const WebPAuxStats* const stats) {
  FILE* const file = fopen(path, "w");
  int i, s;
  if (file == NULL) return 0;
  fprintf(file, "coded_size %d\n", stats->coded_size);
  fprintf(file, "PSNR");
  for (i = 0; i < 5; ++i) {
    uint32_t bits;
    memcpy(&bits, &stats->PSNR[i], sizeof(bits));
    fprintf(file, " %08x", bits);
  }
  fprintf(file, "\nblock_count %d %d %d\n", stats->block_count[0], stats->block_count[1], stats->block_count[2]);
  fprintf(file, "header_bytes %d %d\n", stats->header_bytes[0], stats->header_bytes[1]);
  fprintf(file, "residual_bytes");
  for (s = 0; s < 3; ++s) {
    for (i = 0; i < 4; ++i) fprintf(file, " %d", stats->residual_bytes[s][i]);
  }
  fprintf(file, "\nsegment_size %d %d %d %d\n", stats->segment_size[0], stats->segment_size[1], stats->segment_size[2],
          stats->segment_size[3]);
  fprintf(file, "segment_quant %d %d %d %d\n", stats->segment_quant[0], stats->segment_quant[1], stats->segment_quant[2],
          stats->segment_quant[3]);
  fprintf(file, "segment_level %d %d %d %d\n", stats->segment_level[0], stats->segment_level[1], stats->segment_level[2],
          stats->segment_level[3]);
  fprintf(file, "alpha_data_size %d\n", stats->alpha_data_size);
  fprintf(file, "lossless_features %d\nhistogram_bits %d\ntransform_bits %d\ncache_bits %d\npalette_size %d\n",
          stats->lossless_features, stats->histogram_bits, stats->transform_bits, stats->cache_bits, stats->palette_size);
  fprintf(file, "lossless_size %d\nlossless_hdr_size %d\nlossless_data_size %d\ncross_color_transform_bits %d\n",
          stats->lossless_size, stats->lossless_hdr_size, stats->lossless_data_size, stats->cross_color_transform_bits);
  return fclose(file) == 0;
}

int HarnessEncode(int argc, const char* argv[]) {
  Options opt;
  Pam pam;
  WebPPicture picture;
  WebPMemoryWriter writer;
  const char* progress_file = NULL;
  const char* stats_file = NULL;
  WebPAuxStats stats;
  int ok;
  if (argc < 2) {
    fprintf(stderr, "usage: encode <in.pam> <out.webp> [--progress <file>] [--stats <file>] [cwebp options]\n");
    return 1;
  }
  if (!ParseOptions(&opt, argc - 2, argv + 2, &progress_file, &stats_file)) {
    fprintf(stderr, "encode: invalid configuration\n");
    return 1;
  }
  if (!ReadPam(argv[0], &pam)) {
    fprintf(stderr, "encode: cannot read %s\n", argv[0]);
    return 1;
  }
  if (!WebPPictureInit(&picture)) return 1;
  // Same choice as cwebp: ARGB samples when the encoder needs them, YUVA otherwise.
  picture.use_argb = opt.config.lossless || opt.config.use_sharp_yuv || opt.config.preprocessing > 0;
  ok = ImportPam(&pam, opt.keep_alpha, &picture);
  free(pam.pixels);
  WebPMemoryWriterInit(&writer);
  picture.writer = WebPMemoryWrite;
  picture.custom_ptr = &writer;
  picture.progress_hook = RecordProgress;
  if (stats_file != NULL) picture.stats = &stats;
  progress.count = 0;
  ok = ok && WebPEncode(&opt.config, &picture);
  if (!ok) {
    fprintf(stderr, "encode: error %d\n", picture.error_code);
  }
  ok = ok && WriteFile(argv[1], writer.mem, writer.size);
  ok = ok && (progress_file == NULL || WriteProgress(progress_file));
  ok = ok && (stats_file == NULL || WriteStats(stats_file, &stats));
  WebPMemoryWriterClear(&writer);
  WebPPictureFree(&picture);
  return ok ? 0 : 1;
}
