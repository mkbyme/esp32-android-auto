"""Gửi version request tới Android Auto Headunit Server, in câu trả lời."""
import socket, struct, sys, time
host = sys.argv[1]; port = int(sys.argv[2]) if len(sys.argv) > 2 else 5277
s = socket.create_connection((host, port), 5); s.settimeout(8)
# kênh 0, cờ 3 (gói trọn, không mã hóa), độ dài 6, loại 1, phiên bản 1.1
s.sendall(struct.pack(">BBHHHH", 0, 3, 6, 1, 1, 1))
t = time.time()
try:
    d = s.recv(4096)
except socket.timeout:
    sys.exit("KHONG TRA LOI sau 8 giay")
except ConnectionError as e:
    sys.exit(f"MAT KET NOI: {e}")
if not d:
    sys.exit(f"BI DONG KET NOI sau {time.time()-t:.2f}s")
print(f"tra loi sau {time.time()-t:.2f}s:", d.hex(" "))
if len(d) >= 12:
    ch, fl, n, typ, major, minor, status = struct.unpack(">BBHHHHH", d[:12])
    print(f"kenh={ch} co={fl} loai={typ} phien_ban={major}.{minor} trang_thai={status}")
