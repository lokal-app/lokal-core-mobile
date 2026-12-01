import { NativeModule, requireNativeModule } from 'expo';

/** Test only: writes to Core's Log the way an SDK does. */
declare class CoreLogProbeModule extends NativeModule {
  d(message: string, forceLog: boolean): void;
  i(message: string, forceLog: boolean): void;
  w(message: string, forceLog: boolean): void;
  e(message: string, forceLog: boolean, tag: string | null, withError: boolean): void;
  nonFatal(message: string, extras: Record<string, string>): void;
  iFromBackground(message: string): void;
  jsonRoundTrip(value: Record<string, unknown>): { text: string; value: Record<string, unknown> };
}

export default requireNativeModule<CoreLogProbeModule>('CoreLogProbe');
