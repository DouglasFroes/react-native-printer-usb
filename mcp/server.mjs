#!/usr/bin/env node
/**
 * Zero-dependency Model Context Protocol (MCP) stdio server for react-native-printer-usb.
 * Allows AI coding assistants (Claude, Cursor, Antigravity, Windsurf, VS Code, etc.)
 * to inspect complete API docs, codepages, ESC/POS commands, recipes, and troubleshooting.
 *
 * Usage:
 *   npx -y react-native-printer-usb-mcp
 */

import fs from 'node:fs';
import path from 'node:path';
import readline from 'node:readline';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const ROOT_DIR = path.resolve(__dirname, '..');

function readPackageFile(relPath) {
  try {
    return fs.readFileSync(path.join(ROOT_DIR, relPath), 'utf8');
  } catch (err) {
    return `Unable to read ${relPath}: ${err.message}`;
  }
}

const PKG = JSON.parse(readPackageFile('package.json'));
const SERVER_INFO = {
  name: 'react-native-printer-usb-mcp',
  version: PKG.version || '2.0.0',
};

const RESOURCES = [
  {
    uri: 'usbprinter://llms',
    name: 'AI Complete Reference (llms.txt)',
    description:
      'Complete, structured AI-optimized specification for react-native-printer-usb v2.0.0.',
    mimeType: 'text/markdown',
    file: 'llms.txt',
  },
  {
    uri: 'usbprinter://readme',
    name: 'Full README Documentation',
    description: 'Full user-facing README.md with setup, API guide, and troubleshooting.',
    mimeType: 'text/markdown',
    file: 'README.md',
  },
  {
    uri: 'usbprinter://types',
    name: 'TypeScript TurboModule Spec',
    description: 'Exact NativeUsbPrinter.ts interfaces and TurboModule spec.',
    mimeType: 'text/typescript',
    file: 'src/NativeUsbPrinter.ts',
  },
  {
    uri: 'usbprinter://index',
    name: 'Public Exports (src/index.tsx)',
    description: 'All public exported functions, constants, and types.',
    mimeType: 'text/typescript',
    file: 'src/index.tsx',
  },
  {
    uri: 'usbprinter://commands',
    name: 'ESC/POS Commands & Codepages',
    description: 'All ESC/POS command constants and codepage values.',
    mimeType: 'text/typescript',
    file: 'src/utils/commands.ts',
  },
];

