import { useEffect, useState } from 'react';
import {
  ActivityIndicator,
  SafeAreaView,
  ScrollView,
  StyleSheet,
  Text,
  TextInput,
  TouchableOpacity,
  View,
} from 'react-native';
import {
  barCode,
  clearErrorLogs,
  codepages,
  commands,
  getErrorLogs,
  getList,
  printCut,
  printHtml,
  printImageBase64,
  printImageUri,
  printText,
  qrCode,
  reset,
  sendRawData,
  type PrinterEngine,
  type PrinterResult,
  type UsbDeviceInfo,
} from 'react-native-printer-usb';
import { imageBase64 } from './img64';

type CodepageKey = keyof typeof codepages;
const CODEPAGE_KEYS: CodepageKey[] = [
  'CP850',
  'PC860',
  'WPC1252',
  'PC437',
  'PC858',
];

function AppButton({
  title,
  onPress,
  color,
  disabled,
  compact,
}: {
  title: string;
  onPress: () => void;
  color?: string;
  disabled?: boolean;
  compact?: boolean;
}) {
  return (
    <TouchableOpacity
      style={[
        styles.button,
        compact && styles.buttonCompact,
        color ? { backgroundColor: color } : {},
        disabled && styles.buttonDisabled,
      ]}
      onPress={onPress}
      activeOpacity={0.7}
      disabled={disabled}
    >
      <Text style={[styles.buttonText, compact && styles.buttonTextCompact]}>
        {title}
      </Text>
    </TouchableOpacity>
  );
}

function DeviceCard({
  device,
  selected,
  onSelect,
}: {
  device: UsbDeviceInfo;
  selected: boolean;
  onSelect: () => void;
}) {
  return (
    <View
      style={[
        styles.deviceCard,
        selected && styles.deviceCardSelected,
        selected && styles.deviceCardShadow,
      ]}
    >
      <Text style={styles.deviceTitle}>
        {device.productName || device.deviceName}
      </Text>
      <View style={styles.deviceInfoRow}>
        <Text style={styles.deviceInfoLabel}>Vendor ID:</Text>
        <Text style={styles.deviceValue}>{device.vendorId}</Text>
      </View>
      <View style={styles.deviceInfoRow}>
        <Text style={styles.deviceInfoLabel}>Product ID:</Text>
        <Text style={styles.deviceValue}>{device.productId}</Text>
      </View>
      <View style={styles.deviceInfoRow}>
        <Text style={styles.deviceInfoLabel}>Device ID:</Text>
        <Text style={styles.deviceValue}>{device.deviceId}</Text>
      </View>
      {device.manufacturerName ? (
        <View style={styles.deviceInfoRow}>
          <Text style={styles.deviceInfoLabel}>Fabricante:</Text>
          <Text style={styles.deviceValue}>{device.manufacturerName}</Text>
        </View>
      ) : null}
      <View style={styles.selectButtonWrapper}>
        <AppButton
          title={selected ? 'Selecionado' : 'Selecionar'}
          onPress={onSelect}
          color={selected ? '#1976d2' : '#757575'}
          disabled={selected}
          compact
        />
      </View>
    </View>
  );
}

