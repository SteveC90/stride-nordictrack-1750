# Stage 0 Part B — board probe results (2026-11-12)

Ran `stride-usbprobe.apk` (read-only) against the **Gen 5** console's motor board with
the **safety key pulled** (motor physically cut). Probe claimed the HID interface,
read the USB + HID descriptors, listened on the IN endpoint, sent **nothing**. Then
uninstalled. Console rebooted to restore iFit.

## Verdict: GREEN — board is byte-for-byte STRIDE's FitPro HID transport.

Transport-layer compatibility is now **CONFIRMED** (previously only "very likely" from
the `/sys` enumeration). Gen5-vs-Gen6 transport doubt eliminated.

## Raw USB descriptors (59 bytes)
```
0000  12 01 00 02 00 00 00 08 3C 21 02 00 00 01 01 06
0010  00 01 09 02 29 00 01 01 04 80 0A 09 04 00 00 02
0020  03 00 00 09 09 21 11 01 00 01 22 26 00 07 05 81
0030  03 40 00 01 07 05 02 03 40 00 01
```
Decoded:
- **Device**: bcdUSB 2.00, class 0 (per-interface), bMaxPacketSize0 8, **idVendor 0x213C,
  idProduct 0x0002**, 1 configuration. (mfr/prod strings = "ICON Fitness" / "ICON Generic HID")
- **Config**: 1 interface, bus-powered, bMaxPower 20 mA.
- **Interface 0**: **class 0x03 (HID)**, subclass 0, protocol 0 (no boot protocol), 2 endpoints.
- **HID descriptor**: bcdHID 1.11, 1 report descriptor, type 0x22, length 0x0026 = **38 bytes**.
- **EP 0x81 IN**: interrupt, wMaxPacketSize **64**, bInterval 1.
- **EP 0x02 OUT**: interrupt, wMaxPacketSize **64**, bInterval 1.

## HID report descriptor (38 bytes)
```
0000  06 00 FF 09 01 A1 01 19 01 29 08 15 00 26 FF 00
0010  75 08 95 40 91 02 19 01 29 08 15 00 26 FF 00 75
0020  08 95 40 81 02 C0
```
Decoded:
- **USAGE_PAGE 0xFF00** (vendor-defined) — the FitPro marker.
- USAGE 1, COLLECTION (Application).
- OUTPUT report: usages 1..8, logical 0..255, REPORT_SIZE 8, REPORT_COUNT **64** → 64-byte
  host→board report on EP 0x02.
- INPUT report: same shape, REPORT_COUNT **64** → 64-byte board→host report on EP 0x81.
- END_COLLECTION. **No report IDs.**

This is exactly the raw 64-byte vendor HID pipe `FITPRO_PROTOCOL.md` specifies.

## Runtime observations
- `permission GRANTED`, `claimed if=0` — the app took the interface with
  `claimInterface(force=true)`, detaching iFit's `com.ifit.rivendell`. So a normal Android
  app (no root) can own this board once iFit is stopped. Confirmed.
- `no data after 5s — device may be silent until polled` — **expected & reassuring**: FitPro
  is request/response. A read-only probe sends no poll frame, so the board stays silent. Not a
  failure; it's the correct read-only outcome. (STRIDE will poll via ReadWriteData cmd=2.)
- GlassOS gotcha: system log level is capped at **Error** (`getprop log.tag` = `E`), so the
  probe's `Log.i` descriptor dumps were invisible until we set `log.tag.StrideProbe VERBOSE`.
  Remember this for any future on-device logging.

## Still unknown (validated later, in Stage 1, never by hand)
Application-layer protocol specifics on THIS board: treadmill device id (Gen6 = 0x04),
SPEED/GRADE command ids, and the board's speed/incline limit values. These only come back
from actually polling, which STRIDE does carefully. **NEVER hand-craft frames; NEVER send
Update(9)/EnterBootloader(56) — `02 04 09 0F` bricks the brainboard.**

## Cleanup done
- `stride-usbprobe.apk` **uninstalled** (it auto-claims the board on every USB attach +
  `force=true`, so it must never be left installed).
- Console **rebooted** to restore iFit / rivendell / the Treadmill Home overlay. Safety key
  reinserted by user afterward.
