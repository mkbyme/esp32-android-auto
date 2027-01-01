# esp32-android-auto: màn hình ESP32 cho Android Auto

Hiện bản đồ và chỉ dẫn Google Maps từ Android Auto lên màn hình ESP32 (mặc định là màn tròn 1.28") qua Bluetooth, kể cả khi điện thoại tắt màn hình. Không cần root.

ESP32 không đủ RAM để tự giải mã video Android Auto (800x480). Điện thoại tự đóng vai đầu xe rồi gửi ảnh nhỏ sang ESP32:

```
Google Maps -> Android Auto -> Headunit Server (127.0.0.1:5277) -> app ESP HUD
            -> ảnh JPEG đúng cỡ màn -> Bluetooth SPP -> ESP32 -> màn hình
```

Hoặc, không cần Android Auto (thử nghiệm):

```
Google Maps trên màn hình ảo -> app ESP HUD -> ảnh JPEG -> Bluetooth SPP -> ESP32
```

## Tính năng

- **Bản đồ (ô tô)**: bản đồ Google Maps kèm dải chỉ dẫn.
- **Mũi tên lớn (xe máy)**: mũi tên, khoảng cách, tên đường, giờ đến và tốc độ hiện tại (GPS của điện thoại). Chu kỳ làm mới 0,5 / 1 / 2 / 5 giây, mặc định 1 giây.
- **Google Maps trên màn hình ảo (thử nghiệm)**: nguồn hình thay cho Android Auto, xem [bên dưới](#nguồn-màn-hình-ảo-thử-nghiệm).
- Chọn được [cỡ màn hình](#chọn-cỡ-màn-hình): các cỡ thường gặp của ESP32 hoặc tự nhập, tròn hoặc chữ nhật, dọc hoặc ngang.
- Giờ hiện tại ở trên cùng khi đang dẫn đường (nguồn Android Auto).
- Giờ và ngày trên màn chờ và màn mất kết nối.
- Chỉnh được chất lượng ảnh JPEG (30-95, mặc định 72): cao thì nét hơn nhưng ảnh nặng hơn.
- Báo khi có [bản phát hành mới](https://github.com/mkbyme/esp32-android-auto/releases/latest) lúc mở app; chạm vào để mở trang GitHub và tải. Kiểm tra lại bất cứ lúc nào ở cuối phần cài đặt.
- Tự nối lại Bluetooth. Tiếng chỉ đường vẫn phát ở điện thoại.

## Tình trạng

Đây là dự án cá nhân, mới thử trên một máy: OPPO Find X9 Pro, Android 17, Android Auto 18.2. App đặt mức tối thiểu là Android 10, nhưng chưa thử trên máy khác.

| Đã đo | |
|---|---|
| Tốc độ tối đa | khoảng 12 hình/giây, 90 kB/s |
| Tốc độ đặt trong app | khoảng 8 hình/giây (để bớt nóng và tốn pin) |

Chưa kiểm tra: đi đường thực tế, tốc độ khi đang chạy xe, mức tốn pin trên chuyến dài.

Android Auto chỉ hiện bản đồ dẫn đường cho tuyến ô tô. Với tuyến xe máy, bản đồ bị che bởi thông báo "hãy chuyển sang đường lái xe", nên hãy dùng chế độ mũi tên lớn.

## Nguồn màn hình ảo (thử nghiệm)

Google Maps chạy trên một màn hình ảo riêng, nên điện thoại vẫn dùng được việc khác. App tự nối vào **Gỡ lỗi qua Wi-Fi** của chính điện thoại để khởi động một tiến trình có quyền `shell`, không cần root hay máy tính. Cần Android 11 trở lên.

| | Android Auto | Màn hình ảo |
|---|---|---|
| Cần bật trước | Headunit Server | Gỡ lỗi USB (để nguyên); máy có Wi-Fi một lần sau mỗi lần khởi động máy hoặc cập nhật app |
| Bản đồ cho tuyến xe máy | Không | Có |
| Mũi tên lớn, tốc độ GPS | Có | Không, chỉ có hình của Google Maps |
| Tắt màn hình điện thoại | Được, máy ngủ bình thường | Phủ đen, hoặc tắt tấm nền bằng nút nguồn (Android 15); máy không ngủ nên tốn pin hơn |

Cách dùng:

1. Lần đầu: nối Wi-Fi, bật **Gỡ lỗi USB** và **Gỡ lỗi qua Wi-Fi** trong Tùy chọn nhà phát triển. Khi Android hỏi về mạng Wi-Fi, chọn *Luôn cho phép trên mạng này*. Trong ESP HUD, ở mục **Nguồn hình** chọn **Màn hình ảo**, rồi mở cài đặt (nút bánh răng) và chạm **Ghép nối gỡ lỗi Wi-Fi**. Mở *Ghép nối thiết bị bằng mã* trong Cài đặt, kéo thông báo của ESP HUD xuống và nhập mã ngay tại đó (rời màn hình Cài đặt là mã hết hiệu lực).
2. Sau mỗi lần khởi động máy: chỉ cần máy nối Wi-Fi ở nhà, app tự bật Gỡ lỗi qua Wi-Fi, khởi động màn hình ảo rồi tắt đi. Khi app báo **Sẵn sàng, dùng được không cần Wi-Fi** là có thể ra xe và bấm **Bắt đầu**. Wi-Fi không cần có internet. Nếu app không tự bật được thì nối Wi-Fi, bật Gỡ lỗi qua Wi-Fi rồi mở app.
3. Gõ điểm đến vào ô **Tìm địa điểm**; Google Maps hiện gợi ý ngay khi gõ. Sau đó chạm vào gợi ý hiện trên ảnh xem trước, hoặc bấm *Xe máy* / *Ô tô* để dẫn đường ngay. Chạm lên ảnh xem trước để điều khiển Google Maps; riêng ô tìm kiếm của Google Maps trên ảnh thì không gõ được vì bàn phím không hiện cho màn hình ảo.
4. Giảm sáng điện thoại theo một trong hai cách, bản đồ vẫn chạy:
   - **Làm tối** (trong app) hoặc **Làm tối màn hình** (trong thông báo): phủ đen và chặn chạm, không khóa máy. Chạm đúp để sáng lại.
   - Nút nguồn (Android 15 trở lên): khóa máy và tắt tấm nền, hợp khi bỏ túi. Bấm lần nữa để sáng lại.

**Khung bản đồ** trong cài đặt (chỉ có khi dùng màn tròn) chọn giữa *Vừa màn tròn* (thấy đủ bảng chỉ dẫn) và *Tràn màn tròn* (bản đồ lớn hơn, góc bị màn tròn cắt).

Lưu ý:

- Android Auto phải đang ngắt. Khi nó nối, Google Maps chỉ hiện danh sách bước rẽ thay cho bản đồ.
- Mở Google Maps từ màn hình chính sẽ kéo nó khỏi màn hình ảo. Chạm **Đưa Maps lên** để đưa về.
- Phải để **Gỡ lỗi USB** bật. Nếu tắt, Android dừng luôn tiến trình màn hình ảo khi mất Wi-Fi.
- Khởi động lại máy ở nơi không có Wi-Fi thì chưa dùng được màn hình ảo; nối tạm vào điểm phát của máy khác, hoặc dùng nguồn Android Auto.
- App tự cấp cho mình quyền `WRITE_SECURE_SETTINGS` qua kết nối adb, chỉ để bật và tắt Gỡ lỗi qua Wi-Fi.
- ESP HUD giữ một khóa adb trong thư mục riêng của app, tức là có quyền khá mạnh trên điện thoại. Thu hồi ở *Thu hồi quyền truy cập vào công cụ gỡ lỗi adb*.
- Cách này dùng API ẩn của Android nên có thể hỏng sau khi cập nhật hệ thống.

## Phần cứng

- ESP32 đời đầu có Bluetooth Classic, flash 4 MB, không cần PSRAM (đã thử ESP32-D0WD-V3). ESP32-S3, C3 và C6 không dùng được vì chỉ có BLE.
- Màn SPI. Mặc định là màn tròn GC9A01 240x240, nối như sau:

| SCLK | MOSI | CS | DC | RST |
|---|---|---|---|---|
| 18 | 23 | 5 | 25 | 4 |

Màn khác hoặc chân khác: xem [Chọn cỡ màn hình](#chọn-cỡ-màn-hình).

## Chọn cỡ màn hình

Cần làm cả hai bước: firmware đúng với màn, và app chọn đúng cỡ.

**1. Firmware.** Mỗi màn dưới đây có file build sẵn `esp-hud-firmware-<env>-vX.Y.Z.bin` ở trang [Releases](https://github.com/mkbyme/esp32-android-auto/releases) (từ v1.5.1; cách nạp ở [Dùng bản build sẵn](#dùng-bản-build-sẵn)). Riêng env `esp32` có tên file là `gc9a01-240x240`.

| Màn | Env |
|---|---|
| 1.28" tròn 240x240, GC9A01 | `esp32` (mặc định) |
| 1.3" / 1.54" 240x240, ST7789 | `st7789-240x240` |
| 1.69" 240x280, ST7789 | `st7789-240x280` |
| 1.9" 170x320, ST7789 | `st7789-170x320` |
| 2.0" - 2.8" 240x320, ST7789 | `st7789-240x320` |
| 2.0" - 2.8" 240x320, ILI9341 | `ili9341-240x320` |
| 1.44" 128x128, ST7735 | `st7735-128x128` |
| 1.8" 128x160, ST7735 | `st7735-128x160` |
| 3.5" 320x480, ST7796 | `st7796-320x480` |
| 3.5" 320x480, ILI9488 | `ili9488-320x480` |
| Board TTGO / LilyGO T-Display (ESP32 đời đầu) | `ttgo-t-display` |
| Board "Cheap Yellow Display" ESP32-2432S028, bản ILI9341 | `cyd-2432s028` |

Muốn đổi chân hoặc chỉnh màu thì tự build với env tương ứng trong [platformio.ini](firmware/platformio.ini):

```
.venv/bin/pio run -d firmware -e st7789-240x320 -t upload --upload-port /dev/ttyUSB1
```

Màn rời dùng chân như bảng ở mục Phần cứng. Đổi chân, độ lệch hoặc màu bằng cách thêm macro vào `build_src_flags`; danh sách macro ở đầu [board.h](firmware/src/board.h).

**2. App.** Dừng app, mở cài đặt (nút bánh răng), chọn cỡ ở **Màn hình ESP32**. Không có cỡ cần dùng thì chọn *Tùy chỉnh…* rồi nhập rộng, cao (80 đến 480 pixel) và hình dạng. Màn không vuông có thêm nút *Dọc* / *Ngang*; ESP32 tự xoay theo, không cần nạp lại.

Lưu ý:

- Mới thử trên phần cứng thật với GC9A01. Các env khác chỉ mới build được, nên có thể phải chỉnh `LCD_INVERT`, `LCD_RGB`, `LCD_X`, `LCD_Y` hoặc `LCD_ROTATION`.
- Mỗi ảnh tối đa 24 kB. Màn lớn như 480x320 sẽ có ít hình/giây hơn và app tự hạ chất lượng JPEG khi ảnh quá nặng.
- Chữ rất nhỏ trên màn 128 pixel.

## Cài đặt

### Dùng bản build sẵn

Tải file ở trang [Releases](https://github.com/mkbyme/esp32-android-auto/releases), rồi làm tiếp từ [bước 3](#3-điện-thoại-một-lần):

- `esp-hud-vX.Y.Z.apk`: cài lên điện thoại. Bản tự build (debug) có mã ứng dụng riêng nên cài song song được; chỉ chạy một bản mỗi lúc.
- `esp-hud-firmware-<màn>-vX.Y.Z.bin`: chọn file đúng với [màn đang dùng](#chọn-cỡ-màn-hình), màn tròn mặc định là `gc9a01-240x240`. Nạp vào ESP32 từ địa chỉ 0. Nạp cách này xóa thông tin ghép nối trên ESP32, nên có thể phải ghép nối lại.

```
pip install esptool
esptool --port /dev/ttyUSB1 --baud 921600 write-flash 0 esp-hud-firmware-gc9a01-240x240-vX.Y.Z.bin
```

### Tự build

Lệnh dưới đây dành cho Linux, chạy từ thư mục gốc của repo.

#### 1. Firmware

```
python3 -m venv .venv
.venv/bin/pip install platformio esptool
```

Xem đúng cổng của ESP32 (`ls -l /dev/serial/by-id/`) và thay `/dev/ttyUSB1` trong các lệnh dưới. Nếu board đang có firmware muốn giữ, sao lưu trước:

```
mkdir -p backup
.venv/bin/esptool --port /dev/ttyUSB1 --baud 921600 read-flash 0 0x400000 backup/flash-goc-4MB.bin
```

Nạp firmware:

```
.venv/bin/pio run -d firmware -t upload --upload-port /dev/ttyUSB1
```

Nếu báo không có quyền mở cổng: `sudo setfacl -m u:$USER:rw /dev/ttyUSB1`.

#### 2. App Android

Cần JDK 17 trở lên (đã thử 21) và Android SDK có `platforms;android-36`.

```
export ANDROID_HOME=/đường/dẫn/android-sdk
cd android
sh gradlew :core:test :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### 3. Điện thoại (một lần)

1. Cài đặt Bluetooth: ghép nối với **ESP HUD**.
2. Cài đặt Android Auto: chạm **Version** 10 lần để mở cài đặt nhà phát triển.
3. Mở app ESP HUD, cho phép quyền **Thiết bị ở gần** và **Vị trí** (chính xác, để đo tốc độ), rồi mở cài đặt (nút bánh răng) và chọn **Chạy nền không giới hạn pin**.

## Mỗi lần đi

1. Android Auto → ⋮ → **Start head unit server** (nếu chưa chạy).
2. App ESP HUD → **Bắt đầu**, chọn *Bản đồ* hoặc *Mũi tên lớn* ở mục **Chế độ**.
3. Bật dẫn đường trong Google Maps, rồi tắt màn hình điện thoại.

Đặt chế độ trước khi chạy xe, không thao tác điện thoại khi đang lái.

## Xử lý lỗi

| Hiện tượng | Cách xử lý |
|---|---|
| "Hãy bật Headunit Server" | Start head unit server trong Android Auto |
| "Headunit Server bị kẹt" | Stop rồi Start lại head unit server |
| Tốc độ hiện "--" | Chưa cấp quyền Vị trí chính xác, GPS đang tắt, hoặc chưa bắt được vệ tinh (trong nhà) |
| Đồng hồ hiện "--:--" | ESP32 vừa cấp nguồn, chưa nhận giờ từ điện thoại; nối app một lần là có |
| Hình chỉ nằm một phần màn, hoặc bị cắt | Cỡ màn chọn trong app không khớp với firmware |
| "Mất kết nối" trên màn ESP32 | App đã dừng hoặc ngoài tầm Bluetooth; app tự nối lại nếu đang chạy |
| Hết chạy sau khi cập nhật Android Auto | Google có thể đã đổi giao thức. Nên tắt tự cập nhật Android Auto khi đang chạy ổn |
| "Hãy nối Wi-Fi một lần" hoặc "Hãy nối Wi-Fi và bật Gỡ lỗi qua Wi-Fi" | Tiến trình màn hình ảo chưa chạy, thường do vừa khởi động lại máy hoặc cập nhật app |
| Màn tròn hiện danh sách bước rẽ thay cho bản đồ | Android Auto đang nối; ngắt nó hoặc Stop head unit server |

Không dò cổng 5277 bằng công cụ khác: kết nối mà không bắt tay có thể làm Headunit Server kẹt tới khi tắt bật lại.

## Cấu trúc và kiểm tra

| Thư mục | Nội dung |
|---|---|
| `firmware/` | Firmware ESP32 (PlatformIO, Arduino, LovyanGFX) |
| `android/core/` | Giao thức Android Auto và gói tin Bluetooth, chạy được trên máy tính |
| `android/app/` | App ESP HUD |
| `tools/` | Script thử nghiệm qua adb |

Thử bộ đọc gói tin và cỡ ảnh của firmware:

```
g++ -std=c++17 -Ifirmware/src firmware/test/test_packet.cpp -o /tmp/t && /tmp/t
g++ -std=c++17 -Ifirmware/src firmware/test/test_jpeg_size.cpp -o /tmp/j && /tmp/j
```

Đo độ ổn định 10 phút ở chế độ mũi tên, với màn hình điện thoại tắt (`PHONE` là tên thiết bị trong `adb devices`):

```
PHONE=<thiết bị> tools/soak.sh 10
```

`firmware/src/screens.h` được sinh bởi `firmware/tools/make_screens.py` (cần Pillow và font DejaVu); chỉ chạy lại khi muốn sửa chữ trên màn chờ.

## Phát hành

GitHub Actions ([release.yml](.github/workflows/release.yml)) build APK và firmware rồi tạo bản release khi có tag mới:

```
git tag v1.0.1 && git push origin v1.0.1
```

APK được ký bằng khóa trong hai secret `KEYSTORE_BASE64` và `KEYSTORE_PASSWORD` (alias `esphud`). Giữ nguyên khóa này để cài đè được bản cũ.

## Khôi phục firmware cũ

Dùng bản sao lưu bạn đã tạo ở bước cài đặt:

```
.venv/bin/esptool --port /dev/ttyUSB1 --baud 921600 write-flash 0 backup/flash-goc-4MB.bin
```

## Giấy phép

Mã nguồn trong repo này theo giấy phép Apache-2.0 ([LICENSE](LICENSE)), trừ thư mục `android/` theo AGPL-3.0 ([android/LICENSE](android/LICENSE)).

App dùng định nghĩa giao thức và chứng chỉ đầu xe từ [Open Headunit](https://github.com/andreknieriem/open-headunit), theo giấy phép AGPL-3.0 ([android/LICENSE](android/LICENSE)). Ai phát hành APK phải kèm mã nguồn.

`aa_key.pem` trong `android/core` là khóa đầu xe đã công khai sẵn trong Open Headunit, không phải khóa cá nhân. App cần nó để bắt tay với Android Auto.

Dự án không liên quan tới Google. Android Auto và Google Maps là nhãn hiệu của Google LLC.
