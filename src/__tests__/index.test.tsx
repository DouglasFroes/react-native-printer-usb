import { textTo64Buffer } from '../utils/textTo64Buffer';
import { codepages, commands } from '../utils/commands';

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
    // ESC @ (0x1b 0x40), GS V (0x1d 0x56), raw bytes 0x80 and 0x9f preserved as single bytes!
    expect(bytes.slice(0, 6)).toEqual([0x1b, 0x40, 0x1d, 0x56, 0x80, 0x9f]);
    const textPart = Buffer.from(bytes.slice(6)).toString('ascii');
    expect(textPart).toBe('Cafe Maca\n');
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

  it('generates valid GS ! custom text size commands', () => {
    expect(commands.text_format.txt_custom_size(1, 1)).toBe('\x1d\x21\x00');
    expect(commands.text_format.txt_custom_size(2, 2)).toBe('\x1d\x21\x11');
    expect(commands.text_format.txt_custom_size(8, 8)).toBe('\x1d\x21\x77');
    expect(() => commands.text_format.txt_custom_size(0, 1)).toThrow();
    expect(() => commands.text_format.txt_custom_size(9, 1)).toThrow();
  });
});
