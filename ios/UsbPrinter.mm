#import "UsbPrinter.h"

@implementation UsbPrinter
RCT_EXPORT_MODULE()

static NSDictionary *unsupportedPlatformResult(void) {
  return @{
    @"success": @NO,
    @"message": @"Impressão USB é suportada apenas no Android."
  };
}

- (NSArray<NSDictionary *> *)getList {
  return @[];
}

- (void)printText:(JS::NativeUsbPrinter::PrintTextOptions &)options
          resolve:(RCTPromiseResolveBlock)resolve
           reject:(RCTPromiseRejectBlock)reject {
  resolve(unsupportedPlatformResult());
}

- (void)printCut:(BOOL)tailingLine
            beep:(BOOL)beep
       productId:(double)productId
          engine:(NSString *)engine
         resolve:(RCTPromiseResolveBlock)resolve
          reject:(RCTPromiseRejectBlock)reject {
  resolve(unsupportedPlatformResult());
}

- (void)barCode:(JS::NativeUsbPrinter::BarCodeOptions &)options
        resolve:(RCTPromiseResolveBlock)resolve
         reject:(RCTPromiseRejectBlock)reject {
  resolve(unsupportedPlatformResult());
}

- (void)qrCode:(JS::NativeUsbPrinter::QrCodeOptions &)options
       resolve:(RCTPromiseResolveBlock)resolve
        reject:(RCTPromiseRejectBlock)reject {
  resolve(unsupportedPlatformResult());
}

- (void)sendRawData:(NSString *)data
          productId:(double)productId
            resolve:(RCTPromiseResolveBlock)resolve
             reject:(RCTPromiseRejectBlock)reject {
  resolve(unsupportedPlatformResult());
}

- (void)printImageBase64:(JS::NativeUsbPrinter::PrintImageBase64Options &)options
                 resolve:(RCTPromiseResolveBlock)resolve
                  reject:(RCTPromiseRejectBlock)reject {
  resolve(unsupportedPlatformResult());
}

- (void)printImageUri:(JS::NativeUsbPrinter::PrintImageUriOptions &)options
              resolve:(RCTPromiseResolveBlock)resolve
               reject:(RCTPromiseRejectBlock)reject {
  resolve(unsupportedPlatformResult());
}

- (void)printHtml:(JS::NativeUsbPrinter::PrintHtmlOptions &)options
          resolve:(RCTPromiseResolveBlock)resolve
           reject:(RCTPromiseRejectBlock)reject {
  resolve(unsupportedPlatformResult());
}

- (void)reset:(double)productId
      resolve:(RCTPromiseResolveBlock)resolve
       reject:(RCTPromiseRejectBlock)reject {
  resolve(unsupportedPlatformResult());
}

- (void)getErrorLogs:(RCTPromiseResolveBlock)resolve
              reject:(RCTPromiseRejectBlock)reject {
  resolve(@"");
}

- (void)clearErrorLogs:(RCTPromiseResolveBlock)resolve
                reject:(RCTPromiseRejectBlock)reject {
  resolve(@YES);
}

- (std::shared_ptr<facebook::react::TurboModule>)getTurboModule:
    (const facebook::react::ObjCTurboModule::InitParams &)params
{
    return std::make_shared<facebook::react::NativeUsbPrinterSpecJSI>(params);
}

@end
