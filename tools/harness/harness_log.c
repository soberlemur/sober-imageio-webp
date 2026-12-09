/*
 * Created on 25/11/26
 * Copyright 2026 by Sober Lemur S.r.l. (info@soberlemur.com).
 *
 * Redistribution and use in source and binary forms, with or without modification, are permitted provided that the
 * following conditions are met: see the LICENSE file in the root of this repository (BSD-3-Clause).
 */
// 'log-blocks' and 'log-values': the exhaustive check of the libm log() calls in the lossless entropy code
// (FastSLog2Slow_C and FastLog2Slow_C in src/dsp/lossless_enc.c, docs/DESIGN.md §3.6).
//
// The uint32 domain is split in blocks of 2^20 values. For each block, the integer results of both functions over
// [max(block << 20, LOG_START), (block + 1) << 20) are folded with FNV-1a over 64-bit words. The Java side computes
// the same hashes, and only blocks whose hashes differ need 'log-values' to find the exact inputs.

#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>

#include "harness.h"
#include "src/dsp/lossless.h"
#include "src/dsp/lossless_common.h"
#include "wdmp.h"

#define BLOCK_BITS 20
#define NUM_BLOCKS (1u << (32 - BLOCK_BITS))
// Both functions are only called by libwebp for v >= LOG_LOOKUP_IDX_MAX (256).
#define LOG_START LOG_LOOKUP_IDX_MAX
#define FNV_OFFSET 0xcbf29ce484222325ull
#define FNV_PRIME 0x100000001b3ull

static uint64_t Fnv(uint64_t hash, uint64_t value) { return (hash ^ value) * FNV_PRIME; }

static uint64_t BlockStart(uint32_t block) {
  const uint64_t start = (uint64_t)block << BLOCK_BITS;
  return start < LOG_START ? LOG_START : start;
}

typedef struct {
  uint32_t first;
  uint32_t end;
  atomic_uint next;
  uint64_t* slog_hash;
  uint64_t* log_hash;
} Job;

static void* Worker(void* arg) {
  Job* const job = (Job*)arg;
  for (;;) {
    const uint32_t block = atomic_fetch_add(&job->next, 1u);
    uint64_t v, slog = FNV_OFFSET, log2 = FNV_OFFSET;
    const uint64_t end = (uint64_t)(block + 1) << BLOCK_BITS;
    if (block >= job->end) break;
    for (v = BlockStart(block); v < end; ++v) {
      slog = Fnv(slog, VP8LFastSLog2Slow((uint32_t)v));
      log2 = Fnv(log2, VP8LFastLog2Slow((uint32_t)v));
    }
    job->slog_hash[block - job->first] = slog;
    job->log_hash[block - job->first] = log2;
  }
  return NULL;
}

int HarnessLogBlocks(int argc, const char* argv[]) {
  Job job;
  pthread_t threads[256];
  int num_threads, i, ok;
  uint32_t* blocks;
  uint32_t b, count;
  Wdmp dump;
  if (argc != 4) {
    fprintf(stderr, "usage: log-blocks <threads> <first-block> <end-block> <out.wdmp>\n");
    return 1;
  }
  num_threads = atoi(argv[0]);
  job.first = (uint32_t)strtoul(argv[1], NULL, 0);
  job.end = (uint32_t)strtoul(argv[2], NULL, 0);
  if (num_threads < 1 || num_threads > 256 || job.first >= job.end || job.end > NUM_BLOCKS) return 1;
  count = job.end - job.first;
  atomic_init(&job.next, job.first);
  job.slog_hash = (uint64_t*)calloc(count, sizeof(uint64_t));
  job.log_hash = (uint64_t*)calloc(count, sizeof(uint64_t));
  blocks = (uint32_t*)calloc(count, sizeof(uint32_t));
  if (job.slog_hash == NULL || job.log_hash == NULL || blocks == NULL) return 2;
  VP8LEncDspInit();
  for (i = 0; i < num_threads; ++i) pthread_create(&threads[i], NULL, Worker, &job);
  for (i = 0; i < num_threads; ++i) pthread_join(threads[i], NULL);
  for (b = 0; b < count; ++b) blocks[b] = job.first + b;
  WdmpInit(&dump);
  {
    const uint32_t meta[3] = {BLOCK_BITS, LOG_START, (uint32_t)LOG_LOOKUP_IDX_MAX};
    WdmpAdd(&dump, "meta.block_bits.start.lookup_max", WDMP_U32, 3, meta);
  }
  WdmpAdd(&dump, "block", WDMP_U32, count, blocks);
  WdmpAdd(&dump, "slog_hash", WDMP_U64, count, job.slog_hash);
  WdmpAdd(&dump, "log_hash", WDMP_U64, count, job.log_hash);
  ok = WdmpWrite(argv[3], &dump);
  WdmpFree(&dump);
  free(job.slog_hash);
  free(job.log_hash);
  free(blocks);
  return ok ? 0 : 1;
}

int HarnessLogValues(int argc, const char* argv[]) {
  uint32_t block, n, count;
  uint64_t start, v;
  uint64_t* slog;
  uint32_t* log2;
  Wdmp dump;
  int ok;
  if (argc != 2) {
    fprintf(stderr, "usage: log-values <block> <out.wdmp>\n");
    return 1;
  }
  block = (uint32_t)strtoul(argv[0], NULL, 0);
  if (block >= NUM_BLOCKS) return 1;
  start = BlockStart(block);
  count = (uint32_t)((((uint64_t)block + 1) << BLOCK_BITS) - start);
  slog = (uint64_t*)malloc(count * sizeof(*slog));
  log2 = (uint32_t*)malloc(count * sizeof(*log2));
  if (slog == NULL || log2 == NULL) return 2;
  VP8LEncDspInit();
  for (n = 0, v = start; n < count; ++n, ++v) {
    slog[n] = VP8LFastSLog2Slow((uint32_t)v);
    log2[n] = VP8LFastLog2Slow((uint32_t)v);
  }
  WdmpInit(&dump);
  {
    const uint32_t first = (uint32_t)start;
    WdmpAdd(&dump, "first", WDMP_U32, 1, &first);
  }
  WdmpAdd(&dump, "slog", WDMP_U64, count, slog);
  WdmpAdd(&dump, "log", WDMP_U32, count, log2);
  ok = WdmpWrite(argv[1], &dump);
  WdmpFree(&dump);
  free(slog);
  free(log2);
  return ok ? 0 : 1;
}
