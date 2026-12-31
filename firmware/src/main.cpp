// Màn hình phụ Bluetooth: nhận ảnh JPEG 240x240 từ app ESP HUD và vẽ thẳng ra màn tròn.
#include <Arduino.h>
#include <BluetoothSerial.h>
#include "board.h"
#include "packet.h"
#include "screens.h"

static const char* BT_NAME = "ESP HUD";
static const size_t MAX_JPEG = 24000;
static const uint32_t LINK_TIMEOUT_MS = 3000;

static Display lcd;
static BluetoothSerial bt;

struct Frame { uint8_t* buf; uint16_t len; uint8_t seq; };
static QueueHandle_t freeQ, readyQ;
static volatile uint32_t lastPacketMs = 0;
static volatile uint32_t rxBytes = 0;
static volatile bool connected = false;
static volatile bool resetParser = false;

// Giờ địa phương do điện thoại gửi, ESP32 tự đếm tiếp. clockBase = giây epoch lúc khởi động.
static uint8_t timeBuf[4];
static volatile uint32_t clockBase = 0;
static uint32_t upSeconds() { return esp_timer_get_time() / 1000000; }

struct LinkSink : PacketParser::Sink {
  uint8_t* acquire(uint8_t type, size_t len) override {
    if (type == PKT_TIME) return len == sizeof(timeBuf) ? timeBuf : nullptr;
    uint8_t* b = nullptr;
    if (type == PKT_JPEG) xQueueReceive(freeQ, &b, 0);
    return b;
  }
  void complete(uint8_t type, uint8_t seq, uint8_t* buf, size_t len) override {
    lastPacketMs = millis();
    if (type == PKT_TIME && buf) {
      clockBase = (buf[0] | (buf[1] << 8) | (buf[2] << 16) | ((uint32_t)buf[3] << 24)) - upSeconds();
      return;
    }
    if (type != PKT_JPEG || !buf) return;
    Frame f{buf, (uint16_t)len, seq};
    xQueueSend(readyQ, &f, 0);
  }
  void discard(uint8_t* buf) override { if (buf != timeBuf) xQueueSend(freeQ, &buf, 0); }
};
static LinkSink sink;
static PacketParser parser(sink, MAX_JPEG);

// Chạy trong tác vụ Bluetooth; parser chỉ được dùng ở đây.
static void onData(const uint8_t* data, size_t len) {
  if (resetParser) { parser.reset(); resetParser = false; }
  rxBytes += len;
  parser.feed(data, len);
}

static void onSpp(esp_spp_cb_event_t ev, esp_spp_cb_param_t*) {
  if (ev == ESP_SPP_SRV_OPEN_EVT) { resetParser = true; lastPacketMs = millis(); connected = true; }
  else if (ev == ESP_SPP_CLOSE_EVT) connected = false;
}

enum Screen { S_NONE, S_WAIT, S_LOST, S_LIVE };
static Screen screen = S_NONE;

// Đồng hồ trên màn hình chờ/mất kết nối; vẽ lại khi đổi phút.
static void drawClock(bool force) {
  static uint32_t shown = 0;
  uint32_t base = clockBase, now = base ? base + upSeconds() : 0;
  if (!force && now / 60 == shown) return;
  shown = now / 60;
  char hm[8] = "--:--", date[24] = "";
  if (now) {
    static const char* wd[] = {"CN", "T2", "T3", "T4", "T5", "T6", "T7"};
    time_t t = now;
    struct tm d;
    gmtime_r(&t, &d);
    snprintf(hm, sizeof hm, "%02d:%02d", d.tm_hour, d.tm_min);
    snprintf(date, sizeof date, "%s, %02d/%02d/%04d", wd[d.tm_wday], d.tm_mday, d.tm_mon + 1, d.tm_year + 1900);
  }
  lcd.fillRect(30, 48, 180, 100, TFT_BLACK);
  lcd.setTextDatum(middle_center);
  lcd.setTextColor(TFT_WHITE);
  lcd.setFont(&fonts::FreeSansBold24pt7b);
  lcd.setTextSize(1.35f);
  lcd.drawString(hm, 120, 84);
  lcd.setTextSize(1);
  lcd.setFont(&fonts::FreeSansBold12pt7b);
  lcd.drawString(date, 120, 130);
}

static void show(Screen s) {
  if (screen == s) { drawClock(false); return; }
  screen = s;
  if (s == S_WAIT) lcd.drawJpg(screen_wait, sizeof(screen_wait), 0, 0);
  if (s == S_LOST) lcd.drawJpg(screen_lost, sizeof(screen_lost), 0, 0);
  drawClock(true);
}

static void ack(uint8_t seq, bool ok) {
  uint8_t r[4] = {'K', seq, (uint8_t)(ok ? 0 : 1), '\n'};
  bt.write(r, sizeof r);
}

void setup() {
  Serial.begin(115200);
  lcd.init();
  lcd.fillScreen(TFT_BLACK);
  freeQ = xQueueCreate(2, sizeof(uint8_t*));
  readyQ = xQueueCreate(2, sizeof(Frame));
  for (int i = 0; i < 2; i++) {
    uint8_t* b = (uint8_t*)malloc(MAX_JPEG);
    if (!b) { Serial.println("het RAM"); return; }
    xQueueSend(freeQ, &b, 0);
  }
  bt.register_callback(onSpp);
  bt.onData(onData);
  if (!bt.begin(BT_NAME)) Serial.println("Bluetooth khong khoi dong duoc");
  show(S_WAIT);
  Serial.printf("san sang, ten=%s, mac=%s, heap=%u\n", BT_NAME, bt.getBtAddressString().c_str(), ESP.getFreeHeap());
}

void loop() {
  static uint32_t frames = 0, bad = 0, drawUs = 0, statMs = 0, statBytes = 0;
  static bool wasLive = false;
  Frame f;
  if (xQueueReceive(readyQ, &f, pdMS_TO_TICKS(50))) {
    uint32_t t = micros();
    bool ok = lcd.drawJpg(f.buf, f.len, 0, 0);
    drawUs += micros() - t;
    xQueueSend(freeQ, &f.buf, 0);
    ack(f.seq, ok);
    if (ok) { frames++; screen = S_LIVE; wasLive = true; } else bad++;
  } else if (!connected || millis() - lastPacketMs > LINK_TIMEOUT_MS) {
    // Không bao giờ giữ lại hình chỉ đường cũ.
    show(wasLive ? S_LOST : S_WAIT);
  }
  if (millis() - statMs >= 5000) {
    uint32_t dt = millis() - statMs, by = rxBytes;
    if (frames || bad)
      Serial.printf("fps=%.1f kB/s=%.1f ve=%ums loi_jpeg=%u crc=%u bo=%u heap=%u min=%u\n", frames * 1000.0 / dt,
                    (by - statBytes) / 1.024 / dt, drawUs / 1000 / max<uint32_t>(1, frames + bad), bad,
                    parser.crcErrors, parser.dropped, ESP.getFreeHeap(), ESP.getMinFreeHeap());
    statMs = millis(); statBytes = by; frames = bad = drawUs = 0;
  }
}
