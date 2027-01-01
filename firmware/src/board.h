#pragma once
// Mặc định: màn tròn GC9A01 240x240, chân lấy từ firmware ChronosESP32 gốc của board (backup/flash-goc-4MB.bin).
// Màn khác: chọn env trong platformio.ini, hoặc ghi đè các macro dưới đây bằng build_src_flags.
#define LGFX_USE_V1
#include <LovyanGFX.hpp>

// Driver và kích thước, tính theo chiều dọc của tấm nền.
#ifndef LCD_PANEL
#define LCD_PANEL Panel_GC9A01
#define LCD_INVERT true
#endif
#ifndef LCD_W
#define LCD_W 240
#endif
#ifndef LCD_H
#define LCD_H 240
#endif
// Bộ nhớ của chip điều khiển và vị trí tấm nền trong đó.
#ifndef LCD_MEM_W
#define LCD_MEM_W LCD_W
#endif
#ifndef LCD_MEM_H
#define LCD_MEM_H LCD_H
#endif
#ifndef LCD_X
#define LCD_X 0
#endif
#ifndef LCD_Y
#define LCD_Y 0
#endif
// Màu bị âm bản thì đổi LCD_INVERT; đỏ và xanh dương bị tráo thì đổi LCD_RGB.
#ifndef LCD_INVERT
#define LCD_INVERT false
#endif
#ifndef LCD_RGB
#define LCD_RGB false
#endif
// Hình bị ngược: 2 là quay 180 độ. Cộng 4 là lật gương.
#ifndef LCD_ROTATION
#define LCD_ROTATION 0
#endif
#ifndef LCD_HZ
#define LCD_HZ 40000000
#endif

// Chân. -1 là không nối.
#ifndef LCD_SCLK
#define LCD_SCLK 18
#endif
#ifndef LCD_MOSI
#define LCD_MOSI 23
#endif
#ifndef LCD_CS
#define LCD_CS 5
#endif
#ifndef LCD_DC
#define LCD_DC 25
#endif
#ifndef LCD_RST
#define LCD_RST 4
#endif
// Đèn nền, bật ở mức cao.
#ifndef LCD_BL
#define LCD_BL -1
#endif

class Display : public lgfx::LGFX_Device {
  lgfx::LCD_PANEL panel;
  lgfx::Bus_SPI bus;
 public:
  Display() {
    auto b = bus.config();
    b.spi_host = VSPI_HOST;
    b.freq_write = LCD_HZ;
    b.pin_sclk = LCD_SCLK;
    b.pin_mosi = LCD_MOSI;
    b.pin_miso = -1;
    b.pin_dc = LCD_DC;
    b.dma_channel = 1;
    bus.config(b);
    panel.setBus(&bus);
    auto p = panel.config();
    p.pin_cs = LCD_CS;
    p.pin_rst = LCD_RST;
    p.panel_width = LCD_W;
    p.panel_height = LCD_H;
    p.memory_width = LCD_MEM_W;
    p.memory_height = LCD_MEM_H;
    p.offset_x = LCD_X;
    p.offset_y = LCD_Y;
    p.offset_rotation = LCD_ROTATION;
    p.readable = false;
    p.invert = LCD_INVERT;
    p.rgb_order = LCD_RGB;
    panel.config(p);
    setPanel(&panel);
  }
};