const FUNCTION_DOCS = {
  getList: {
    signature: 'getList(): UsbDeviceInfo[]',
    async: false,
    description:
      'Synchronously lists all connected USB devices visible to Android UsbManager. Returns [] on devices without USB Host.',
    returns:
      'Array of { deviceName, deviceId, vendorId, productId, manufacturerName?, productName? }. Note: serialNumber is NOT present.',
    example: `import { getList } from 'react-native-printer-usb';\nconst devices = getList();\nconst productId = devices[0]?.productId;`,
  },
  printText: {
    signature: 'printText(options: PrintTextOptions): Promise<PrinterResult>',
    async: true,
    description:
      'Prints formatted text with alignment, size (1..8 on custom, 1..7 on dantsu), font A/B/C, bold, underline, built-in pure-Kotlin ESC/POS codepage encoding, beep, tailingLine, and paper cut.',
    parameters: {
      text: 'string (required) — Text to print (supports \\n multiline on both custom and dantsu).',
      productId: 'number (required) — USB Product ID from getList().',
      codepage: 'number (optional, recommended) — ESC t table number (use codepages.CP850, PC860, WPC1252, etc.). Overrides encoding.',
      encoding: 'string (optional) — Encoding name such as "CP850", "PC860", "WPC1252", "ISO-8859-1", "utf8".',
      align: "'left' | 'center' | 'right' (default: 'left')",
      size: 'number 1..8 (default: 1; clamped to 1..7 when engine is "dantsu")',
      font: "'A' | 'B' | 'C' (default: 'A'; custom engine only)",
      bold: 'boolean (default: false)',
      underline: 'boolean (default: false)',
      cut: 'boolean (default: false) — Feeds paper and cuts with GS V 1.',
      beep: 'boolean (default: false) — Sends ESC B 3 1.',
      tailingLine: 'boolean (default: false) — Feeds 3 blank lines (or 5 total lines when combined with cut: true, avoiding double feed).',
      engine: "'custom' | 'dantsu' (default: 'custom')",
      printerDpi: 'number (dantsu only, default: 203)',
      printerWidthMm: 'number (dantsu only, default: 48 for 58mm; use 72 for 80mm)',
      printerCharsPerLine: 'number (dantsu only, default: 32 for 58mm; use 48 for 80mm)',
    },
    example: `import { printText, codepages } from 'react-native-printer-usb';\nconst res = await printText({\n  text: 'Olá, mundo! Çãõé',\n  productId,\n  align: 'center',\n  bold: true,\n  size: 2,\n  codepage: codepages.CP850,\n  cut: true,\n  tailingLine: true,\n});`,
  },
  printCut: {
    signature:
      'printCut(tailingLine: boolean, beep: boolean, productId: number, engine?: PrinterEngine): Promise<PrinterResult>',
    async: true,
    description:
      'Feeds paper (3 lines, or 5 lines when tailingLine is true), optionally beeps, triggers ESC/POS paper cut (GS V 1), and waits 350ms for the blade mechanism to finish.',
    example: `import { printCut } from 'react-native-printer-usb';\nawait printCut(true, false, productId);\n// Or with DantSu:\nawait printCut(true, true, productId, 'dantsu');`,
  },
  barCode: {
    signature: 'barCode(options: BarCodeOptions): Promise<PrinterResult>',
    async: true,
    description:
      'Prints a centered CODE128 barcode (Code Set B with automatic "{" escaping as "{{") and HRI text printed below.',
    parameters: {
      text: 'string (required, non-empty, max 253 chars)',
      productId: 'number (required)',
      width: 'number 1..6 (default: 2)',
      height: 'number 1..255 dots (default: 100)',
      engine: "'custom' | 'dantsu' (default: 'custom')",
    },
    example: `import { barCode } from 'react-native-printer-usb';\nawait barCode({ text: '123456789012', productId, width: 2, height: 80 });`,
  },
  qrCode: {
    signature: 'qrCode(options: QrCodeOptions): Promise<PrinterResult>',
    async: true,
    description:
      'Prints an ESC/POS Model 2 QR Code (Error Correction Level M).',
    parameters: {
      text: 'string (required, non-empty)',
      productId: 'number (required)',
      size: 'number 1..16 module size (default: 6)',
      align: "'left' | 'center' | 'right' (default: 'left')",
      engine: "'custom' | 'dantsu' (default: 'custom')",
    },
    example: `import { qrCode } from 'react-native-printer-usb';\nawait qrCode({ text: 'https://example.com/pix', productId, size: 6, align: 'center' });`,
  },
  sendRawData: {
    signature: 'sendRawData(data: PrinterOptionsRawData): Promise<PrinterResult>',
    async: true,
    description:
      'Sends raw ESC/POS bytes without prepending ESC @. Preserves raw bytes 0x00..0xFF (no UTF-8 corruption) and strips diacritics from accented text. Automatically waits for cutter if GS V / ESC i / ESC m is present.',
    parameters: {
      text: 'string (required) — Raw ESC/POS command string (can use exported `commands`).',
      productId: 'number (required)',
      beep: 'boolean (optional) — Appends ESC B 3 1.',
      cut: 'boolean (optional) — Appends ESC d + GS V 1.',
      tailingLine: 'boolean (optional) — Appends 3 LF (or uses ESC d 5 with cut).',
      stripAccents: 'boolean (optional, default: true) — Strips diacritics from text while preserving ESC/POS command parameter bytes. Set false for arbitrary raw binary payloads.',
      appendNewLine: 'boolean (optional, default: true) — Appends \\n. Set false for control-only commands like opening a cash drawer.',
    },
    example: `import { sendRawData, commands } from 'react-native-printer-usb';\n// Open cash drawer (pin 2):\nawait sendRawData({ productId, text: commands.cash_drawer.cd_kick_2 + '\\x19\\xfa', appendNewLine: false });`,
  },
  printImageBase64: {
    signature:
      'printImageBase64(options: PrintImageBase64Options): Promise<PrinterResult>',
    async: true,
    description:
      'Prints a PNG/JPG Base64 image (accepts with or without "data:image/...;base64," prefix). Composites transparent PNG pixels over white and uses ESC/POS GS v 0 raster strips.',
    parameters: {
      base64Image: 'string (required)',
      productId: 'number (required)',
      align: "'left' | 'center' | 'right' (default: 'left')",
      pageWidth: 'number (optional) — 58 -> 384 dots (58mm), 80 -> 576 dots (80mm). Default max cap: 576 dots.',
      engine: "'custom' | 'dantsu' (default: 'custom')",
    },
    example: `import { printImageBase64 } from 'react-native-printer-usb';\nawait printImageBase64({ base64Image, productId, align: 'center', pageWidth: 58 });`,
  },
  printImageUri: {
    signature:
      'printImageUri(options: PrintImageUriOptions): Promise<PrinterResult>',
    async: true,
    description:
      'Downloads or reads an image from http://, https://, file://, or content:// URI (with 10s connect / 15s read timeout and no leaked temp files) and prints via GS v 0 raster strips.',
    parameters: {
      imageUri: 'string (required)',
      productId: 'number (required)',
      align: "'left' | 'center' | 'right' (default: 'left')",
      pageWidth: 'number (optional) — 58 -> 384 dots (58mm), 80 -> 576 dots (80mm).',
      engine: "'custom' | 'dantsu' (default: 'custom')",
    },
    example: `import { printImageUri } from 'react-native-printer-usb';\nawait printImageUri({ imageUri: 'https://example.com/logo.png', productId, align: 'center', pageWidth: 80 });`,
  },
  printHtml: {
    signature: 'printHtml(options: PrintHtmlOptions): Promise<PrinterResult>',
    async: true,
    description:
      'Renders HTML offscreen in a software-layer Android WebView (avoiding blank bitmaps on hardware-accelerated devices), measures document height automatically when htmlHeight is omitted (up to 4096px), prints via GS v 0, and always destroys the WebView.',
    parameters: {
      html: 'string (required)',
      productId: 'number (required)',
      pageWidth: 'number (default: 80 -> 576px; use 58 -> 384px for 58mm printers)',
      htmlHeight: 'number (optional) — Fixed height in px; omit for auto-height.',
      align: "'left' | 'center' | 'right' (default: 'left')",
      engine: "'custom' | 'dantsu' (default: 'custom')",
    },
    example: `import { printHtml } from 'react-native-printer-usb';\nawait printHtml({ html: '<body style="background:#fff;color:#000;"><h2>Recibo</h2></body>', productId, pageWidth: 80, align: 'center' });`,
  },
  reset: {
    signature: 'reset(productId: number): Promise<PrinterResult>',
    async: true,
    description:
      'Evicts the pooled USB handle, opens a fresh connection, sends full unfreeze recovery (DLE ENQ 2, DLE ENQ 1, CAN, ESC @) and resets default alignment, font, size, bold, underline, and line spacing.',
    example: `import { reset } from 'react-native-printer-usb';\nawait reset(productId);`,
  },
  getErrorLogs: {
    signature: 'getErrorLogs(): Promise<string>',
    async: true,
    description:
      'Returns persistent error logs from usb_printer_errors.log (auto-rotated at 256 KB), including timestamps, Android SDK, device model, USB VID/PID, interface/endpoint layout, and stack traces.',
    example: `import { getErrorLogs } from 'react-native-printer-usb';\nconst logs = await getErrorLogs();`,
  },
  clearErrorLogs: {
    signature: 'clearErrorLogs(): Promise<boolean>',
    async: true,
    description: 'Deletes the accumulated usb_printer_errors.log file.',
    example: `import { clearErrorLogs } from 'react-native-printer-usb';\nawait clearErrorLogs();`,
  },
};

