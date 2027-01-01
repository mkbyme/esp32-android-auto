#pragma once
#include <stddef.h>
#include <stdint.h>

// Đọc kích thước ảnh từ đoạn SOF của JPEG. false nếu không thấy.
inline bool jpegSize(const uint8_t* p, size_t n, uint16_t& w, uint16_t& h) {
  if (n < 4 || p[0] != 0xFF || p[1] != 0xD8) return false;
  size_t i = 2;
  while (i + 4 <= n) {
    if (p[i] != 0xFF) return false;
    uint8_t m = p[i + 1];
    if (m == 0xFF) { i++; continue; }  // byte đệm
    size_t len = (p[i + 2] << 8) | p[i + 3];
    if (m >= 0xC0 && m <= 0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) {
      if (len < 7 || i + 9 > n) return false;
      h = (p[i + 5] << 8) | p[i + 6];
      w = (p[i + 7] << 8) | p[i + 8];
      return w && h;
    }
    if (m == 0xDA || len < 2) return false;  // đã tới dữ liệu ảnh
    i += 2 + len;
  }
  return false;
}
