/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 *
 * Redistribution and use in source and binary forms, with or without modification, are permitted provided that the
 * following conditions are met: see the LICENSE file in the root of this repository (BSD-3-Clause).
 */
// Verification harness for the Java port of the libwebp encoder. Linked against the pinned libwebp build.
//
//   webp_harness encode <in.pam> <out.webp> [--progress <file>] [--stats <file>] [cwebp options...]
//   webp_harness vp8l-bits <scripts.wdmp> <out.wdmp>
//   webp_harness vp8-bits <scripts.wdmp> <out.wdmp>
//   webp_harness log-blocks <threads> <first-block> <end-block> <out.wdmp>
//   webp_harness log-values <block> <out.wdmp>
//   webp_harness tables <out.wdmp>
//   webp_harness enc-dsp <in.wdmp> <out.wdmp>
//   webp_harness yuv <in.pam> <out.wdmp> <argb|sharp|import> [--dithering <float>] [--cleanup]
//
// With WEBP_HARNESS_LOG=fdlibm in the environment, libwebp's two log()-based entropy functions use fdlibm's log, the
// algorithm of Java's StrictMath.log (harness_fdlibm.c).

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "harness.h"
#include "harness_fdlibm.h"

typedef struct {
  const char* name;
  int (*run)(int argc, const char* argv[]);
} Command;

static const Command kCommands[] = {
    {"encode", HarnessEncode},         {"vp8l-bits", HarnessVp8lBits}, {"vp8-bits", HarnessVp8Bits},
    {"log-blocks", HarnessLogBlocks}, {"log-values", HarnessLogValues}, {"tables", HarnessTables},
    {"enc-dsp", HarnessEncDsp},
    {"yuv", HarnessYuv},
};

int main(int argc, const char* argv[]) {
  size_t i;
  const char* const log_mode = getenv("WEBP_HARNESS_LOG");
  if (log_mode != NULL && !strcmp(log_mode, "fdlibm")) {
    HarnessUseFdlibmLog();
  } else if (log_mode != NULL && log_mode[0] != '\0' && strcmp(log_mode, "libm")) {
    fprintf(stderr, "unknown WEBP_HARNESS_LOG '%s' (libm or fdlibm)\n", log_mode);
    return 1;
  }
  if (argc >= 2) {
    for (i = 0; i < sizeof(kCommands) / sizeof(kCommands[0]); ++i) {
      if (!strcmp(argv[1], kCommands[i].name)) {
        return kCommands[i].run(argc - 2, argv + 2);
      }
    }
  }
  fprintf(stderr, "usage: webp_harness <encode|vp8l-bits|vp8-bits|log-blocks|log-values|tables|enc-dsp|yuv> ...\n");
  return 1;
}
