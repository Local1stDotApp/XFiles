/*
 * liblzma's CRC32 and CRC64 without their lookup tables in the library.
 *
 * Upstream's crc32_fast.c and crc64_fast.c carry 8 KB of tables each. Tables of random-looking
 * numbers don't compress, so they made up a thirtieth of the library's size. CRC32 goes to the
 * system zlib, which already does the same checksum (with the CPU's CRC instructions where it
 * can). CRC64, the default check of .xz files, keeps upstream's slice-by-four algorithm with
 * tables computed at the first use, which takes a few microseconds.
 */
#include <limits.h>
#include <pthread.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>
#include <zlib.h>

#include "lzma.h"

#define CRC64_POLY UINT64_C(0xC96C5795D7870F42)

static uint64_t table[4][256];
static pthread_once_t table_once = PTHREAD_ONCE_INIT;

static void init_table(void) {
    for (uint32_t i = 0; i < 256; i++) {
        uint64_t r = i;
        for (int bit = 0; bit < 8; bit++) r = (r >> 1) ^ (CRC64_POLY & (0 - (r & 1)));
        table[0][i] = r;
    }
    for (int s = 1; s < 4; s++) {
        for (uint32_t i = 0; i < 256; i++) {
            uint64_t r = table[s - 1][i];
            table[s][i] = (r >> 8) ^ table[0][r & 0xff];
        }
    }
}

extern LZMA_API(uint32_t) lzma_crc32(const uint8_t *buf, size_t size, uint32_t crc) {
    while (size > 0) {
        uInt n = size < UINT_MAX ? (uInt)size : UINT_MAX;
        crc = (uint32_t)crc32(crc, buf, n);
        buf += n;
        size -= n;
    }
    return crc;
}

/* Every Android ABI, and every host that runs the unit tests, is little-endian. */
#if __BYTE_ORDER__ != __ORDER_LITTLE_ENDIAN__
#error "lzma_crc64 needs a little-endian CPU"
#endif

extern LZMA_API(uint64_t) lzma_crc64(const uint8_t *buf, size_t size, uint64_t crc) {
    pthread_once(&table_once, init_table);
    crc = ~crc;
    while (size > 0 && ((uintptr_t)buf & 3) != 0) {
        crc = (crc >> 8) ^ table[0][(uint8_t)crc ^ *buf++];
        size--;
    }
    for (; size >= 4; size -= 4, buf += 4) {
        uint32_t w;
        memcpy(&w, buf, 4);
        w ^= (uint32_t)crc;
        crc = (crc >> 32) ^ table[3][w & 0xff] ^ table[2][(w >> 8) & 0xff] ^
              table[1][(w >> 16) & 0xff] ^ table[0][w >> 24];
    }
    while (size-- > 0) crc = (crc >> 8) ^ table[0][(uint8_t)crc ^ *buf++];
    return ~crc;
}
