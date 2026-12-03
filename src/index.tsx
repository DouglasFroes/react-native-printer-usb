import UsbPrinter, {
  type PrintTextOptions,
  type BarCodeOptions,
  type QrCodeOptions,
  type PrintImageBase64Options,
  type PrintImageUriOptions,
  type PrintHtmlOptions,
  type DantsuEngineOptions,
  type PrinterEngine,
  type PrinterResult,
  type UsbDeviceInfo,
} from './NativeUsbPrinter';
import { textTo64Buffer } from './utils/textTo64Buffer';

export { codepages, commands } from './utils/commands';
export type {
  PrinterResult,
  UsbDeviceInfo,
  PrinterEngine,
  DantsuEngineOptions,
  PrintTextOptions,
  BarCodeOptions,
  QrCodeOptions,
  PrintImageBase64Options,
  PrintImageUriOptions,
  PrintHtmlOptions,
};

export interface PrinterOptionsRawData {
  text: string;
  productId: number;
  beep?: boolean;
  cut?: boolean;
  tailingLine?: boolean;
  /** Remove diacríticos preservando comandos ESC/POS. Defina `false` para bytes 100% puros. Padrão: `true`. */
  stripAccents?: boolean;
  /** Anexa `\n` ao final. Defina `false` para comandos de controle (ex: gaveta). Padrão: `true`. */
  appendNewLine?: boolean;
}

export function getList(): UsbDeviceInfo[] {
  return UsbPrinter.getList();
}

export async function printText(
  options: PrintTextOptions
): Promise<PrinterResult> {
  return UsbPrinter.printText(options);
}

export async function printCut(
  tailingLine: boolean,
  beep: boolean,
  productId: number,
  engine?: PrinterEngine
): Promise<PrinterResult> {
  return UsbPrinter.printCut(tailingLine, beep, productId, engine);
}

export async function barCode(options: BarCodeOptions): Promise<PrinterResult> {
  return UsbPrinter.barCode(options);
}

export async function qrCode(options: QrCodeOptions): Promise<PrinterResult> {
  return UsbPrinter.qrCode(options);
}

export async function sendRawData(
  data: PrinterOptionsRawData
): Promise<PrinterResult> {
  return UsbPrinter.sendRawData(
    textTo64Buffer(data.text, {
      beep: data.beep,
      cut: data.cut,
      tailingLine: data.tailingLine,
      stripAccents: data.stripAccents,
      appendNewLine: data.appendNewLine,
    }),
    data.productId
  );
}

export async function printImageBase64(
  options: PrintImageBase64Options
): Promise<PrinterResult> {
  return UsbPrinter.printImageBase64(options);
}

export async function printImageUri(
  options: PrintImageUriOptions
): Promise<PrinterResult> {
  return UsbPrinter.printImageUri(options);
}

export async function printHtml(
  options: PrintHtmlOptions
): Promise<PrinterResult> {
  return UsbPrinter.printHtml(options);
}

export async function reset(productId: number): Promise<PrinterResult> {
  return UsbPrinter.reset(productId);
}

export async function getErrorLogs(): Promise<string> {
  return UsbPrinter.getErrorLogs();
}

export async function clearErrorLogs(): Promise<boolean> {
  return UsbPrinter.clearErrorLogs();
}
