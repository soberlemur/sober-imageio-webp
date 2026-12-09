/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 *
 * Redistribution and use in source and binary forms, with or without modification, are permitted provided that the
 * following conditions are met: see the LICENSE file in the root of this repository (BSD-3-Clause).
 */
// 'tables': dumps libwebp lookup tables that the Java port computes or transcribes, so they can be compared.
// The yuv.c gamma tables are static in libwebp and only reachable in the patched build
// (tools/reference/patches/0001-harness-gamma-table-accessor.patch).

#include <stdio.h>

#include "harness.h"
#include "sharpyuv/sharpyuv_gamma.h"
#include "src/dsp/lossless_common.h"
#include "wdmp.h"

#define SHARPYUV_GAMMA_TO_LINEAR_TAB_SIZE ((1 << 10) + 2)
#define SHARPYUV_LINEAR_TO_GAMMA_TAB_SIZE ((1 << 9) + 2)

#if defined(WEBP_HARNESS_PATCHED)
void WebPHarnessGetGammaTables(const uint16_t** const gamma_to_linear, const int** const linear_to_gamma,
                               int* const linear_to_gamma_size);
#endif

int HarnessTables(int argc, const char* argv[]) {
  Wdmp dump;
  int ok;
  if (argc != 1) {
    fprintf(stderr, "usage: tables <out.wdmp>\n");
    return 1;
  }
  WdmpInit(&dump);
  WdmpAdd(&dump, "lossless.kLog2Table", WDMP_U32, LOG_LOOKUP_IDX_MAX, kLog2Table);
  WdmpAdd(&dump, "lossless.kSLog2Table", WDMP_U64, LOG_LOOKUP_IDX_MAX, kSLog2Table);
  SharpYuvInitGammaTables();
  WdmpAdd(&dump, "sharpyuv.kGammaToLinearTabSrgb", WDMP_U32, SHARPYUV_GAMMA_TO_LINEAR_TAB_SIZE,
          kSharpYuvGammaToLinearTabSrgb);
  WdmpAdd(&dump, "sharpyuv.kLinearToGammaTabSrgb", WDMP_U32, SHARPYUV_LINEAR_TO_GAMMA_TAB_SIZE,
          kSharpYuvLinearToGammaTabSrgb);
  WdmpAdd(&dump, "sharpyuv.kGammaToLinearTabS", WDMP_U32, SHARPYUV_GAMMA_TO_LINEAR_TAB_SIZE,
          kSharpYuvGammaToLinearTabS);
  WdmpAdd(&dump, "sharpyuv.kLinearToGammaTabS", WDMP_U32, SHARPYUV_LINEAR_TO_GAMMA_TAB_SIZE,
          kSharpYuvLinearToGammaTabS);
#if defined(WEBP_HARNESS_PATCHED)
  {
    const uint16_t* gamma_to_linear;
    const int* linear_to_gamma;
    int linear_to_gamma_size;
    WebPHarnessGetGammaTables(&gamma_to_linear, &linear_to_gamma, &linear_to_gamma_size);
    WdmpAdd(&dump, "yuv.kGammaToLinearTab", WDMP_U16, 256, gamma_to_linear);
    WdmpAdd(&dump, "yuv.kLinearToGammaTab", WDMP_I32, (uint32_t)linear_to_gamma_size, linear_to_gamma);
  }
#endif
  ok = WdmpWrite(argv[0], &dump);
  WdmpFree(&dump);
  return ok ? 0 : 1;
}
