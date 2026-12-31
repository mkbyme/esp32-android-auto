#pragma once
// Gói dữ liệu điện thoại -> ESP32:
//   A5 5A | loại u8 | số thứ tự u8 | độ dài u16 LE | CRC32 u32 LE | dữ liệu
// CRC32 (zlib) tính trên loại, số thứ tự, độ dài và dữ liệu.
#include <stddef.h>
#include <stdint.h>
#include <string.h>

enum PacketType : uint8_t { PKT_JPEG = 1, PKT_KEEPALIVE = 2, PKT_TIME = 3 /* u32 LE: giây epoch theo giờ địa phương */ };

inline uint32_t crc32Update(uint32_t crc, const uint8_t* p, size_t n) {
  static const uint32_t t[16] = {0x00000000, 0x1db71064, 0x3b6e20c8, 0x26d930ac, 0x76dc4190, 0x6b6b51f4,
                                 0x4db26158, 0x5005713c, 0xedb88320, 0xf00f9344, 0xd6d6a3e8, 0xcb61b38c,
                                 0x9b64c2b0, 0x86d3d2d4, 0xa00ae278, 0xbdbdf21c};
  crc = ~crc;
  while (n--) {
    crc ^= *p++;
    crc = (crc >> 4) ^ t[crc & 15];
    crc = (crc >> 4) ^ t[crc & 15];
  }
  return ~crc;
}

// Tách gói từ luồng byte. Sink cấp vùng nhớ và nhận gói đã đúng CRC.
class PacketParser {
 public:
  struct Sink {
    // Trả nullptr thì gói bị đọc bỏ.
    virtual uint8_t* acquire(uint8_t type, size_t len) = 0;
    virtual void complete(uint8_t type, uint8_t seq, uint8_t* buf, size_t len) = 0;
    virtual void discard(uint8_t* buf) = 0;
  };

  PacketParser(Sink& s, size_t maxLen) : sink(s), maxLen(maxLen) {}
  uint32_t crcErrors = 0, dropped = 0, resyncs = 0;

  void reset() {
    if (buf) sink.discard(buf);
    buf = nullptr;
    pos = 0;
    inBody = false;
  }

  void feed(const uint8_t* p, size_t n) {
    while (n) {
      if (!inBody) {
        hdr[pos++] = *p++;
        n--;
        if (pos == HEADER) header();
        else check();
      } else {
        size_t k = len - pos < n ? len - pos : n;
        if (buf) {
          memcpy(buf + pos, p, k);
          crc = crc32Update(crc, p, k);
        }
        pos += k;
        p += k;
        n -= k;
        if (pos == len) finish();
      }
    }
  }

 private:
  static const size_t HEADER = 10;
  Sink& sink;
  size_t maxLen;
  uint8_t hdr[HEADER];
  size_t pos = 0, len = 0;
  uint8_t* buf = nullptr;
  uint32_t crc = 0;
  bool inBody = false;

  // Bỏ từng byte cho tới khi phần đầu khớp A5 5A.
  void check() {
    while (pos && (hdr[0] != 0xA5 || (pos > 1 && hdr[1] != 0x5A))) shift();
  }
  void shift() {
    memmove(hdr, hdr + 1, --pos);
    resyncs++;
  }
  void header() {
    check();
    if (pos < HEADER) return;
    len = hdr[4] | (hdr[5] << 8);
    if (len > maxLen) {
      shift();
      check();
      return;
    }
    crc = crc32Update(0, hdr + 2, 4);
    buf = len ? sink.acquire(hdr[2], len) : nullptr;
    if (len && !buf) dropped++;
    pos = 0;
    inBody = true;
    if (!len) finish();
  }
  void finish() {
    uint32_t want = hdr[6] | (hdr[7] << 8) | (hdr[8] << 16) | ((uint32_t)hdr[9] << 24);
    uint8_t* b = buf;
    buf = nullptr;
    pos = 0;
    inBody = false;
    if (len && !b) return;
    if (crc == want) sink.complete(hdr[2], hdr[3], b, len);
    else {
      crcErrors++;
      if (b) sink.discard(b);
    }
  }
};
