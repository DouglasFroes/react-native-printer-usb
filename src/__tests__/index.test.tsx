import { textTo64Buffer } from '../utils/textTo64Buffer';
import { codepages, commands } from '../utils/commands';

jest.mock('../NativeUsbPrinter', () => ({
  __esModule: true,
  default: {
    getList: jest.fn(() => [
      {
        deviceName: '/dev/bus/usb/001/002',
        deviceId: 1001,
        vendorId: 1208,
        productId: 514,
        manufacturerName: 'EPSON',
        productName: 'TM-T20',
      },
    ]),
    printText: jest.fn(async () => ({ success: true, message: 'ok' })),
    printCut: jest.fn(async () => ({ success: true, message: 'ok' })),
    barCode: jest.fn(async () => ({ success: true, message: 'ok' })),
    qrCode: jest.fn(async () => ({ success: true, message: 'ok' })),
    sendRawData: jest.fn(async () => ({ success: true, message: 'ok' })),
    printImageBase64: jest.fn(async () => ({ success: true, message: 'ok' })),
    printImageUri: jest.fn(async () => ({ success: true, message: 'ok' })),
    printHtml: jest.fn(async () => ({ success: true, message: 'ok' })),
    reset: jest.fn(async () => ({ success: true, message: 'ok' })),
    getErrorLogs: jest.fn(async () => ''),
    clearErrorLogs: jest.fn(async () => true),
  },
}));

import NativeUsbPrinter from '../NativeUsbPrinter';
import {
  getList,
  printText,
  printCut,
  barCode,
  qrCode,
  sendRawData,
  printImageBase64,
  printImageUri,
  printHtml,
  reset,
  getErrorLogs,
  clearErrorLogs,
} from '../index';

describe('textTo64Buffer', () => {
  it('encodes plain text and appends newline', () => {
    const b64 = textTo64Buffer('Hello');
    const decoded = Buffer.from(b64, 'base64').toString('latin1');
    expect(decoded).toBe('Hello\n');
  });

  it('strips accents while preserving raw ESC/POS bytes including >= 0x80', () => {
    const raw = '\x1b\x40\x1d\x56\x80\x9fCafé Maçã';
    const b64 = textTo64Buffer(raw);
    const bytes = Array.from(Buffer.from(b64, 'base64'));
    expect(bytes.slice(0, 6)).toEqual([0x1b, 0x40, 0x1d, 0x56, 0x80, 0x9f]);
    const textPart = Buffer.from(bytes.slice(6)).toString('ascii');
    expect(textPart).toBe('Cafe Maca\n');
  });

  it('preserves binary ESC p cash drawer parameter bytes like 0xfa without corrupting them via NFD', () => {
    const drawerCmd = `${commands.cash_drawer.cd_kick_2}\x19\xfa`;
    const b64 = textTo64Buffer(drawerCmd, { appendNewLine: false });
    const bytes = Array.from(Buffer.from(b64, 'base64'));
    expect(bytes).toEqual([0x1b, 0x70, 0x00, 0x19, 0xfa]);
  });

  it('preserves 0xfa even with default stripAccents=true on cash drawer command', () => {
    const drawerCmd = `${commands.cash_drawer.cd_kick_2}\x19\xfa`;
    const b64 = textTo64Buffer(drawerCmd);
    const bytes = Array.from(Buffer.from(b64, 'base64'));
    expect(bytes).toEqual([0x1b, 0x70, 0x00, 0x19, 0xfa, 0x0a]);
  });

  it('preserves arbitrary 0x00..0xFF bytes when stripAccents and appendNewLine are false', () => {
    const payload = '\xc0\xc3\xe1\xe7\xfa\xff';
    const b64 = textTo64Buffer(payload, {
      stripAccents: false,
      appendNewLine: false,
    });
    const bytes = Array.from(Buffer.from(b64, 'base64'));
    expect(bytes).toEqual([0xc0, 0xc3, 0xe1, 0xe7, 0xfa, 0xff]);
  });

  it('appends ESC d 3 + GS V 1 when cut is true', () => {
    const b64 = textTo64Buffer('Test', { cut: true });
    const bytes = Array.from(Buffer.from(b64, 'base64'));
    expect(bytes.slice(-6)).toEqual([0x1b, 0x64, 0x03, 0x1d, 0x56, 0x01]);
  });

  it('uses extra feed (ESC d 5) without duplicating newlines when cut and tailingLine are both true', () => {
    const b64 = textTo64Buffer('Test', { cut: true, tailingLine: true });
    const bytes = Array.from(Buffer.from(b64, 'base64'));
    expect(bytes).toEqual([
      ...Array.from(Buffer.from('Test\n', 'ascii')),
      0x1b,
      0x64,
      0x05,
      0x1d,
      0x56,
      0x01,
    ]);
  });

  it('appends 3 newlines when only tailingLine is true', () => {
    const b64 = textTo64Buffer('Test', { tailingLine: true });
    const bytes = Array.from(Buffer.from(b64, 'base64'));
    expect(bytes.slice(-4)).toEqual([0x0a, 0x0a, 0x0a, 0x0a]);
  });

  it('appends beep command before cut when both are enabled', () => {
    const b64 = textTo64Buffer('Hi', { beep: true, cut: true });
    const bytes = Array.from(Buffer.from(b64, 'base64'));
    expect(bytes).toEqual([
      0x48, 0x69, 0x0a, 0x1b, 0x42, 0x03, 0x01, 0x1b, 0x64, 0x03, 0x1d, 0x56,
      0x01,
    ]);
  });
});