const DIAGNOSTICS = {
  no_devices: {
    symptom: 'getList() returns [] (no USB devices found)',
    causes: [
      'OTG disabled in OEM Android settings (Xiaomi/Oppo/Realme/Vivo often auto-disable OTG after 10 min idle).',
      'Faulty or charge-only USB cable/OTG adapter.',
      'Printer powered off or device does not support USB Host mode.',
    ],
    fixes: [
      'Enable OTG in Android system settings and test with a data-capable OTG adapter.',
      'Verify printer power and retry getList() after plugging in.',
    ],
  },
  permission: {
    symptom: 'USB permission denied or timed out',
    causes: [
      'User dismissed or denied Android USB permission dialog.',
      'Older library version (<2.0.0) used FLAG_IMMUTABLE which failed on Android 12-15+.',
    ],
    fixes: [
      'Ensure version >= 2.0.0 is installed.',
      'Keep the app in foreground while awaiting the first print call so the user can tap Allow (30s timeout).',
      'Inspect await getErrorLogs() for exact reason.',
    ],
  },
  prints_nothing: {
    symptom: 'Connection returns success: true, but printer outputs nothing',
    causes: [
      'Printer is configured in a proprietary emulation mode (e.g. ESC/BEMA on Bematech, Daruma native mode) instead of ESC/POS.',
      'Virtual COM (CDC-ACM) or CP210x printer needed serial DTR/RTS init (fixed automatically in v2.0.0).',
      'No paper or cover open.',
    ],
    fixes: [
      'Switch printer emulation mode to ESC/POS via DIP switches or manufacturer utility.',
      'Test switching engine: "dantsu" vs "custom" to isolate command dialect.',
      'Inspect await getErrorLogs() to check which USB interface class and endpoint were claimed.',
    ],
  },
  garbled_accents: {
    symptom: 'Accented characters (á, ç, ã, é, õ) print as garbage symbols',
    causes: [
      'No codepage passed (defaults to UTF-8, which most ESC/POS printers do not interpret natively).',
      'Wrong codepage for the printer firmware.',
    ],
    fixes: [
      'Pass `codepage: codepages.CP850` (most Brazilian/EU printers), or try `codepages.PC860` / `codepages.WPC1252`.',
      'v2.0.0 uses pure-Kotlin codepage tables so encoding works identically on all Android ROMs.',
    ],
  },
  cut_fails: {
    symptom: 'Paper does not cut or cuts through the last line of text',
    causes: [
      'Printer model has a manual tear bar (no physical autocutter).',
      'Insufficient paper feed before cutting.',
    ],
    fixes: [
      'Verify hardware has an autocutter.',
      'Pass `cut: true, tailingLine: true` to printText or call `printCut(true, false, productId)` for extra feed (5 lines + GS V 1 + 350ms settle).',
    ],
  },
  image_cut_off: {
    symptom: 'Image or HTML wraps/distorts on a 58mm printer or PNG background is black',
    causes: [
      'Omitted `pageWidth: 58` (default 80mm / 576 dots overflows 58mm 384-dot printheads).',
      'Older library version (<2.0.0) overwrote PNG alpha to opaque black.',
    ],
    fixes: [
      'Pass `pageWidth: 58` for 58mm printers (384 dots) and `pageWidth: 80` for 80mm printers (576 dots).',
      'Upgrade to >= 2.0.0 for proper PNG alpha compositing over white and GS v 0 strip rasterization.',
    ],
  },
  html_blank: {
    symptom: 'printHtml outputs blank white paper or clipped content',
    causes: [
      'Light gray text (luminance >= 128) or missing white background / black text styles.',
      'Explicit `htmlHeight` smaller than content height.',
    ],
    fixes: [
      'Use explicit `background:#fff; color:#000;` on `<body>`.',
      'Omit `htmlHeight` so v2.0.0 automatically measures document height (up to 4096px).',
    ],
  },
  printer_frozen: {
    symptom: 'Printer stopped responding after a paper jam or interrupted job',
    causes: [
      'Printer parser stuck awaiting bytes from an incomplete command or error state.',
      'Stale USB handle.',
    ],
    fixes: [
      'Call `await reset(productId)` to evict the pooled handle and send full recovery (`DLE ENQ 2`, `DLE ENQ 1`, `CAN`, `ESC @`).',
    ],
  },
};