export default function App() {
  const [devices, setDevices] = useState<UsbDeviceInfo[]>([]);
  const [loading, setLoading] = useState(false);
  const [printResult, setPrintResult] = useState<string | null>(null);
  const [selectedProductId, setSelectedProductId] = useState<number | null>(
    null
  );

  // Configurações v2.0.0
  const [engine, setEngine] = useState<PrinterEngine>('custom');
  const [rollMm, setRollMm] = useState<58 | 80>(80);
  const [codepageKey, setCodepageKey] = useState<CodepageKey>('CP850');

  const [textToPrint, setTextToPrint] = useState<string>(
    'Olá, mundo! Café Maçã Pão Çãõé'
  );
  const [codeValue, setCodeValue] = useState<string>('7891234567890');
  const [htmlToPrint, setHtmlToPrint] = useState<string>('');
  const [htmlToHeight, setHtmlToHeight] = useState<string>('');
  const [errorLogs, setErrorLogs] = useState<string | null>(null);

  const engineOptions =
    engine === 'dantsu'
      ? {
          engine,
          printerDpi: 203,
          printerWidthMm: rollMm === 80 ? 72 : 48,
          printerCharsPerLine: rollMm === 80 ? 48 : 32,
        }
      : { engine };

  const formatResult = (okLabel: string, result: PrinterResult) =>
    result.success
      ? okLabel
      : `Erro: ${result.message || 'Falha desconhecida'}`;

  const runWithSelectedDevice = async (
    actionLabel: string,
    fn: (productId: number) => Promise<PrinterResult>
  ) => {
    if (selectedProductId == null) {
      setPrintResult('Selecione um dispositivo USB primeiro.');
      return;
    }
    setLoading(true);
    try {
      const result = await fn(selectedProductId);
      setPrintResult(formatResult(actionLabel, result));
    } catch (e: any) {
      setPrintResult(`Erro inesperado: ${e?.message || String(e)}`);
    } finally {
      setLoading(false);
    }
  };

  const refreshDevices = () => {
    setLoading(true);
    try {
      const list = getList();
      setDevices(list);
      if (list.length > 0 && selectedProductId == null) {
        setSelectedProductId(list[0]!.productId);
      }
    } catch {
      setDevices([]);
    }
    setLoading(false);
  };

  const handlePrint = () =>
    runWithSelectedDevice(
      `Texto impresso (${engine} / ${codepageKey})!`,
      (productId) =>
        printText({
          ...engineOptions,
          text: `${textToPrint}\nMotor: ${engine} | Bobina: ${rollMm}mm | ${codepageKey}`,
          align: 'center',
          bold: true,
          size: 1,
          codepage: codepages[codepageKey],
          productId,
          cut: true,
          beep: false,
          tailingLine: true,
        })
    );

  const handleFullReceipt = () =>
    runWithSelectedDevice('Cupom completo impresso!', async (productId) => {
      const hr =
        rollMm === 58
          ? commands.horizontal_line.hr3_58mm
          : commands.horizontal_line.hr3_80mm;

      const r1 = await printText({
        ...engineOptions,
        text: 'CAFETERIA CENTRAL',
        align: 'center',
        bold: true,
        size: 2,
        codepage: codepages[codepageKey],
        productId,
      });
      if (!r1.success) return r1;

      const r2 = await printText({
        ...engineOptions,
        text: `${hr}\n1x Café Expresso         R$ 8,00\n1x Pão de Queijo         R$ 7,00\n${hr}\nTOTAL:                  R$ 15,00`,
        align: 'left',
        codepage: codepages[codepageKey],
        productId,
      });
      if (!r2.success) return r2;

      const r3 = await qrCode({
        ...engineOptions,
        text: `https://example.com/pedido/${Date.now()}`,
        size: 6,
        align: 'center',
        productId,
      });
      if (!r3.success) return r3;

      return printCut(true, false, productId, engine);
    });

  const handlePrintCut = () =>
    runWithSelectedDevice('Corte realizado!', (productId) =>
      printCut(true, true, productId, engine)
    );

  const handleBarCode = () =>
    runWithSelectedDevice('Código de barras impresso!', (productId) =>
      barCode({
        ...engineOptions,
        text: codeValue,
        width: 2,
        height: 80,
        productId,
      })
    );

  const handleQrCode = () =>
    runWithSelectedDevice('QR Code impresso!', (productId) =>
      qrCode({
        ...engineOptions,
        text: codeValue,
        size: 6,
        align: 'center',
        productId,
      })
    );

  const handleReset = () =>
    runWithSelectedDevice('Reset executado!', (productId) => reset(productId));

  const handlePrintImageBase64 = () =>
    runWithSelectedDevice('Imagem (base64) impressa!', (productId) =>
      printImageBase64({
        ...engineOptions,
        base64Image: imageBase64,
        align: 'center',
        pageWidth: rollMm,
        productId,
      })
    );

  const handlePrintImageUri = () =>
    runWithSelectedDevice('Imagem (URI) impressa!', (productId) =>
      printImageUri({
        ...engineOptions,
        imageUri: 'https://avatars.githubusercontent.com/u/194425997',
        align: 'center',
        pageWidth: rollMm,
        productId,
      })
    );

  const handlePrintHtml = () => {
    const html =
      htmlToPrint ||
      `<!DOCTYPE html>
<html lang="pt-br">
<body style="font-family: monospace; margin: 0; padding: 8px; background: #fff; color: #000;">
  <div style="text-align: center; font-size: 22px; font-weight: bold; margin-bottom: 8px;">
    Estacionamento
  </div>
  <div style="border-top: 1px dashed #000; margin: 8px 0;"></div>
  <div style="font-size: 16px; margin-bottom: 4px;">
    <b>Ticket:</b> ${Date.now()}
  </div>
  <div style="font-size: 16px; margin-bottom: 4px;">
    <b>Pagamento:</b> PIX / Dinheiro
  </div>
  <div style="border-top: 1px dashed #000; margin: 8px 0;"></div>
  <div style="text-align: right; font-size: 18px; font-weight: bold;">
    Valor Carro: R$ 15,00
  </div>
  <div style="text-align: right; font-size: 14px;">
    Data: ${new Date().toLocaleDateString('pt-BR')}
  </div>
  <div style="border-top: 1px dashed #000; margin: 10px 0;"></div>
  <div style="text-align: center; font-size: 14px;">
    ********** OBRIGADO **********
  </div>
</body>
</html>`;

    const parsedHeight = parseInt(htmlToHeight, 10);
    return runWithSelectedDevice('HTML impresso!', (productId) =>
      printHtml({
        ...engineOptions,
        html,
        align: 'center',
        pageWidth: rollMm,
        htmlHeight:
          !Number.isNaN(parsedHeight) && parsedHeight > 0
            ? parsedHeight
            : undefined,
        productId,
      })
    );
  };

  const handleSendRawData = () =>
    runWithSelectedDevice('RAW enviado com sucesso!', (productId) => {
      const hr =
        rollMm === 58
          ? commands.horizontal_line.hr3_58mm
          : commands.horizontal_line.hr3_80mm;

      const textPrint =
        `${commands.hardware.hw_init}` +
        `${commands.text_format.txt_align_ct}${commands.text_format.txt_font_a}${commands.text_format.txt_bold_on}` +
        `TESTE RAW v2.0.0${commands.text_format.txt_bold_off}\n` +
        `${hr}\n` +
        `${commands.text_format.txt_align_lt}${commands.text_format.txt_font_b}Fonte B - Linha de teste\n` +
        `${commands.text_format.txt_font_a}Cafe Maca C N u\n`;

      return sendRawData({
        productId,
        text: textPrint,
        cut: true,
        tailingLine: true,
      });
    });

  const handleOpenCashDrawer = () =>
    runWithSelectedDevice('Pulso de gaveta enviado!', (productId) =>
      sendRawData({
        productId,
        text: `${commands.cash_drawer.cd_kick_2}\x19\xfa`,
        appendNewLine: false,
      })
    );

  const handleLoadLogs = async () => {
    setLoading(true);
    try {
      const logs = await getErrorLogs();
      setErrorLogs(logs || '(Nenhum erro registrado)');
    } finally {
      setLoading(false);
    }
  };

  const handleClearLogs = async () => {
    setLoading(true);
    try {
      await clearErrorLogs();
      setErrorLogs('(Logs limpos)');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    refreshDevices();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  return (
    <SafeAreaView style={styles.safeArea}>
      {loading && (
        <View style={styles.loadingOverlay}>
          <ActivityIndicator size="large" color="#1976d2" />
        </View>
      )}

      <ScrollView
        style={styles.scroll}
        contentContainerStyle={styles.container}
      >
        <Text style={styles.title}>Impressora USB v2.0.0</Text>

        {/* Seção de dispositivos USB */}
        <View style={styles.sectionHeader}>
          <Text style={styles.sectionTitle}>Dispositivos USB</Text>
          <AppButton
            title={loading ? 'Buscando...' : 'Buscar USB'}
            onPress={refreshDevices}
            disabled={loading}
            color="#1976d2"
            compact
          />
        </View>

        <ScrollView
          horizontal
          style={styles.deviceList}
          contentContainerStyle={styles.deviceListContent}
        >
          {devices.length === 0 && (
            <Text style={styles.noDevice}>Nenhum dispositivo encontrado</Text>
          )}
          {devices.map((d) => (
            <DeviceCard
              key={`${d.deviceId}-${d.productId}`}
              device={d}
              selected={selectedProductId === d.productId}
              onSelect={() => setSelectedProductId(d.productId)}
            />
          ))}
        </ScrollView>

        {/* Configurações: Motor, Bobina e Codepage */}
        <View style={styles.containerBlock}>
          <Text style={styles.inputLabel}>Motor de Impressão</Text>
          <View style={styles.chipRow}>
            {(['custom', 'dantsu'] as PrinterEngine[]).map((eng) => (
              <TouchableOpacity
                key={eng}
                style={[styles.chip, engine === eng && styles.chipActive]}
                onPress={() => setEngine(eng)}
              >
                <Text
                  style={[
                    styles.chipText,
                    engine === eng && styles.chipTextActive,
                  ]}
                >
                  {eng}
                </Text>
              </TouchableOpacity>
            ))}
          </View>

          <Text style={styles.inputLabel}>Largura da Bobina</Text>
          <View style={styles.chipRow}>
            {([58, 80] as const).map((mm) => (
              <TouchableOpacity
                key={mm}
                style={[styles.chip, rollMm === mm && styles.chipActive]}
                onPress={() => setRollMm(mm)}
              >
                <Text
                  style={[
                    styles.chipText,
                    rollMm === mm && styles.chipTextActive,
                  ]}
                >
                  {mm}mm ({mm === 58 ? '384px' : '576px'})
                </Text>
              </TouchableOpacity>
            ))}
          </View>

          <Text style={styles.inputLabel}>Codepage (Acentos)</Text>
          <View style={styles.chipRow}>
            {CODEPAGE_KEYS.map((key) => (
              <TouchableOpacity
                key={key}
                style={[styles.chip, codepageKey === key && styles.chipActive]}
                onPress={() => setCodepageKey(key)}
              >
                <Text
                  style={[
                    styles.chipText,
                    codepageKey === key && styles.chipTextActive,
                  ]}
                >
                  {key} ({codepages[key]})
                </Text>
              </TouchableOpacity>
            ))}
          </View>
        </View>

        {/* Campos de entrada */}
        <View style={styles.containerBlock}>
          <Text style={styles.inputLabel}>Texto para imprimir</Text>
          <TextInput
            style={styles.textInput}
            value={textToPrint}
            onChangeText={setTextToPrint}
            placeholder="Digite o texto a ser impresso"
            returnKeyType="done"
          />
          <Text style={styles.inputLabel}>Valor Barcode / QR Code</Text>
          <TextInput
            style={styles.textInput}
            value={codeValue}
            onChangeText={setCodeValue}
            placeholder="Ex: 7891234567890"
            returnKeyType="done"
          />
          <Text style={styles.inputLabel}>
            Altura do HTML em px (vazio = automático)
          </Text>
          <TextInput
            style={styles.textInput}
            value={htmlToHeight}
            onChangeText={setHtmlToHeight}
            placeholder="Automático (deixe vazio)"
            keyboardType="numeric"
            returnKeyType="done"
          />
          <Text style={styles.inputLabel}>HTML customizado (opcional)</Text>
          <TextInput
            style={styles.htmlInput}
            value={htmlToPrint}
            onChangeText={setHtmlToPrint}
            placeholder="Cole HTML aqui ou deixe vazio para usar o ticket padrão"
            multiline
            textAlignVertical="top"
          />
        </View>

        {printResult && (
          <Text
            style={[
              styles.result,
              printResult.startsWith('Erro') ? styles.error : styles.success,
            ]}
          >
            {printResult}
          </Text>
        )}

        {/* Botões de ações */}
        <View style={styles.buttonRow}>
          <AppButton
            title="Imprimir Texto"
            onPress={handlePrint}
            color="#388e3c"
          />
          <AppButton
            title="Cupom Completo"
            onPress={handleFullReceipt}
            color="#2e7d32"
          />
          <AppButton title="Cortar" onPress={handlePrintCut} color="#ff9800" />
          <AppButton
            title="Código de Barras"
            onPress={handleBarCode}
            color="#6a1b9a"
          />
          <AppButton title="QR Code" onPress={handleQrCode} color="#0288d1" />
          <AppButton
            title="Imagem Base64"
            onPress={handlePrintImageBase64}
            color="#009688"
          />
          <AppButton
            title="Imagem URI"
            onPress={handlePrintImageUri}
            color="#689f38"
          />
          <AppButton title="HTML" onPress={handlePrintHtml} color="#f44336" />
          <AppButton title="RAW" onPress={handleSendRawData} color="#607d8b" />
          <AppButton
            title="Abrir Gaveta"
            onPress={handleOpenCashDrawer}
            color="#5d4037"
          />
          <AppButton title="Reset" onPress={handleReset} color="#b71c1c" />
        </View>

        {/* Diagnóstico e Logs */}
        <View style={styles.containerBlock}>
          <Text style={styles.sectionTitle}>Diagnóstico (Logs Nativos)</Text>
          <View style={styles.buttonRow}>
            <AppButton
              title="Ver Logs"
              onPress={handleLoadLogs}
              color="#455a64"
              compact
            />
            <AppButton
              title="Limpar Logs"
              onPress={handleClearLogs}
              color="#9e9e9e"
              compact
            />
          </View>
          {errorLogs !== null && (
            <View style={styles.logsBox}>
              <Text style={styles.logsText} selectable>
                {errorLogs}
              </Text>
            </View>
          )}
        </View>
      </ScrollView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  safeArea: {
    flex: 1,
    backgroundColor: '#f5f6fa',
  },
  scroll: {
    flex: 1,
  },
  container: {
    alignItems: 'center',
    padding: 16,
    paddingBottom: 40,
  },
  loadingOverlay: {
    position: 'absolute',
    top: 0,
    left: 0,
    right: 0,
    bottom: 0,
    backgroundColor: 'rgba(255,255,255,0.6)',
    zIndex: 10,
    alignItems: 'center',
    justifyContent: 'center',
  },
  title: {
    fontSize: 24,
    fontWeight: 'bold',
    color: '#222',
    marginTop: 8,
    marginBottom: 14,
  },
  sectionHeader: {
    width: '100%',
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    marginBottom: 6,
  },
  sectionTitle: {
    fontSize: 17,
    fontWeight: 'bold',
    color: '#333',
    marginBottom: 8,
  },
  chipRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    gap: 8,
    marginBottom: 12,
  },
  chip: {
    paddingHorizontal: 12,
    paddingVertical: 7,
    borderRadius: 16,
    borderWidth: 1,
    borderColor: '#b0bec5',
    backgroundColor: '#fff',
  },
  chipActive: {
    backgroundColor: '#1976d2',
    borderColor: '#1976d2',
  },
  chipText: {
    color: '#333',
    fontWeight: '600',
    fontSize: 13,
  },
  chipTextActive: {
    color: '#fff',
  },
  buttonRow: {
    flexDirection: 'row',
    flexWrap: 'wrap',
    marginVertical: 10,
    alignItems: 'center',
    justifyContent: 'center',
    gap: 8,
  },
  button: {
    minWidth: 155,
    height: 42,
    paddingHorizontal: 14,
    borderRadius: 21,
    alignItems: 'center',
    justifyContent: 'center',
  },
  buttonCompact: {
    minWidth: 110,
    height: 36,
    paddingHorizontal: 12,
  },
  buttonText: {
    color: '#fff',
    fontWeight: 'bold',
    fontSize: 14,
  },
  buttonTextCompact: {
    fontSize: 13,
  },
  buttonDisabled: {
    opacity: 0.5,
  },
  result: {
    width: '100%',
    marginVertical: 8,
    fontSize: 15,
    fontWeight: 'bold',
    padding: 10,
    borderRadius: 8,
    textAlign: 'center',
  },
  error: {
    color: '#c62828',
    backgroundColor: '#ffebee',
    borderColor: '#c62828',
    borderWidth: 1,
  },
  success: {
    color: '#2e7d32',
    backgroundColor: '#e8f5e9',
    borderColor: '#2e7d32',
    borderWidth: 1,
  },
  deviceList: {
    width: '100%',
    marginBottom: 14,
  },
  deviceListContent: {
    paddingVertical: 4,
    alignItems: 'center',
  },
  noDevice: {
    marginVertical: 14,
    color: '#888',
    fontSize: 15,
  },
  deviceCard: {
    marginRight: 12,
    padding: 14,
    borderWidth: 1,
    borderRadius: 12,
    borderColor: '#b0bec5',
    backgroundColor: '#fff',
    width: 280,
  },
  deviceCardSelected: {
    borderColor: '#1976d2',
    backgroundColor: '#e3f2fd',
  },
  deviceCardShadow: {
    shadowColor: '#1976d2',
    shadowOpacity: 0.18,
    shadowRadius: 8,
    elevation: 4,
  },
  deviceTitle: {
    fontSize: 16,
    fontWeight: 'bold',
    color: '#1976d2',
    marginBottom: 6,
    textAlign: 'center',
  },
  deviceInfoRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    marginBottom: 2,
  },
  deviceInfoLabel: {
    fontSize: 14,
    color: '#333',
    fontWeight: '600',
  },
  deviceValue: {
    fontWeight: 'bold',
    color: '#222',
    fontSize: 14,
  },
  selectButtonWrapper: {
    marginTop: 10,
    alignItems: 'flex-end',
  },
  textInput: {
    width: '100%',
    height: 42,
    paddingHorizontal: 12,
    marginBottom: 10,
    borderRadius: 8,
    borderWidth: 1,
    borderColor: '#cfd8dc',
    backgroundColor: '#fff',
    color: '#222',
  },
  htmlInput: {
    width: '100%',
    height: 110,
    padding: 10,
    borderRadius: 8,
    borderWidth: 1,
    borderColor: '#cfd8dc',
    backgroundColor: '#fff',
    color: '#222',
  },
  containerBlock: {
    width: '100%',
    marginBottom: 12,
  },
  inputLabel: {
    marginBottom: 6,
    fontWeight: '600',
    color: '#333',
    fontSize: 14,
  },
  logsBox: {
    width: '100%',
    backgroundColor: '#1e1e1e',
    borderRadius: 8,
    padding: 12,
    marginTop: 6,
  },
  logsText: {
    color: '#d4d4d4',
    fontFamily: 'monospace',
    fontSize: 12,
  },
});
