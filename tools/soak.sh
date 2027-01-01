#!/bin/bash
# Đo độ ổn định khi tắt màn hình điện thoại. $1 = số phút
A="${ADB:-adb} ${PHONE:+-s $PHONE}"  # PHONE=IP:cổng nếu có nhiều thiết bị
bat(){ $A shell dumpsys battery | grep -E '^ *(level|temperature|AC powered|USB powered)' | tr -s ' \n' ' '; }
$A shell am start -n espauto.hud/espauto.app.MainActivity --ez start true --ez demo false --ez arrow true >/dev/null
sleep 2; $A shell input keyevent 223; echo "bat dau $(date +%T) pin: $(bat)"
# Ghi log liên tục về máy tính: bộ đệm log của điện thoại chỉ giữ được khoảng nửa phút.
L=$(mktemp); $A logcat -v time -T 1 -s ESPHUD:V AndroidRuntime:E > "$L" & LP=$!; trap 'kill $LP 2>/dev/null' EXIT
for i in $(seq $1); do sleep 60
  echo "$(date +%T) $($A shell dumpsys display | grep -oE 'Display 0 \[.*state=[A-Z]+' | grep -oE 'state=[A-Z]+' | head -1) $(grep 'hình/giây' "$L" | tail -1 | cut -c1-120)"
done
kill -0 $LP 2>/dev/null || echo "CANH BAO: mat luong log giua chung"
echo "pin: $(bat)"; echo "log: $L"
echo "--- su kien khac thong ke:"; grep -E 'ESPHUD|espauto' "$L" | grep -v 'hình/giây' | tail -15
python3 - "$L" <<'P'
import re, sys
r = [(int(m[1])*3600+int(m[2])*60+int(m[3]), float(m[4].replace(',', '.')), int(m[5])) for l in open(sys.argv[1], errors='replace')
     if (m := re.search(r' (\d\d):(\d\d):(\d\d)\.\d+ .*?(\d+,\d) hình/giây.*lỗi (\d+)', l))]
if len(r) < 2: sys.exit("KHONG DU LOG")
f = [x[1] for x in r]
print(f"dong: {len(r)}, dai {(r[-1][0]-r[0][0])%86400} s, khoang trong lon nhat {max((b[0]-a[0])%86400 for a, b in zip(r, r[1:]))} s")
print(f"hinh/giay thap nhat {min(f)}, cao nhat {max(f)}; loi lon nhat {max(x[2] for x in r)}")
P
