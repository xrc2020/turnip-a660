# Wi-Fi Printer

Android app that finds your printer and prints photos, PDFs and typed text to it, with no printer brand app needed.

- **Find printers** on your Wi-Fi (Bonjour/mDNS) or over **Wi-Fi Direct** (`DIRECT-xx-EPSON-…` networks and P2P printers).
- **Built-in driver**: asks the printer what it understands, then sends PDF, PWG raster or JPEG (IPP / IPP Everywhere), or raw port 9100.
- **Driver profiles**: pick a built-in one (Epson standard 360 dpi, Epson photo 720 dpi, JPEG, PDF, Basic), or **import your own** `.json` file.
- **Ink levels** and printer status.
- **Share → Wi-Fi Printer** from Gallery/Files, and shows up in Android's **Print** menu (turn it on in Settings → Printing).

## Driver file (.json)
```json
{
  "name": "My Epson (photo 720dpi)",
  "protocol": "ipp",
  "format": "pwg",
  "dpi": 720,
  "quality": "high",
  "margins_mm": 3,
  "media_type": "photographic-glossy",
  "send_options": true
}
```
- `protocol`: `ipp` or `raw` (raw = port 9100, optional `port`)
- `format`: `auto`, `pdf`, `pwg`, `jpeg`
- `quality`: `draft`, `normal`, `high`
- optional `path` (e.g. `/ipp/print`) and `port` for IPP
- A file may also contain a list `[ {...}, {...} ]`.
