#!/bin/bash
# Đo độ ổn định khi tắt màn hình điện thoại. $1 = số phút
A="${ADB:-adb} ${PHONE:+-s $PHONE}"  # PHONE=IP:cổng nếu có nhiều thiết bị
bat(){ $A shell dumpsys battery | grep -E '^ *(level|temperature|AC powered|USB powered)' | tr -s ' \n' ' '; }
$A shell am start -n espauto.hud/espauto.app.MainActivity --ez start true --ez demo false --ez arrow true >/dev/null
sleep 2; $A shell input keyevent 223; echo "bat dau $(date +%T) pin: $(bat)"; T=$($A shell date '+%m-%d_%H:%M:%S.000' | tr _ ' ')
for i in $(seq $1); do sleep 60
  $A shell dumpsys display > /tmp/d.txt
  echo "$(date +%T) $(grep -oE 'Display 0 \[.*state=[A-Z]+' /tmp/d.txt | grep -oE 'state=[A-Z]+' | head -1) $($A logcat -d -t 400 -s ESPHUD:V | tail -1 | cut -c1-150)"
done
echo "pin: $(bat)"; echo "--- su kien khac thong ke:"; $A logcat -d -v time -T "$T" -s ESPHUD:V AndroidRuntime:E | grep -E 'ESPHUD|espauto' | grep -v 'hình/giây' | tail -15
echo "--- fps thap nhat/cao nhat:"; $A logcat -d -T "$T" -s ESPHUD:V | grep -oE '[0-9]+,[0-9] hình' | sort -n | sed -n '1p;$p'
