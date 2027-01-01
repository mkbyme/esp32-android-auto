// Chạy: g++ -std=c++17 -Wall -fsanitize=address,undefined -I../src test_jpeg_size.cpp -o /tmp/j && /tmp/j
#include "jpeg_size.h"
#include "screens.h"
#include <cassert>
#include <cstdio>
#include <vector>
int main() {
  uint16_t w = 0, h = 0;
  assert(jpegSize(screen_wait, sizeof screen_wait, w, h) && w == 240 && h == 240);
  assert(jpegSize(screen_lost, sizeof screen_lost, w, h) && w == 240 && h == 240);
  // Ảnh không vuông, có byte đệm trước SOF
  std::vector<uint8_t> v{0xFF, 0xD8, 0xFF, 0xE0, 0, 4, 1, 2, 0xFF, 0xFF, 0xC0, 0, 17, 8, 1, 0x40, 0, 170, 3};
  assert(jpegSize(v.data(), v.size(), w, h) && w == 170 && h == 320);
  // Cắt cụt ở mọi chỗ: không được đọc quá vùng nhớ
  for (size_t n = 0; n < 18; n++) { std::vector<uint8_t> c(v.begin(), v.begin() + n); assert(!jpegSize(c.data(), n, w, h)); }
  for (size_t n = 0; n < 700; n++) { std::vector<uint8_t> c(screen_wait, screen_wait + n); jpegSize(c.data(), n, w, h); }
  puts("OK");
}