function generateImplementation({
  paperWidth = 80,
  engine = 'custom',
  codepage = 'CP850',
  features = ['receipt', 'qrcode'],
}) {
  const is58 = Number(paperWidth) === 58;
  const roll = is58 ? 58 : 80;
  const validCodepage = [
    'PC437',
    'CP850',
    'PC860',
    'PC863',
    'PC865',
    'WPC1252',
    'PC866',
    'PC852',
    'PC858',
  ].includes(codepage)
    ? codepage
    : 'CP850';
  const useDantsu = engine === 'dantsu';
  const featSet = new Set(Array.isArray(features) ? features : ['receipt']);

  const imports = new Set(['getList', 'printText', 'printCut', 'codepages']);
  if (featSet.has('receipt') || featSet.has('raw')) imports.add('commands');
  if (featSet.has('qrcode')) imports.add('qrCode');
  if (featSet.has('barcode')) imports.add('barCode');
  if (featSet.has('image')) imports.add('printImageBase64');
  if (featSet.has('html')) imports.add('printHtml');
  if (featSet.has('raw')) imports.add('sendRawData');
  if (featSet.has('logs')) {
    imports.add('getErrorLogs');
    imports.add('reset');
  }

  const engineSnippet = useDantsu
    ? `  engine: 'dantsu' as const,\n  printerDpi: 203,\n  printerWidthMm: ${is58 ? 48 : 72},\n  printerCharsPerLine: ${is58 ? 32 : 48},\n`
    : '';

  const blocks = [];
  blocks.push(`import {\n  ${Array.from(imports).join(',\n  ')},\n  type PrinterResult,\n} from 'react-native-printer-usb';\n`);

  blocks.push(`const ENGINE_OPTS = {\n${engineSnippet}};\n`);

  blocks.push(`export function findFirstUsbPrinterProductId(): number | null {
  const devices = getList();
  return devices.length > 0 ? devices[0]!.productId : null;
}
`);

  if (featSet.has('receipt') || featSet.has('text')) {
    blocks.push(`export async function printSampleReceipt(productId: number): Promise<PrinterResult> {
  const hr = ${is58 ? 'commands.horizontal_line.hr3_58mm' : 'commands.horizontal_line.hr3_80mm'};

  const header = await printText({
    ...ENGINE_OPTS,
    productId,
    text: 'MINHA LOJA LTDA',
    align: 'center',
    bold: true,
    size: 2,
    codepage: codepages.${validCodepage},
  });
  if (!header.success) return header;

  const body = await printText({
    ...ENGINE_OPTS,
    productId,
    text: \`\${hr}\\n1x Produto Exemplo   R$ 25,00\\n\${hr}\\nTOTAL:               R$ 25,00\`,
    align: 'left',
    codepage: codepages.${validCodepage},
  });
  if (!body.success) return body;
${
  featSet.has('qrcode')
    ? `
  const qr = await qrCode({
    ...ENGINE_OPTS,
    productId,
    text: 'https://example.com/pedido/1042',
    size: 6,
    align: 'center',
  });
  if (!qr.success) return qr;
`
    : ''
}${
  featSet.has('barcode')
    ? `
  const bc = await barCode({
    ...ENGINE_OPTS,
    productId,
    text: '7891234567890',
    width: 2,
    height: 80,
  });
  if (!bc.success) return bc;
`
    : ''
}
  return printCut(true, false, productId${useDantsu ? ", 'dantsu'" : ''});
}
`);
  }

  if (featSet.has('image')) {
    blocks.push(`export async function printLogo(productId: number, base64Image: string): Promise<PrinterResult> {
  return printImageBase64({
    ...ENGINE_OPTS,
    productId,
    base64Image,
    align: 'center',
    pageWidth: ${roll},
  });
}
`);
  }

  if (featSet.has('html')) {
    blocks.push(`export async function printHtmlTicket(productId: number, html: string): Promise<PrinterResult> {
  const res = await printHtml({
    ...ENGINE_OPTS,
    productId,
    html,
    align: 'center',
    pageWidth: ${roll},
  });
  if (!res.success) return res;
  return printCut(true, false, productId${useDantsu ? ", 'dantsu'" : ''});
}
`);
  }

  if (featSet.has('raw')) {
    blocks.push(`export async function openCashDrawer(productId: number): Promise<PrinterResult> {
  return sendRawData({
    productId,
    text: \`\${commands.cash_drawer.cd_kick_2}\\x19\\xfa\`,
    appendNewLine: false,
  });
}
`);
  }

  if (featSet.has('logs')) {
    blocks.push(`export async function recoverPrinter(productId: number) {
  const logs = await getErrorLogs();
  const res = await reset(productId);
  return { logs, res };
}
`);
  }

  return blocks.join('\n');
}

