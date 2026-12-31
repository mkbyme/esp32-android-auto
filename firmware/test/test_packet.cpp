// Chạy: g++ -std=c++17 -Wall -fsanitize=address,undefined -I../src test_packet.cpp -o /tmp/t && /tmp/t
#include "packet.h"
#include <cassert>
#include <cstdio>
#include <vector>
#include <cstdlib>
using V = std::vector<uint8_t>;
struct S : PacketParser::Sink {
  uint8_t mem[70000]; bool busy = false, refuse = false; std::vector<V> got; std::vector<int> seqs;
  uint8_t* acquire(uint8_t, size_t) override { if (refuse) return nullptr; assert(!busy); busy = true; return mem; }
  void complete(uint8_t, uint8_t q, uint8_t* b, size_t n) override { got.push_back(n ? V(b, b + n) : V()); seqs.push_back(q); busy = false; }
  void discard(uint8_t*) override { busy = false; }
};
V make(uint8_t type, uint8_t seq, const V& d) {
  V o{0xA5, 0x5A, type, seq, uint8_t(d.size()), uint8_t(d.size() >> 8)};
  uint32_t c = crc32Update(crc32Update(0, &o[2], 4), d.data(), d.size());
  for (int i = 0; i < 4; i++) o.push_back(c >> (8 * i));
  o.insert(o.end(), d.begin(), d.end());
  return o;
}
int main() {
  assert(crc32Update(0, (const uint8_t*)"123456789", 9) == 0xCBF43926);
  // Vector chung với LinkTest.kt
  V g = make(1, 7, {1, 2, 3});
  for (auto b : g) printf("%02x", b); puts("");
  V body(5000); for (auto& b : body) b = rand();
  { S s; PacketParser p(s, 24000); V st; for (int i = 0; i < 50; i++) { V m = make(1, i, body); st.insert(st.end(), m.begin(), m.end()); V k = make(2, i, {}); st.insert(st.end(), k.begin(), k.end()); }
    for (size_t i = 0; i < st.size();) { size_t n = 1 + rand() % 700; if (n > st.size() - i) n = st.size() - i; p.feed(&st[i], n); i += n; }
    assert(s.got.size() == 100 && s.got[0] == body && s.got[1].empty() && p.crcErrors == 0); }
  { S s; PacketParser p(s, 24000); V m = make(1, 1, body); m[100] ^= 1; p.feed(m.data(), m.size()); V k = make(1, 2, body); p.feed(k.data(), k.size());
    assert(p.crcErrors == 1 && s.got.size() == 1 && s.seqs[0] == 2 && !s.busy); }
  { S s; PacketParser p(s, 24000); V j{0xA5, 0xA5, 0x5A, 0xFF, 0x00, 0xFF, 0xFF, 0xA5}; p.feed(j.data(), j.size()); V k = make(1, 3, body); p.feed(k.data(), k.size()); assert(s.got.size() == 1); }
  { // mất một đoạn giữa gói: phải tự đồng bộ lại
    S s; PacketParser p(s, 24000); V m = make(1, 1, body); p.feed(m.data(), 2000); for (int i = 2; i < 8; i++) { V k = make(1, i, body); p.feed(k.data(), k.size()); }
    assert(s.got.size() >= 4 && s.seqs.back() == 7); }
  { S s; PacketParser p(s, 24000); s.refuse = true; V m = make(1, 1, body); p.feed(m.data(), m.size()); s.refuse = false; p.feed(m.data(), m.size()); assert(p.dropped == 1 && s.got.size() == 1); }
  { S s; PacketParser p(s, 24000); V m = make(1, 1, body); p.feed(m.data(), 900); p.reset(); assert(!s.busy); p.feed(m.data(), m.size()); assert(s.got.size() == 1); }
  puts("OK");
}
