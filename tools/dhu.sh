#!/bin/bash
# Chạy Desktop Head Unit không giao diện; đọc lệnh từ FIFO /tmp/dhu.in, log /tmp/dhu.log
B=${ESP_AUTO_HOME:-$HOME/.local/share/esp-auto}; A="${ADB:-$B/android-sdk/platform-tools/adb}"
S=${PHONE:-$($A devices | awk '$2=="device"{print $1;exit}')}
$A -s "$S" forward tcp:5277 tcp:5277 || exit 1
rm -f /tmp/dhu.in; mkfifo /tmp/dhu.in
cd "$B/android-sdk/dhu" || exit 1
LD_LIBRARY_PATH=$B/debs/root/usr/lib/x86_64-linux-gnu:. exec ./desktop-head-unit --headless --adb=localhost:5277 <> /tmp/dhu.in > /tmp/dhu.log 2>&1