const TOOLS = [
  {
    name: 'get_full_docs',
    description:
      'Returns complete documentation for react-native-printer-usb v2.0.0 (llms.txt or README.md) so an AI assistant can accurately implement USB thermal printing.',
    inputSchema: {
      type: 'object',
      properties: {
        source: {
          type: 'string',
          enum: ['llms', 'readme', 'types', 'commands'],
          description:
            'Which document to return (default: "llms"). Use "readme" for full narrative guide, "types" for NativeUsbPrinter.ts, "commands" for ESC/POS constants.',
        },
      },
    },
  },
  {
    name: 'get_function_reference',
    description:
      'Returns the exact TypeScript signature, all parameters, defaults, constraints, and an example for any exported function of react-native-printer-usb.',
    inputSchema: {
      type: 'object',
      properties: {
        name: {
          type: 'string',
          enum: Object.keys(FUNCTION_DOCS),
          description: 'Exported function name.',
        },
      },
      required: ['name'],
    },
  },
  {
    name: 'get_codepages',
    description:
      'Returns all ESC/POS codepages supported by react-native-printer-usb and recommendations for Brazilian/international thermal printers.',
    inputSchema: {
      type: 'object',
      properties: {},
    },
  },
  {
    name: 'generate_implementation',
    description:
      'Generates a ready-to-use TypeScript implementation for react-native-printer-usb tailored to paper width (58mm/80mm), printing engine (custom/dantsu), codepage, and desired features.',
    inputSchema: {
      type: 'object',
      properties: {
        paperWidth: {
          type: 'number',
          enum: [58, 80],
          description: 'Thermal roll width in mm (58 or 80). Default: 80.',
        },
        engine: {
          type: 'string',
          enum: ['custom', 'dantsu'],
          description: 'Printing engine. Default: "custom".',
        },
        codepage: {
          type: 'string',
          enum: [
            'PC437',
            'CP850',
            'PC860',
            'PC863',
            'PC865',
            'WPC1252',
            'PC866',
            'PC852',
            'PC858',
          ],
          description: 'Codepage constant name. Default: "CP850".',
        },
        features: {
          type: 'array',
          items: {
            type: 'string',
            enum: [
              'receipt',
              'text',
              'qrcode',
              'barcode',
              'image',
              'html',
              'raw',
              'logs',
            ],
          },
          description: 'Features to include in the generated code.',
        },
      },
    },
  },
  {
    name: 'diagnose_issue',
    description:
      'Diagnoses common USB thermal printing issues on Android devices and returns exact root causes and code fixes.',
    inputSchema: {
      type: 'object',
      properties: {
        symptom: {
          type: 'string',
          enum: Object.keys(DIAGNOSTICS),
          description: 'Observed symptom.',
        },
      },
      required: ['symptom'],
    },
  },
];

