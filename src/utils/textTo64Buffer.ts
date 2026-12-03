// textTo64Buffer.ts
// Conversão de comandos/texto ESC/POS para base64 sem depender de Buffer nativo
/* eslint-disable no-bitwise */

/**
 * Converte string de comandos/texto para Uint8Array preservando integralmente
 * bytes brutos (0x00..0xFF), sem corromper bytes >= 0x80 com codificação UTF-8.
 */
function encodeRawStringToBytes(text: string): Uint8Array {
  const bytes: number[] = [];
  for (let i = 0; i < text.length; i++) {
    const code = text.charCodeAt(i);
    if (code <= 0xff) {
      bytes.push(code);
    } else {
      // Caracteres fora da faixa de 1 byte são degradados para '?'
      bytes.push(0x3f);
    }
  }
  return new Uint8Array(bytes);
}

// Pequeno helper para concatenar Uint8Array
class SimpleBufferHelper {
  private buffers: Uint8Array[] = [];
  concat(buf: Uint8Array) {
    this.buffers.push(buf);
  }
  toBuffer(): Uint8Array {
    const total = this.buffers.reduce((acc, b) => acc + b.length, 0);
    const out = new Uint8Array(total);
    let offset = 0;
    for (const b of this.buffers) {
      out.set(b, offset);
      offset += b.length;
    }
    return out;
  }
}

function removerCaracteresEspeciais(texto: string): string {
  return texto
    .normalize('NFD') // Decompõe caracteres acentuados em base + diacrítico
    .replace(/[\u0300-\u036f]/g, ''); // Remove os diacríticos
}

type BufferLikeConstructor = {
  from(data: Uint8Array): { toString(encoding: 'base64'): string };
};

function uint8ToBase64(uint8: Uint8Array): string {
  const GlobalBuffer = (globalThis as { Buffer?: BufferLikeConstructor })
    .Buffer;
  if (GlobalBuffer) {
    return GlobalBuffer.from(uint8).toString('base64');
  }
  const chars =
    'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
  let output = '';
  let i = 0;
  while (i < uint8.length) {
    const c1 = uint8[i++]!;
    if (i === uint8.length) {
      output += chars.charAt(c1 >> 2);
      output += chars.charAt((c1 & 0x3) << 4);
      output += '==';
      break;
    }
    const c2 = uint8[i++]!;
    if (i === uint8.length) {
      output += chars.charAt(c1 >> 2);
      output += chars.charAt(((c1 & 0x3) << 4) | ((c2 & 0xf0) >> 4));
      output += chars.charAt((c2 & 0xf) << 2);
      output += '=';
      break;
    }
    const c3 = uint8[i++]!;
    output += chars.charAt(c1 >> 2);
    output += chars.charAt(((c1 & 0x3) << 4) | ((c2 & 0xf0) >> 4));
    output += chars.charAt(((c2 & 0xf) << 2) | ((c3 & 0xc0) >> 6));
    output += chars.charAt(c3 & 0x3f);
  }
  return output;
}

export interface PrinterOptions {
  beep?: boolean;
  cut?: boolean;
  tailingLine?: boolean;
}

const defaultOptions: Required<PrinterOptions> = {
  beep: false,
  cut: false,
  tailingLine: false,
};

export function textTo64Buffer(
  text1: string,
  opts: PrinterOptions = {}
): string {
  const options = { ...defaultOptions, ...opts };
  const fixAndroid = '\n';
  const bufferHelper = new SimpleBufferHelper();

  // Remove diacríticos de texto acentuado mantendo bytes ESC/POS intactos
  const text = removerCaracteresEspeciais(text1);
  bufferHelper.concat(encodeRawStringToBytes(text + fixAndroid));

  if (options.beep) {
    bufferHelper.concat(new Uint8Array([0x1b, 0x42, 0x03, 0x01]));
  }

  if (options.cut) {
    // ESC d n (alimenta papel até a lâmina) + GS V 1 (corte ESC/POS universal)
    const feedLines = options.tailingLine ? 5 : 3;
    bufferHelper.concat(
      new Uint8Array([0x1b, 0x64, feedLines, 0x1d, 0x56, 0x01])
    );
  } else if (options.tailingLine) {
    bufferHelper.concat(new Uint8Array([0x0a, 0x0a, 0x0a]));
  }

  return uint8ToBase64(bufferHelper.toBuffer());
}
