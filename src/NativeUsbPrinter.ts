import type { TurboModule } from 'react-native';
import { TurboModuleRegistry } from 'react-native';

/**
 * Motor de impressão usado para montar e enviar os comandos ESC/POS.
 * - 'custom' (padrão): comandos ESC/POS escritos e mantidos nesta lib.
 * - 'dantsu': delega para a lib DantSu/ESCPOS-ThermalPrinter-Android, uma opção
 *   de terceiros mais testada em campo, útil se `custom` não funcionar bem na
 *   sua impressora. Exige os parâmetros `printerDpi`/`printerWidthMm`/`printerCharsPerLine`
 *   para descrever a geometria da bobina; veja o README para detalhes e limitações
 *   (ex: `size` só tem 7 níveis em vez de 8 nesse motor).
 */
export type PrinterEngine = 'custom' | 'dantsu';

export interface DantsuEngineOptions {
  /**
   * Identificador único de sessão USB (`UsbDevice.deviceId` retornado por `getList()`).
   * Opcional: útil quando há duas ou mais impressoras idênticas (mesmo `productId`)
   * conectadas simultaneamente ao mesmo aparelho.
   */
  deviceId?: number;
  engine?: PrinterEngine;
  /** Usado apenas quando engine: 'dantsu'. Padrão: 203. */
  printerDpi?: number;
  /** Usado apenas quando engine: 'dantsu'. Padrão: 48 (impressoras de bobina 58mm). */
  printerWidthMm?: number;
  /** Usado apenas quando engine: 'dantsu'. Padrão: 32. */
  printerCharsPerLine?: number;
}

export interface PrintTextOptions extends DantsuEngineOptions {
  text: string;
  productId: number;
  /**
   * Multiplicador de tamanho do texto (largura e altura), de 1 (normal) a 8 (máximo).
   * 8x é o teto real do comando ESC/POS `GS !`; valores maiores são limitados a 8.
   * No motor `dantsu`, o teto é 7 (ver `PrinterEngine`).
   */
  size?: number;
  align?: 'left' | 'center' | 'right';
  encoding?: string;
  /**
   * Página de código ESC/POS (comando ESC t) a ser selecionada na impressora antes
   * de enviar o texto, e usada para codificar os bytes corretamente. Use os valores
   * de `codepages` (ex: `codepages.CP850`). Quando informado, tem prioridade sobre `encoding`.
   * Consulte o manual da sua impressora para saber qual página ela suporta/espera.
   */
  codepage?: number;
  bold?: boolean;
  font?: 'A' | 'B' | 'C';
  cut?: boolean;
  beep?: boolean;
  tailingLine?: boolean;
  underline?: boolean;
}

export interface UsbDeviceInfo {
  deviceName: string;
  deviceId: number;
  vendorId: number;
  productId: number;
  manufacturerName?: string;
  productName?: string;
}

export interface PrinterResult {
  success: boolean;
  message?: string;
}

export interface BarCodeOptions extends DantsuEngineOptions {
  text: string;
  width?: number;
  height?: number;
  productId: number;
}

export interface QrCodeOptions extends DantsuEngineOptions {
  text: string;
  size?: number;
  align?: 'left' | 'center' | 'right';
  productId: number;
}

export interface PrintImageBase64Options extends DantsuEngineOptions {
  base64Image: string;
  align?: 'left' | 'center' | 'right';
  pageWidth?: number;
  productId: number;
}

export interface PrintImageUriOptions extends DantsuEngineOptions {
  imageUri: string;
  align?: 'left' | 'center' | 'right';
  pageWidth?: number;
  productId: number;
}

export interface PrintHtmlOptions extends DantsuEngineOptions {
  html: string;
  align?: 'left' | 'center' | 'right';
  pageWidth?: number;
  htmlHeight?: number;
  productId: number;
}

export interface Spec extends TurboModule {
  getList(): UsbDeviceInfo[];
  printText(options: PrintTextOptions): Promise<PrinterResult>;
  printCut(
    tailingLine: boolean,
    beep: boolean,
    productId: number,
    engine?: PrinterEngine
  ): Promise<PrinterResult>;
  barCode(options: BarCodeOptions): Promise<PrinterResult>;
  qrCode(options: QrCodeOptions): Promise<PrinterResult>;
  sendRawData(data: string, productId: number): Promise<PrinterResult>;
  printImageBase64(options: PrintImageBase64Options): Promise<PrinterResult>;
  printImageUri(options: PrintImageUriOptions): Promise<PrinterResult>;
  printHtml(options: PrintHtmlOptions): Promise<PrinterResult>;
  reset(productId: number): Promise<PrinterResult>;
  getErrorLogs(): Promise<string>;
  clearErrorLogs(): Promise<boolean>;
}

const UsbPrinter = TurboModuleRegistry.getEnforcing<Spec>('UsbPrinter');
export default UsbPrinter;
