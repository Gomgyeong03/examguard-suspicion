"""실제 BLE 광고를 읽어 Java 시연 서버(DemoServer)로 보낸다. 실행: python ble_scan.py  (필요: pip install bleak)

Java 기본 기능에는 BLE가 없어 이 부분만 Python이다. 주변 기기 정보는 저장하지 않고 이 컴퓨터의 서버에만 보낸다.
"""
import asyncio
import json
import sys
import threading
import time
import urllib.request

from bleak import BleakScanner

SERVER = "http://127.0.0.1:8787/ble"
KEEP_SEC = 10
seen = {}  # address -> dict
lock = threading.Lock()
scan_error = None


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


def send_forever():
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))  # 로컬 요청은 프록시를 거치지 않는다
    connected = None
    while True:
        try:
            body = json.dumps(snapshot()).encode()
            opener.open(urllib.request.Request(SERVER, body, {"Content-Type": "application/json"}), timeout=3).close()
            ok = True
        except OSError:
            ok = False
        if ok != connected:
            print("서버에 전송 중" if ok else "서버를 기다리는 중 (DemoServer를 켜세요)", flush=True)
            connected = ok
        time.sleep(1)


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
    print("self-check OK")


if __name__ == "__main__":
    if "--check" in sys.argv:
        self_check()
        sys.exit()
    threading.Thread(target=send_forever, daemon=True).start()
    try:
        asyncio.run(scan())
    except KeyboardInterrupt:
        pass
