// textTo64Buffer.ts
// Conversão de comandos/texto ESC/POS para base64 sem depender de Buffer nativo
/* eslint-disable no-bitwise */

/**
 * Remove diacríticos apenas de texto comum, preservando intactos os bytes de
 * parâmetros binários de comandos ESC/POS (ex: ESC p m t1 t2 com \xfa = 250ms,
 * GS ! n, GS V m, ESC ! n, ESC t n, ESC d n, ESC B n t, etc.).
 */
function stripAccentsPreservingEscPos(input: string): string {
  const out: string[] = [];
  let i = 0;
  const len = input.length;

  while (i < len) {
    const b0 = input.charCodeAt(i);

    // Sequências ESC (0x1B) com parâmetros binários de tamanho fixo
    if (b0 === 0x1b && i + 1 < len) {
      const b1 = input.charCodeAt(i + 1);
      let paramBytes = 0;
      if (b1 === 0x70) {
        // ESC p m t1 t2 (pulso de gaveta)
        paramBytes = 3;
      } else if (b1 === 0x42 || b1 === 0x3f) {
        // ESC B n t (beep), ESC ? n m (hw_reset)
        paramBytes = 2;
      } else if (
        b1 === 0x21 || // ESC ! n
        b1 === 0x2d || // ESC - n
        b1 === 0x33 || // ESC 3 n
        b1 === 0x3d || // ESC = n
        b1 === 0x45 || // ESC E n
        b1 === 0x4d || // ESC M n
        b1 === 0x51 || // ESC Q n
        b1 === 0x61 || // ESC a n
        b1 === 0x64 || // ESC d n
        b1 === 0x6c || // ESC l n
        b1 === 0x74 // ESC t n
      ) {
        paramBytes = 1;
      }

      if (paramBytes > 0) {
        const end = Math.min(len, i + 2 + paramBytes);
        out.push(input.slice(i, end));
        i = end;
        continue;
      }
    }

    // Sequências GS (0x1D) com parâmetros binários de tamanho fixo
    if (b0 === 0x1d && i + 1 < len) {
      const b1 = input.charCodeAt(i + 1);
      if (b1 === 0x56 && i + 2 < len) {
        // GS V m (1 byte) ou GS V 65/66 n (2 bytes)
        const m = input.charCodeAt(i + 2);
        const extra = m === 0x41 || m === 0x42 ? 2 : 1;
        const end = Math.min(len, i + 2 + extra);
        out.push(input.slice(i, end));
        i = end;
        continue;
      }
      if (
        b1 === 0x21 || // GS ! n
        b1 === 0x48 || // GS H n
        b1 === 0x66 || // GS f n
        b1 === 0x68 || // GS h n
        b1 === 0x77 // GS w n
      ) {
        const end = Math.min(len, i + 3);
        out.push(input.slice(i, end));
        i = end;
        continue;
      }
    }

    // Caractere comum: remove diacríticos somente se for letra Unicode acentuada
    const ch = input[i]!;
    if (b0 >= 0x80) {
      const stripped = ch.normalize('NFD').replace(/[\u0300-\u036f]/g, '');
      out.push(stripped);
    } else {
      out.push(ch);
    }
    i++;
  }

  return out.join('');
}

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
  /**
   * Remove diacríticos de texto acentuado preservando parâmetros de comandos ESC/POS.
   * Defina como `false` para enviar payloads binários arbitrários sem qualquer alteração.
   * Padrão: `true`.
   */
  stripAccents?: boolean;
  /**
   * Anexa `\n` (0x0A) ao final do texto enviado. Defina como `false` para comandos
   * puros de controle (ex: abertura de gaveta) que não devem avançar papel.
   * Padrão: `true`.
   */
  appendNewLine?: boolean;
}

const defaultOptions: Required<PrinterOptions> = {
  beep: false,
  cut: false,
  tailingLine: false,
  stripAccents: true,
  appendNewLine: true,
};

export function textTo64Buffer(
  text1: string,
  opts: PrinterOptions = {}
): string {
  const options = { ...defaultOptions, ...opts };
  const bufferHelper = new SimpleBufferHelper();

  const processed = options.stripAccents
    ? stripAccentsPreservingEscPos(text1)
    : text1;
  const finalPayload = options.appendNewLine ? processed + '\n' : processed;
  bufferHelper.concat(encodeRawStringToBytes(finalPayload));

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
