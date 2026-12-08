"""시연 페이지 서버 + 실제 BLE 광고 스캔. 실행: python ble_scan.py  (필요: pip install bleak)

주변 기기 정보는 메모리에만 두고 저장하지 않으며, 127.0.0.1에서만 접속할 수 있다.
"""
import asyncio
import functools
import json
import math
import sys
import threading
import time
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from bleak import BleakScanner

PORT = 8787
KEEP_SEC = 10
seen = {}  # address -> dict
lock = threading.Lock()
scan_error = None
LIVE_KEEP_SEC = 90  # 백그라운드 탭은 전송이 1분까지 늦어질 수 있다
live = None  # (수신 시각, 웹캠 시연 페이지가 보낸 좌석 점수)
DASHBOARD = Path(__file__).parent.parent / "results" / "supervisor_dashboard.html"


def set_live(data):
    global live
    seat, total = data["seat"], data["total"]
    if not (type(seat) is int and 0 <= seat < 300 and math.isfinite(total)):
        raise ValueError("bad seat/total")
    live = (time.monotonic(), data)


def get_live():
    if not live or time.monotonic() - live[0] > LIVE_KEEP_SEC:
        return {"live": None}
    return {"live": live[1], "age": round(time.monotonic() - live[0])}


def on_adv(device, adv):
    with lock:
        old = seen.get(device.address, {})
        seen[device.address] = {
            "id": device.address,
            # 이름은 scan response에만 실리는 경우가 있어 한 번 본 이름은 유지한다
            "name": adv.local_name or old.get("name"),
            "companies": [f"0x{c:04X}" for c in adv.manufacturer_data],
            "rssi": adv.rssi,
            "t": time.monotonic(),
        }


def snapshot():
    now = time.monotonic()
    with lock:
        for k in [k for k, d in seen.items() if now - d["t"] > KEEP_SEC]:
            del seen[k]
        devices = [{**d, "age": round(now - d["t"], 1)} for d in seen.values()]
    for d in devices:
        del d["t"]
    return {"error": scan_error, "devices": sorted(devices, key=lambda d: -d["rssi"])}


class Handler(SimpleHTTPRequestHandler):
    def local_host(self):
        # DNS rebinding으로 다른 사이트가 접근하지 못하게 Host를 확인한다
        return self.headers.get("Host") in (f"localhost:{PORT}", f"127.0.0.1:{PORT}")

    def do_GET(self):
        if not self.local_host():
            return self.send_error(403)
        if self.path == "/ble":
            return self.reply(json.dumps(snapshot()).encode(), "application/json")
        if self.path == "/live":
            return self.reply(json.dumps(get_live()).encode(), "application/json")
        if self.path == "/dashboard" and DASHBOARD.is_file():
            return self.reply(DASHBOARD.read_bytes(), "text/html; charset=utf-8")
        return super().do_GET()

    def do_POST(self):
        # JSON 타입을 요구하면 다른 사이트의 요청은 preflight에서 막힌다
        if not self.local_host() or self.headers.get("Content-Type") != "application/json":
            return self.send_error(403)
        if self.path != "/live":
            return self.send_error(404)
        try:
            size = int(self.headers["Content-Length"])
            if not 0 < size <= 20000:
                raise ValueError("size")
            set_live(json.loads(self.rfile.read(size)))
        except (KeyError, TypeError, ValueError):
            return self.send_error(400)
        self.reply(b"{}", "application/json")

    def reply(self, body, content_type):
        self.send_response(200)
        self.send_header("Content-Type", content_type)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass


async def scan():
    global scan_error
    while True:
        try:
            async with BleakScanner(on_adv):
                scan_error = None
                await asyncio.Event().wait()
        except Exception as e:  # 블루투스가 꺼져 있으면 켜질 때까지 다시 시도
            scan_error = str(e)
            print("BLE 스캔 오류:", e, flush=True)
            await asyncio.sleep(5)


def self_check():
    class D:
        address = "AA"

    class A:
        local_name, manufacturer_data, rssi = "x", {0x4C: b""}, -50

    on_adv(D, A)
    A.local_name = None
    on_adv(D, A)
    d = snapshot()["devices"][0]
    assert d["name"] == "x" and d["companies"] == ["0x004C"] and "t" not in d
    seen["AA"]["t"] -= KEEP_SEC + 1
    assert snapshot()["devices"] == []
    set_live({"seat": 4, "total": 1.5})
    assert get_live()["live"]["seat"] == 4
    for bad in ({"seat": 300, "total": 0}, {"seat": "4", "total": 0}, {"seat": 1, "total": float("nan")}):
        try:
            set_live(bad)
            raise AssertionError(bad)
        except ValueError:
            pass
    print("self-check OK")


if __name__ == "__main__":
    if "--check" in sys.argv:
        self_check()
        sys.exit()
    handler = functools.partial(Handler, directory=str(Path(__file__).parent))
    server = ThreadingHTTPServer(("127.0.0.1", PORT), handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    print(f"http://localhost:{PORT}/  (Ctrl+C로 종료)", flush=True)
    try:
        asyncio.run(scan())
    except KeyboardInterrupt:
        pass