function sendMessage(msg) {
  process.stdout.write(`${JSON.stringify(msg)}\n`);
}

function sendResult(id, result) {
  sendMessage({ jsonrpc: '2.0', id, result });
}

function sendError(id, code, message) {
  sendMessage({ jsonrpc: '2.0', id, error: { code, message } });
}

function handleToolCall(name, args = {}) {
  switch (name) {
    case 'get_full_docs': {
      const source = args.source || 'llms';
      const fileMap = {
        llms: 'llms.txt',
        readme: 'README.md',
        types: 'src/NativeUsbPrinter.ts',
        commands: 'src/utils/commands.ts',
      };
      const file = fileMap[source] || 'llms.txt';
      return {
        content: [{ type: 'text', text: readPackageFile(file) }],
      };
    }
    case 'get_function_reference': {
      const doc = FUNCTION_DOCS[args.name];
      if (!doc) {
        return {
          isError: true,
          content: [
            {
              type: 'text',
              text: `Unknown function "${args.name}". Available: ${Object.keys(FUNCTION_DOCS).join(', ')}`,
            },
          ],
        };
      }
      return {
        content: [{ type: 'text', text: JSON.stringify(doc, null, 2) }],
      };
    }
    case 'get_codepages': {
      const info = {
        codepages: {
          PC437: { escT: 0, table: 'USA: Standard Europe' },
          CP850: {
            escT: 2,
            table: 'Multilingual (Recommended for Brazil / Western Europe)',
          },
          PC860: { escT: 3, table: 'Portuguese' },
          PC863: { escT: 4, table: 'Canadian-French' },
          PC865: { escT: 5, table: 'Nordic' },
          WPC1252: { escT: 16, table: 'Windows-1252' },
          PC866: { escT: 17, table: 'Cyrillic #2' },
          PC852: { escT: 18, table: 'Latin 2' },
          PC858: { escT: 19, table: 'Multilingual + Euro' },
        },
        note: 'v2.0.0 embeds pure-Kotlin lookup tables for all codepages above, so encoding is 100% independent of Android ICU charsets.',
      };
      return {
        content: [{ type: 'text', text: JSON.stringify(info, null, 2) }],
      };
    }
    case 'generate_implementation': {
      const code = generateImplementation(args);
      return {
        content: [{ type: 'text', text: code }],
      };
    }
    case 'diagnose_issue': {
      const diag = DIAGNOSTICS[args.symptom];
      if (!diag) {
        return {
          isError: true,
          content: [
            {
              type: 'text',
              text: `Unknown symptom "${args.symptom}". Available: ${Object.keys(DIAGNOSTICS).join(', ')}`,
            },
          ],
        };
      }
      return {
        content: [{ type: 'text', text: JSON.stringify(diag, null, 2) }],
      };
    }
    default:
      return {
        isError: true,
        content: [{ type: 'text', text: `Unknown tool: ${name}` }],
      };
  }
}

