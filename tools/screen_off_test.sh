#!/bin/bash
# Tắt màn hình điện thoại rồi chụp hình đầu xe theo chu kỳ. $1 = số lần chụp, $2 = giãn cách (giây)
A="${ADB:-adb} ${PHONE:+-s $PHONE}"  # PHONE=IP:cổng nếu có nhiều thiết bị
c(){ timeout 2 bash -c "echo '$1' > /tmp/dhu.in" || echo "DHU khong nhan lenh"; }
st(){ $A shell dumpsys display > /tmp/d.txt; $A shell dumpsys window > /tmp/w.txt
  echo "man_hinh:$(grep -oE 'Display 0 \[.*state=[A-Z]+' /tmp/d.txt | grep -oE 'state=[A-Z]+' | head -1) $(grep -m1 -oE 'isKeyguardShowing=[a-z]+' /tmp/w.txt)"; }
mkdir -p /tmp/shots; rm -f /tmp/shots/*
c "screenshot /tmp/shots/00_truoc.png"; sleep 1; echo "truoc: $(st)"
$A shell input keyevent 223; sleep 4
for i in $(seq -w 1 $1); do
  c "screenshot /tmp/shots/$i.png"; sleep 1; echo "$(date +%T) #$i $(st) $(md5sum < /tmp/shots/$i.png | cut -c1-8)"
  [ $((10#$i % 2)) = 1 ] && c "tap 450 440" || c "tap 298 440"
  sleep $2
done