describe('commands and codepages', () => {
  it('exposes expected ESC/POS codepage values', () => {
    expect(codepages.PC437).toBe(0);
    expect(codepages.CP850).toBe(2);
    expect(codepages.PC860).toBe(3);
    expect(codepages.WPC1252).toBe(16);
    expect(codepages.PC858).toBe(19);
  });

  it('uses standard ESC ! 0x00 for txt_normal and 32-char lines for 58mm', () => {
    expect(commands.text_format.txt_normal).toBe('\x1b\x21\x00');
    expect(commands.horizontal_line.hr_58mm).toHaveLength(32);
    expect(commands.horizontal_line.hr2_58mm).toHaveLength(32);
    expect(commands.horizontal_line.hr3_58mm).toHaveLength(32);
    expect(commands.horizontal_line.hr_80mm).toHaveLength(48);
  });

  it('generates valid GS ! custom text size commands', () => {
    expect(commands.text_format.txt_custom_size(1, 1)).toBe('\x1d\x21\x00');
    expect(commands.text_format.txt_custom_size(2, 2)).toBe('\x1d\x21\x11');
    expect(commands.text_format.txt_custom_size(8, 8)).toBe('\x1d\x21\x77');
    expect(() => commands.text_format.txt_custom_size(0, 1)).toThrow();
    expect(() => commands.text_format.txt_custom_size(9, 1)).toThrow();
  });
});

describe('public API wrappers', () => {
  beforeEach(() => {
    jest.clearAllMocks();
  });

  it('forwards calls and optional deviceId / raw flags to the native TurboModule', async () => {
    expect(getList()).toHaveLength(1);
    await printText({ text: 'Oi', productId: 514, deviceId: 1001 });
    expect(NativeUsbPrinter.printText).toHaveBeenCalledWith({
      text: 'Oi',
      productId: 514,
      deviceId: 1001,
    });

    await printCut(true, false, 514, 'dantsu');
    expect(NativeUsbPrinter.printCut).toHaveBeenCalledWith(
      true,
      false,
      514,
      'dantsu'
    );

    await barCode({ text: '123456', productId: 514 });
    await qrCode({ text: 'https://example.com', productId: 514 });
    await printImageBase64({ base64Image: 'AAAA', productId: 514 });
    await printImageUri({
      imageUri: 'https://example.com/a.png',
      productId: 514,
    });
    await printHtml({ html: '<p>Hi</p>', productId: 514 });
    await reset(514);
    await getErrorLogs();
    await clearErrorLogs();

    await sendRawData({
      productId: 514,
      text: `${commands.cash_drawer.cd_kick_2}\x19\xfa`,
      appendNewLine: false,
    });
    const sendRawMock = NativeUsbPrinter.sendRawData as jest.Mock;
    const sentBase64 = sendRawMock.mock.calls[0]?.[0] as string;
    expect(Array.from(Buffer.from(sentBase64, 'base64'))).toEqual([
      0x1b, 0x70, 0x00, 0x19, 0xfa,
    ]);
  });
});