function handleRequest(req) {
  const { id, method, params } = req;

  // Notifications have no id and require no response
  if (id === undefined || id === null) {
    return;
  }

  switch (method) {
    case 'initialize': {
      const protocolVersion =
        (params && params.protocolVersion) || '2024-11-05';
      sendResult(id, {
        protocolVersion,
        capabilities: {
          tools: {},
          resources: {},
        },
        serverInfo: SERVER_INFO,
      });
      break;
    }
    case 'ping':
      sendResult(id, {});
      break;
    case 'tools/list':
      sendResult(id, { tools: TOOLS });
      break;
    case 'tools/call':
      sendResult(
        id,
        handleToolCall(params?.name, params?.arguments || {})
      );
      break;
    case 'resources/list':
      sendResult(id, {
        resources: RESOURCES.map(({ uri, name, description, mimeType }) => ({
          uri,
          name,
          description,
          mimeType,
        })),
      });
      break;
    case 'resources/read': {
      const res = RESOURCES.find((r) => r.uri === params?.uri);
      if (!res) {
        sendError(id, -32602, `Unknown resource URI: ${params?.uri}`);
        return;
      }
      sendResult(id, {
        contents: [
          {
            uri: res.uri,
            mimeType: res.mimeType,
            text: readPackageFile(res.file),
          },
        ],
      });
      break;
    }
    default:
      sendError(id, -32601, `Method not found: ${method}`);
  }
}

const rl = readline.createInterface({
  input: process.stdin,
  crlfDelay: Infinity,
});

rl.on('line', (line) => {
  const trimmed = line.trim();
  if (!trimmed) return;
  try {
    const parsed = JSON.parse(trimmed);
    handleRequest(parsed);
  } catch (err) {
    sendError(null, -32700, `Parse error: ${err.message}`);
  }
});
