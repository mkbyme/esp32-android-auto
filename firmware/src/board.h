#pragma once
// Chân lấy từ firmware ChronosESP32 gốc của board (backup/flash-goc-4MB.bin)
#define LGFX_USE_V1
#include <LovyanGFX.hpp>

class Display : public lgfx::LGFX_Device {
  lgfx::Panel_GC9A01 panel;
  lgfx::Bus_SPI bus;
 public:
  Display() {
    auto b = bus.config();
    b.spi_host = VSPI_HOST;
    b.freq_write = 40000000;
    b.pin_sclk = 18;
    b.pin_mosi = 23;
    b.pin_miso = -1;
    b.pin_dc = 25;
    b.dma_channel = 1;
    bus.config(b);
    panel.setBus(&bus);
    auto p = panel.config();
    p.pin_cs = 5;
    p.pin_rst = 4;
    p.panel_width = p.memory_width = 240;
    p.panel_height = p.memory_height = 240;
    p.readable = false;
    p.invert = true;
    panel.config(p);
    setPanel(&panel);
  }
};
