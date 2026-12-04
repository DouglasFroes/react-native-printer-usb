# react-native-printer-usb

[![npm version](https://img.shields.io/npm/v/react-native-printer-usb.svg)](https://www.npmjs.com/package/react-native-printer-usb)
[![npm downloads](https://img.shields.io/npm/dm/react-native-printer-usb.svg)](https://www.npmjs.com/package/react-native-printer-usb)
[![platform](https://img.shields.io/badge/platform-Android-brightgreen.svg)](https://github.com/DouglasFroes/react-native-printer-usb)
[![architecture](https://img.shields.io/badge/React%20Native-New%20Architecture%20(TurboModule)-blue.svg)](https://github.com/DouglasFroes/react-native-printer-usb)
[![license](https://img.shields.io/npm/l/react-native-printer-usb.svg)](https://github.com/DouglasFroes/react-native-printer-usb/blob/main/LICENSE)

React Native TurboModule for printing on **USB thermal printers (ESC/POS)** on Android — designed for POS terminals, tablets, and smartphones connected via USB OTG or built-in USB ports.

Supports formatted text, international codepages, images (Base64 / URL / local URI with PNG transparency), HTML-to-receipt rendering, CODE128 barcodes, QR codes, raw ESC/POS commands, paper cut, beep, hardware recovery reset, persistent diagnostics logging, and an optional third-party printing engine (**DantSu**).

---

## Table of Contents

- [Platform Support](#platform-support)
- [What's New in v2.0.0](#whats-new-in-v200)
- [Installation](#installation)
  - [Android Setup](#android-setup)
  - [Gradle / JitPack Configuration](#gradle--jitpack-configuration)
- [How USB Permissions & Connections Work](#how-usb-permissions--connections-work)
  - [Automatic First-Print USB Permission (Android 7–15+)](#automatic-first-print-usb-permission-android-715)
  - [Connection Pooling & Hot-Plug](#connection-pooling--hot-plug)
  - [Supported USB Printer Classes](#supported-usb-printer-classes)
- [Usage](#usage)
  - [1. List Connected USB Devices (`getList`)](#1-list-connected-usb-devices-getlist)
  - [2. Print Text (`printText`)](#2-print-text-printtext)
  - [3. Codepages & Accented Characters (`codepages`)](#3-codepages--accented-characters-codepages)
  - [4. Printing Engines: `custom` vs `dantsu`](#4-printing-engines-custom-vs-dantsu)
  - [5. Print Images (`printImageBase64` / `printImageUri`)](#5-print-images-printimagebase64--printimageuri)
  - [6. Print HTML (`printHtml`)](#6-print-html-printhtml)
  - [7. Print Barcodes (`barCode`)](#7-print-barcodes-barcode)
  - [8. Print QR Codes (`qrCode`)](#8-print-qr-codes-qrcode)
  - [9. Send Raw ESC/POS Data (`sendRawData`) & `commands` Helpers](#9-send-raw-escpos-data-sendrawdata--commands-helpers)
  - [10. Paper Cut & Beep (`printCut`)](#10-paper-cut--beep-printcut)
  - [11. Hardware Recovery Reset (`reset`)](#11-hardware-recovery-reset-reset)
  - [12. Diagnostics & Error Logs (`getErrorLogs` / `clearErrorLogs`)](#12-diagnostics--error-logs-geterrorlogs--clearerrorlogs)
  - [Full Receipt Example](#full-receipt-example)
- [AI & MCP Integration (For Coding Agents)](#ai--mcp-integration-for-coding-agents)
- [API & TypeScript Reference](#api--typescript-reference)
- [Troubleshooting](#troubleshooting)
- [Example App](#example-app)
- [Contributing](#contributing)
- [License](#license)

---

## Platform Support

| Platform | Status | Details |
| --- | --- | --- |
| **Android** | Full support (API 24+ / Android 7–16+) | React Native New Architecture (TurboModule, RN 0.76–0.88+). Uses Android `UsbManager` host APIs. |
| **iOS** | Not supported | This library is Android-only. |

---

## What's New in v2.0.0

v2.0.0 is a major reliability and device-compatibility release:

- **Android 12–15+ USB permission compliance**: uses package-scoped explicit intents with `PendingIntent.FLAG_MUTABLE` (API 31+) and `RECEIVER_NOT_EXPORTED` (API 33+), waits for the user to approve the permission dialog (with an OEM fallback poll), prints immediately on the first attempt, and always unregisters the receiver cleanly.
- **Smart USB interface & endpoint prioritization**: prioritizes `USB_CLASS_PRINTER` (`BULK OUT`) → `USB_CLASS_CDC_DATA` / `USB_CLASS_VENDOR_SPEC` (`BULK OUT`) → any `BULK OUT`, fixing failures on composite, HID+Printer, and POS USB devices.
- **Automatic CDC-ACM & CP210x serial initialization**: sends `SET_LINE_CODING` (115200 8N1) + `SET_CONTROL_LINE_STATE` (`DTR=1`, `RTS=1`) for Virtual COM (`CDC_DATA`) printers and `IFC_ENABLE` + `SET_MHS` for Silicon Labs CP210x printers.
- **Per-device USB connection pooling & hot-plug**: reuses open USB connections across sequential calls (much faster multi-line receipts and no OTG controller thrashing), auto-closes after 5 seconds of inactivity, evicts immediately on `ACTION_USB_DEVICE_DETACHED`, and transparently reconnects if a printer was power-cycled.
- **Safe `bulkTransfer` chunking**: properly advances by `bytesTransferred` (preventing silent data loss on partial writes), aligns chunk sizes to `endpoint.maxPacketSize`, increases timeouts for slow 58mm printheads, and retries transient `0`-byte / NAK transfers.
- **Pure-Kotlin ESC/POS codepage tables**: built-in 256-byte lookup tables for all supported codepages — works identically on every Android ROM even when IBM ICU charsets (`Cp850`, `Cp860`, `Cp437`) are missing from the device.
- **Clean ESC/POS initialization**: regular print operations send only universal `ESC @` (no `DLE ENQ` real-time commands that caused garbage/resets on non-Epson models); full recovery (`DLE ENQ` + `CAN`) is reserved for `reset()`.
- **Image & HTML upgrades**: PNG transparency composited properly over white, accurate 58mm (`384px`) and 80mm (`576px`) printable dot widths, smooth `GS v 0` strip rasterization, software-layer offscreen `WebView` rendering with automatic height measurement and guaranteed `webView.destroy()`.
- **Upgraded `dantsu` engine**: now runs on the same robust pooled USB transport, defaults to `windows-1252` (codepage 16) instead of invalid UTF-8/PC437, properly formats multiline `\n` text, supports `beep`, and waits for the cutter before releasing.
- **Improved diagnostics**: `Logger` records Android version, device manufacturer/model, USB VID/PID, interface/endpoint layouts, and rotates automatically at 256 KB.

---

## Installation

```sh
npm install react-native-printer-usb
# or
yarn add react-native-printer-usb
```

### Android Setup

- **Autolinking** handles native registration automatically for modern React Native projects.
- The library manifest already declares:
  ```xml
  <uses-permission android:name="android.permission.USB_PERMISSION" />
  <uses-feature
      android:name="android.hardware.usb.host"
      android:required="false" />
  ```
  Setting `android:required="false"` ensures Google Play does not block installation on devices that do not declare USB Host support (for example, if your app also supports Bluetooth or network printers).

### Gradle / JitPack Configuration

The optional `dantsu` engine pulls `com.github.DantSu:ESCPOS-ThermalPrinter-Android:3.3.0` from **JitPack**, already declared in this library's `android/build.gradle`.

If your host app's `android/settings.gradle` enforces centralized repositories with `RepositoriesMode.FAIL_ON_PROJECT_REPOS`, add JitPack to your `dependencyResolutionManagement` block:

```groovy
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url 'https://jitpack.io' }
    }
}
```

---

## How USB Permissions & Connections Work

### Automatic First-Print USB Permission (Android 7–15+)

When you call any printing function (`printText`, `printCut`, `barCode`, `qrCode`, `printImageBase64`, `printImageUri`, `printHtml`, `sendRawData`, `reset`) for a device that does not yet have permission:

1. Android displays the system USB permission prompt to the user.
2. The background print queue waits up to **30 seconds** for the user's decision.
3. If the user taps **Allow**, the print job executes **immediately on that same call** — no retry needed.
4. If the user taps **Deny** or ignores the dialog until timeout, the promise resolves cleanly with `{ success: false, message: '...' }`.

All print operations are serialized on a dedicated single-threaded background executor (`printerExecutor`), so concurrent calls from JS never collide on the USB bus and never block the UI thread.

### Connection Pooling & Hot-Plug

Printing a full receipt often takes multiple calls (`printText` → `qrCode` → `barCode` → `printCut`). Opening and closing the USB interface on every single call slows down receipts and causes OTG controller resets on some tablets.

- **Automatic reuse**: once opened, a device's USB connection stays pooled and is reused by subsequent calls for the same `deviceId`.
- **Automatic idle release**: after **5 seconds** of inactivity, the interface is automatically released and closed.
- **Hot-plug safe**: an `ACTION_USB_DEVICE_DETACHED` listener immediately evicts and closes the pooled connection if the cable is unplugged.
- **Transparent stale recovery**: if a printer is power-cycled without triggering a detach event, the module detects the failure on the next write, discards the stale handle, opens a fresh connection, and retries automatically.
- **Manual reset**: calling `reset(productId)` explicitly invalidates the pooled handle and performs a fresh hardware recovery connection.

### Supported USB Printer Classes

The connection layer automatically detects and configures:

1. **Standard USB Printer Class** (`USB_CLASS_PRINTER`, class `7`) — Epson, Bematech, Elgin, Gertec, Daruma, Star, Control iD, Sweda, Sunmi, generic 58mm/80mm ESC/POS printers.
2. **USB CDC-ACM / Virtual COM** (`USB_CLASS_CDC_DATA` class `10` + `USB_CLASS_COMM` class `2`) — automatically claims the control interface and sends `SET_LINE_CODING` (115200 8N1) + `SET_CONTROL_LINE_STATE` (DTR/RTS).
3. **Silicon Labs CP210x** (`VID 0x10C4`, `USB_CLASS_VENDOR_SPEC`) — automatically enables UART and asserts DTR/RTS without overwriting the printer's EEPROM baud rate.
4. **Generic Vendor-Specific Bulk OUT** (`USB_CLASS_VENDOR_SPEC`, class `255`) — any ESC/POS printer exposing a standard `BULK OUT` endpoint.

---

## Usage

### 1. List Connected USB Devices (`getList`)

`getList()` is **synchronous** and returns all USB devices currently visible to Android's `UsbManager`:

```ts
import { getList, type UsbDeviceInfo } from 'react-native-printer-usb';

const devices: UsbDeviceInfo[] = getList();
/*
[
  {
    deviceName: '/dev/bus/usb/001/002',
    deviceId: 1002,
    vendorId: 1208,
    productId: 514,
    manufacturerName: 'EPSON', // optional
    productName: 'TM-T20III',  // optional
  }
]
*/
```

> **Note:** On some Android OEM ROMs, `manufacturerName` and `productName` may be `undefined` until USB permission is granted. Always identify the printer using `productId` (and optionally display `productName || deviceName`).

---

### 2. Print Text (`printText`)

```ts
import { printText, codepages } from 'react-native-printer-usb';

const result = await printText({
  text: 'Olá, mundo! Çãõé\nSegunda linha',
  productId,              // required
  align: 'center',        // 'left' | 'center' | 'right' (default: 'left')
  font: 'A',              // 'A' | 'B' | 'C' (default: 'A', custom engine only)
  size: 2,                // 1 (normal) to 8 (8x) — ESC/POS GS ! ceiling
  bold: true,             // default: false
  underline: false,       // default: false
  codepage: codepages.CP850, // recommended for accented text (overrides encoding)
  tailingLine: true,      // feeds extra blank lines at end
  beep: false,            // beeps printer buzzer (if hardware supports it)
  cut: true,              // feeds paper to blade and cuts (GS V 1)
});

if (!result.success) {
  console.error(result.message);
}
```

**Notes on `printText` behavior:**
- `size` is clamped to `1..8` on `custom` (`GS !` hardware ceiling) and `1..7` on `dantsu`.
- When both `cut: true` and `tailingLine: true` are passed, the module feeds 5 lines once before cutting (no redundant extra line feeds).
- Every optional field can safely be `undefined` or omitted.

---

### 3. Codepages & Accented Characters (`codepages`)

Different thermal printers expect different single-byte character tables. Sending raw UTF-8 to a printer configured for CP850/PC860/WPC1252 produces garbled accents (`Ã§`, `Ã£`, `Ã©`).

Pass `codepage` using the exported `codepages` object — the library sends `ESC t <n>` to select the table on the printer **and** encodes your string using built-in pure-Kotlin lookup tables (100% independent of Android's ICU charset support):

```ts
import { printText, codepages } from 'react-native-printer-usb';

await printText({
  text: 'Café, Maçã, Pão, Ação — R$ 19,90',
  productId,
  codepage: codepages.CP850,
});
```

You can also pass `encoding: 'CP850'` (or `'PC860'`, `'WPC1252'`, `'windows-1252'`, `'CP437'`, `'CP858'`, etc.), which automatically resolves to the same `ESC t` command and built-in table. When both `codepage` and `encoding` are provided, `codepage` takes priority.

If a character does not exist in the chosen codepage (for example `ã` in `PC437`), it degrades gracefully to its base ASCII character (`a`) instead of printing garbage.

| Constant | `ESC t` Value | Character Table | Typical Use |
| --- | --- | --- | --- |
| `codepages.PC437` | `0` | USA: Standard Europe | English / Basic ASCII |
| `codepages.CP850` | `2` | Multilingual (Latin 1 DOS) | **Most Brazilian / Western EU printers** |
| `codepages.PC860` | `3` | Portuguese | Brazilian / Portuguese printers |
| `codepages.PC863` | `4` | Canadian-French | French (Canada) |
| `codepages.PC865` | `5` | Nordic | Nordic languages |
| `codepages.WPC1252` | `16` | Windows-1252 | Modern Epson / Windows-compatible printers |
| `codepages.PC866` | `17` | Cyrillic #2 | Cyrillic |
| `codepages.PC852` | `18` | Latin 2 | Central/Eastern European |
| `codepages.PC858` | `19` | Multilingual + Euro (`€`) | Western Europe with Euro sign |

> **Tip for Brazilian printers (Gertec G250, Bematech MP-4200 TH, Elgin i7/i8/i9, Daruma DR800, Epson TM-T20):** start with `codepages.CP850`, `codepages.PC860`, or `codepages.WPC1252` depending on the printer's DIP switch / utility configuration.

---

### 4. Printing Engines: `custom` vs `dantsu`

Every formatted printing method (`printText`, `printCut`, `barCode`, `qrCode`, `printImageBase64`, `printImageUri`, `printHtml`) supports selecting the engine per call via `engine`:

- **`'custom'` (default)**: direct byte-level ESC/POS commands maintained in this library.
- **`'dantsu'`**: delegates formatting to [DantSu/ESCPOS-ThermalPrinter-Android](https://github.com/DantSu/ESCPOS-ThermalPrinter-Android) while still using this library's pooled USB transport, CDC-ACM init, retry logic, and logging.

```ts
import { printText, printCut, codepages } from 'react-native-printer-usb';

// Example for an 80mm printer using DantSu engine
await printText({
  text: 'Título do Cupom\nItem 1 - R$ 15,00',
  productId,
  align: 'center',
  bold: true,
  codepage: codepages.WPC1252,
  engine: 'dantsu',
  printerDpi: 203,         // default: 203
  printerWidthMm: 72,      // default: 48 (58mm roll); use 72 for 80mm roll
  printerCharsPerLine: 48, // default: 32 (58mm roll); use 48 for 80mm roll
});

await printCut(true, true, productId, 'dantsu');
```

| Feature | `custom` (default) | `dantsu` |
| --- | --- | --- |
| USB Transport | Pooled + CDC-ACM/CP210x + Retries | Pooled + CDC-ACM/CP210x + Retries |
| Text `size` range | `1..8` (`GS !`) | `1..7` (named presets `normal`..`big-6`; `8` clamped to `7`) |
| `font` (`'A' \| 'B' \| 'C'`) | Supported | Ignored |
| Pure-Kotlin codepage tables | Always (zero ICU dependency) | Uses device JVM charset; falls back to `windows-1252` (16) |
| Geometry options needed | `pageWidth` (images/HTML) | `printerDpi`, `printerWidthMm`, `printerCharsPerLine` |
| Supported methods | All | `printText`, `printCut`, `barCode`, `qrCode`, `printImage*`, `printHtml` |

> `sendRawData`, `reset`, `getErrorLogs`, and `clearErrorLogs` operate directly at the hardware/raw-byte level and do not take an `engine` parameter.

---

### 5. Print Images (`printImageBase64` / `printImageUri`)

Images are converted to monochrome using **alpha compositing over a white background** (so transparent PNGs render cleanly instead of printing as black boxes) and transmitted via ESC/POS **`GS v 0` raster strips** (up to 128 rows per block) to avoid horizontal band gaps and prevent buffer overflows on low-RAM printers.

```ts
import { printImageBase64, printImageUri } from 'react-native-printer-usb';

// From Base64 (accepts raw base64 or "data:image/png;base64,..." data URIs)
await printImageBase64({
  base64Image: 'data:image/png;base64,iVBORw0KGgo...',
  productId,
  align: 'center',
  pageWidth: 58, // 58 -> 384 dots (58mm roll), 80 -> 576 dots (80mm roll)
});

// From HTTP/HTTPS URL, file://, or Android content:// URI
await printImageUri({
  imageUri: 'https://example.com/logo.png',
  productId,
  align: 'center',
  pageWidth: 80,
});
```

**`pageWidth` dot conversion (203 DPI):**
- `pageWidth: 58` → **384 dots** (standard 48mm printable area of a 58mm roll).
- `pageWidth: 80` → **576 dots** (standard 72mm printable area of an 80mm roll).
- Custom values (e.g. `48`, `72`) → `mm * 8`, clamped to `64..576` and aligned to a multiple of 8.
- If `pageWidth` is omitted, images wider than `576px` are automatically scaled down to `576px` preserving aspect ratio (smaller images keep their original dimensions).

---

### 6. Print HTML (`printHtml`)

Renders an HTML document offscreen in a software-accelerated Android `WebView` and prints the resulting bitmap via `GS v 0` raster commands:

```ts
import { printHtml } from 'react-native-printer-usb';

await printHtml({
  html: `
    <!DOCTYPE html>
    <html>
      <body style="margin:0; padding:8px; background:#fff; color:#000; font-family:monospace;">
        <h2 style="text-align:center; margin:0 0 8px 0;">RECIBO #1042</h2>
        <div style="border-top:1px dashed #000; margin:8px 0;"></div>
        <div style="display:flex; justify-content:space-between; font-size:18px;">
          <span>Café Expresso</span>
          <b>R$ 8,00</b>
        </div>
        <div style="border-top:1px dashed #000; margin:8px 0;"></div>
        <p style="text-align:center; font-size:14px;">Obrigado pela preferência!</p>
      </body>
    </html>
  `,
  productId,
  pageWidth: 80,  // 58 for 58mm roll (384px) or 80 for 80mm roll (576px, default)
  align: 'center',
  // htmlHeight is optional: when omitted, height is measured automatically (up to 4096px)
});
```

**Tips for crisp HTML thermal receipts:**
- Always set `background: #fff; color: #000;` and avoid light gray text (threshold is luminance `< 128`).
- Use `pageWidth: 58` for 58mm printers and `pageWidth: 80` for 80mm printers.
- Leave `htmlHeight` omitted for automatic content height, or pass an explicit pixel height if your HTML uses dynamic/async layout.

---

### 7. Print Barcodes (`barCode`)

Prints **CODE128** barcodes with the ESC/POS Code Set B prefix (`{B`), automatic `{` escaping (`{{`), centered alignment, and HRI text printed below:

```ts
import { barCode } from 'react-native-printer-usb';

await barCode({
  text: '123456789012', // required, non-empty, max 253 chars
  productId,
  width: 2,             // 1..6 (default: 2)
  height: 80,           // 1..255 dots (default: 100)
});
```

---

### 8. Print QR Codes (`qrCode`)

Prints ESC/POS Model 2 QR codes (Error Correction Level M):

```ts
import { qrCode } from 'react-native-printer-usb';

await qrCode({
  text: 'https://example.com/order/1042', // required, non-empty
  productId,
  size: 6,        // module size 1..16 (default: 6)
  align: 'center', // 'left' | 'center' | 'right'
});
```

---

### 9. Send Raw ESC/POS Data (`sendRawData`) & `commands` Helpers

Sends raw ESC/POS command strings directly to the printer **without** prepending `ESC @` (unlike formatted methods), preserving single-byte control codes (`0x00..0xFF`) without UTF-8 corruption. Accented text characters are normalized to plain ASCII.

The library also exports the full `commands` helper object so you can compose raw ESC/POS sequences safely without memorizing hex bytes:

```ts
import { sendRawData, commands } from 'react-native-printer-usb';

// Formatted raw receipt using exported `commands`
const rawPayload =
  `${commands.hardware.hw_init}` +
  `${commands.text_format.txt_align_ct}${commands.text_format.txt_bold_on}` +
  `${commands.text_format.txt_custom_size(2, 2)}LOJA EXEMPLO\n` +
  `${commands.text_format.txt_custom_size(1, 1)}${commands.text_format.txt_bold_off}` +
  `${commands.horizontal_line.hr3_80mm}\n` +
  `${commands.text_format.txt_align_lt}Cupom enviado em modo RAW\n`;

await sendRawData({
  productId,
  text: rawPayload,
  beep: false,        // optional: appends ESC B beep
  tailingLine: true,  // optional: feeds extra paper
  cut: true,          // optional: appends ESC d + GS V 1 cut
});

// Open a cash drawer connected to pin 2 (ESC p 0 25 250)
await sendRawData({
  productId,
  text: `${commands.cash_drawer.cd_kick_2}\x19\xfa`,
});
```

#### Exported `commands` Groups

| Group | Keys |
| --- | --- |
| Control bytes | `lf`, `esc`, `fs`, `gs`, `us`, `ff`, `dle`, `dc1`, `dc4`, `eot`, `nul`, `eol` |
| `commands.horizontal_line` | `hr_58mm`, `hr2_58mm`, `hr3_58mm`, `hr_80mm`, `hr2_80mm`, `hr3_80mm` |
| `commands.feed_control_sequences` | `ctl_lf`, `ctl_ff`, `ctl_cr`, `ctl_ht`, `ctl_vt` |
| `commands.line_spacing` | `ls_default`, `ls_set`, `ls_set1` |
| `commands.hardware` | `hw_init` (`ESC @`), `hw_select`, `hw_reset` |
| `commands.cash_drawer` | `cd_kick_2`, `cd_kick_5` |
| `commands.margins` | `bottom`, `left`, `right` |
| `commands.paper` | `paper_full_cut`, `paper_part_cut`, `paper_cut_a`, `paper_cut_b` |
| `commands.text_format` | `txt_normal`, `txt_small`, `txt_large`, `txt_2height`, `txt_2width`, `txt_4square`, `txt_custom_size(w, h)`, `txt_height[1..8]`, `txt_width[1..8]`, `txt_underl_off`, `txt_underl_on`, `txt_underl2_on`, `txt_bold_off`, `txt_bold_on`, `txt_italic_off`, `txt_italic_on`, `txt_font_a`, `txt_font_b`, `txt_font_c`, `txt_align_lt`, `txt_align_ct`, `txt_align_rt`, `txt_align_jt` |

> If your raw payload includes a cut command (`GS V`, `ESC i`, or `ESC m`), the native layer automatically waits for the cutter mechanism to finish.

---

### 10. Paper Cut & Beep (`printCut`)

```ts
import { printCut } from 'react-native-printer-usb';

// Signature: printCut(tailingLine, beep, productId, engine?)
await printCut(true, false, productId);          // custom engine (default)
await printCut(true, true, productId, 'dantsu'); // dantsu engine
```

Feeds enough paper for the printhead-to-cutter offset (`ESC d 3`, or `ESC d 5` when `tailingLine` is `true`), triggers the cutter (`GS V 1`), and waits for the blade movement to complete.

---

### 11. Hardware Recovery Reset (`reset`)

Use `reset(productId)` if a printer ever gets stuck in an error state, mid-command, or after a paper jam:

```ts
import { reset } from 'react-native-printer-usb';

await reset(productId);
```

This invalidates any pooled USB handle for the device, opens a fresh connection, sends the full unfreeze sequence (`DLE ENQ 2`, `DLE ENQ 1`, `CAN`, `ESC @`), and restores default alignment, font, size, bold, underline, and line spacing.

---

### 12. Diagnostics & Error Logs (`getErrorLogs` / `clearErrorLogs`)

Errors from USB permissions, device lookup, interface/endpoint claiming, `bulkTransfer` timeouts, image/HTML rendering, and DantSu exceptions are persisted to private app internal storage (`usb_printer_errors.log`, auto-rotated at 256 KB).

Each entry automatically includes a timestamp, Android version/SDK, device manufacturer/model, USB VID/PID, interface/endpoint descriptors, and full stack trace:

```ts
import { getErrorLogs, clearErrorLogs } from 'react-native-printer-usb';

const logs = await getErrorLogs();
console.log(logs);

const cleared = await clearErrorLogs();
```

---

### Full Receipt Example

Thanks to automatic connection pooling, sequential calls share the same open USB handle:

```ts
import {
  getList,
  printText,
  qrCode,
  printCut,
  codepages,
  getErrorLogs,
} from 'react-native-printer-usb';

async function printOrderReceipt() {
  const devices = getList();
  if (devices.length === 0) {
    throw new Error('No USB printer connected.');
  }

  const productId = devices[0]!.productId;

  const steps = [
    () =>
      printText({
        text: 'CAFETERIA CENTRAL',
        productId,
        align: 'center',
        bold: true,
        size: 2,
        codepage: codepages.CP850,
      }),
    () =>
      printText({
        text: '--------------------------------\n1x Café Expresso         R$ 8,00\n1x Pão de Queijo         R$ 7,00\n--------------------------------\nTOTAL:                  R$ 15,00',
        productId,
        align: 'left',
        codepage: codepages.CP850,
      }),
    () =>
      qrCode({
        text: 'https://example.com/nfce/1042',
        productId,
        size: 6,
        align: 'center',
      }),
    () => printCut(true, false, productId),
  ];

  for (const run of steps) {
    const res = await run();
    if (!res.success) {
      console.error('Print failed:', res.message);
      console.log('Diagnostic logs:\n', await getErrorLogs());
      return;
    }
  }
}
```

---

## AI & MCP Integration (For Coding Agents)

This package ships first-class AI documentation and a **built-in zero-dependency Model Context Protocol (MCP) server** so coding agents (Claude, Cursor, Antigravity, Windsurf, VS Code Copilot, etc.) can read the exact API, codepages, ESC/POS commands, and generate error-free implementations automatically:

- **`llms.txt`**: concise, complete LLM specification in the package root.
- **`context7.json`**: preconfigured metadata and rules for [Context7 MCP](https://context7.com).
- **Built-in MCP Server (`react-native-printer-usb-mcp`)**: zero external npm dependencies, runs over standard MCP JSON-RPC 2.0 stdio.

### Configuring the MCP Server

Add to your MCP client configuration (Claude Desktop, Cursor, Antigravity, Windsurf, VS Code):

```json
{
  "mcpServers": {
    "react-native-printer-usb": {
      "command": "npx",
      "args": ["-y", "react-native-printer-usb-mcp"]
    }
  }
}
```

### Exposed MCP Tools & Resources

- **Tools**:
  - `get_full_docs` — returns `llms.txt`, `README.md`, `NativeUsbPrinter.ts`, or `commands.ts`.
  - `get_function_reference` — exact TypeScript signature, parameters, defaults, constraints, and example for any of the 12 exported functions.
  - `get_codepages` — all `codepages` constants, `ESC t` numbers, and printer recommendations.
  - `generate_implementation` — generates a ready-to-use TypeScript module tailored to `paperWidth` (`58` / `80`), `engine` (`custom` / `dantsu`), `codepage`, and `features` (`receipt`, `qrcode`, `barcode`, `image`, `html`, `raw`, `logs`).
  - `diagnose_issue` — returns exact root causes and code fixes for common device/printer symptoms.
- **Resources**: `usbprinter://llms`, `usbprinter://readme`, `usbprinter://types`, `usbprinter://index`, `usbprinter://commands`.

---

## API & TypeScript Reference

### Exported Types

All option and result types are exported directly from `'react-native-printer-usb'`:

```ts
import type {
  PrinterEngine,
  PrinterResult,
  UsbDeviceInfo,
  DantsuEngineOptions,
  PrintTextOptions,
  BarCodeOptions,
  QrCodeOptions,
  PrintImageBase64Options,
  PrintImageUriOptions,
  PrintHtmlOptions,
  PrinterOptionsRawData,
} from 'react-native-printer-usb';
```

```ts
export type PrinterEngine = 'custom' | 'dantsu';

export interface PrinterResult {
  success: boolean;
  message?: string;
}

export interface UsbDeviceInfo {
  deviceName: string;
  deviceId: number;
  vendorId: number;
  productId: number;
  manufacturerName?: string;
  productName?: string;
}

export interface DantsuEngineOptions {
  engine?: PrinterEngine;        // default: 'custom'
  printerDpi?: number;           // dantsu only, default: 203
  printerWidthMm?: number;       // dantsu only, default: 48 (58mm roll)
  printerCharsPerLine?: number;  // dantsu only, default: 32 (58mm roll)
}

export interface PrinterOptionsRawData {
  text: string;
  productId: number;
  beep?: boolean;
  cut?: boolean;
  tailingLine?: boolean;
}
```

### Methods Summary

| Method | Parameters | Return |
| --- | --- | --- |
| `getList()` | — | `UsbDeviceInfo[]` |
| `printText(options)` | `PrintTextOptions` | `Promise<PrinterResult>` |
| `printCut(tailingLine, beep, productId, engine?)` | `boolean, boolean, number, PrinterEngine?` | `Promise<PrinterResult>` |
| `barCode(options)` | `BarCodeOptions` | `Promise<PrinterResult>` |
| `qrCode(options)` | `QrCodeOptions` | `Promise<PrinterResult>` |
| `printImageBase64(options)` | `PrintImageBase64Options` | `Promise<PrinterResult>` |
| `printImageUri(options)` | `PrintImageUriOptions` | `Promise<PrinterResult>` |
| `printHtml(options)` | `PrintHtmlOptions` | `Promise<PrinterResult>` |
| `sendRawData(data)` | `{ text, productId, beep?, cut?, tailingLine? }` | `Promise<PrinterResult>` |
| `reset(productId)` | `number` | `Promise<PrinterResult>` |
| `getErrorLogs()` | — | `Promise<string>` |
| `clearErrorLogs()` | — | `Promise<boolean>` |

### Options Reference

| Option | Type | Methods | Description |
| --- | --- | --- | --- |
| `productId` | `number` | All print/reset | **Required.** USB Product ID from `getList()`. |
| `text` | `string` | `printText`, `barCode`, `qrCode`, `sendRawData` | Text or payload to print. |
| `align` | `'left' \| 'center' \| 'right'` | `printText`, `qrCode`, `printImage*`, `printHtml` | Horizontal alignment (default `'left'`). |
| `codepage` | `number` | `printText` | ESC/POS `ESC t` table number (use `codepages.*`). Overrides `encoding`. |
| `encoding` | `string` | `printText` | Encoding name (`'CP850'`, `'PC860'`, `'WPC1252'`, `'ISO-8859-1'`, `'utf8'`). |
| `size` | `number` | `printText`, `qrCode` | Text magnification `1..8` (1–7 on `dantsu`) or QR module size `1..16`. |
| `font` | `'A' \| 'B' \| 'C'` | `printText` | Printer internal font (`custom` engine). |
| `bold` | `boolean` | `printText` | Bold text. |
| `underline` | `boolean` | `printText` | Underlined text. |
| `cut` | `boolean` | `printText`, `sendRawData` | Feed paper and cut after printing. |
| `beep` | `boolean` | `printText`, `sendRawData` | Trigger printer buzzer (if supported). |
| `tailingLine` | `boolean` | `printText`, `sendRawData` | Add extra blank lines at the end. |
| `width` | `number` | `barCode` | Barcode bar width `1..6` (default `2`). |
| `height` | `number` | `barCode` | Barcode height in dots `1..255` (default `100`). |
| `base64Image` | `string` | `printImageBase64` | PNG/JPG Base64 string (with or without `data:image/...;base64,` prefix). |
| `imageUri` | `string` | `printImageUri` | `http://`, `https://`, `file://`, or `content://` image URI. |
| `pageWidth` | `number` | `printImage*`, `printHtml` | Roll width in mm (`58` → 384 dots, `80` → 576 dots). |
| `html` | `string` | `printHtml` | HTML string to render and print. |
| `htmlHeight` | `number` | `printHtml` | Fixed render height in px. Omit for automatic height measurement. |
| `engine` | `'custom' \| 'dantsu'` | All formatted print + `printCut` | Printing engine (default `'custom'`). |
| `printerDpi` | `number` | `dantsu` only | Printer DPI (default `203`). |
| `printerWidthMm` | `number` | `dantsu` only | Printable width in mm (default `48` for 58mm; use `72` for 80mm). |
| `printerCharsPerLine` | `number` | `dantsu` only | Characters per line (default `32` for 58mm; use `48` for 80mm). |

---

## Troubleshooting

- **`getList()` returns an empty array `[]`**
  - Verify the Android device supports **USB Host / OTG** and that OTG is enabled in system settings (some Oppo/Realme/Xiaomi/Vivo devices disable OTG automatically after 10 minutes of inactivity).
  - Test with a known-good OTG adapter and ensure the printer is powered on.
- **Permission prompt appears, or permission error is returned**
  - Make sure you wait for the `print*` promise to resolve while the Android permission dialog is visible; tapping **Allow** prints immediately on the same call.
  - Check `await getErrorLogs()` to see whether permission was denied or timed out.
- **Connection succeeds, but printer prints nothing**
  - Confirm the printer is set to **ESC/POS emulation mode** (some Bematech / Daruma / Elgin units ship in proprietary modes like ESC/BEMA or Daruma native mode and must be switched to ESC/POS via DIP switch or vendor utility).
  - Try switching `engine: 'dantsu'` on a test call to compare behavior.
  - Inspect `await getErrorLogs()` to verify which USB interface class and endpoint were claimed.
- **Accented characters (`á`, `ç`, `ã`, `é`) print as weird symbols**
  - Pass `codepage: codepages.CP850` (or `codepages.PC860` / `codepages.WPC1252`) to `printText`.
- **Image or HTML looks wrapped/garbled on a 58mm printer**
  - Explicitly pass `pageWidth: 58` (scales to 384 printable dots instead of 576).
- **Cutter does not cut or cuts through the last line**
  - Confirm the printer physically has an autocutter (manual tear-bar printers ignore `GS V`).
  - Pass `tailingLine: true` together with `cut: true` (or `printCut(true, false, productId)`) for extra paper feed before the blade activates.
- **Printer stopped responding after a paper jam or invalid raw data**
  - Call `await reset(productId)` to discard the pooled connection and send the hardware recovery sequence.
- **Still failing on a specific device?**
  - Call `await getErrorLogs()` right after the failure and attach the output (which includes Android SDK, device model, USB VID/PID, interface/endpoint layout, and stack trace) when opening an issue.

---

## Example App

See [`example/src/App.tsx`](example/src/App.tsx) for a complete demo app covering device discovery, text, images (Base64 and URL), HTML, barcodes, QR codes, raw ESC/POS, cut, and reset.

---

## Contributing

See the [contributing guide](CONTRIBUTING.md) to learn how to contribute to the repository and the development workflow.

---

## License

MIT

---

Made with [create-react-native-library](https://github.com/callstack/react-native-builder-bob)
