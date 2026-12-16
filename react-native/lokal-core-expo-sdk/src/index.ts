import { NativeModule, requireNativeModule } from 'expo';

/** An error Core passed to the logger. */
export type LokalLogError = {
  /** The error's class name, or null when it has none. */
  type: string | null;
  message: string | null;
  /** The error as text: its type and message. */
  description: string;
  stack: string | null;
};

/** A debug, info or warning line. */
export type LokalLoggerMessageCall = {
  /** The caller's own label for the line, such as the part of the SDK it's from, or null when it gave none. */
  tag: string | null;
  /** True when the SDK asks for this line to be kept even if the app filters its level. */
  forceLog: boolean;
  message: string;
};

/** An error line. */
export type LokalLoggerErrorCall = LokalLoggerMessageCall & {
  error: LokalLogError | null;
};

/** A `nonFatal` call: something the app should report to its crash or error service. */
export type LokalLoggerNonFatalCall = {
  error: LokalLogError;
  extras: Record<string, string>;
  message: string;
};

/** Stops a listener. */
export type LokalSubscription = { remove(): void };

/** A permission Core checks and asks for, on Android and iOS. */
export type Permission = 'MICROPHONE' | 'NOTIFICATIONS' | 'FULL_SCREEN';

/**
 * Where a permission stands: GRANTED; DENIED (not granted, and the user can turn it on: `requestPermission` offers the
 * OS dialog or a settings page, whichever applies); or UNAVAILABLE (the app isn't set up for it, so nothing can grant
 * it: Android's manifest doesn't list it, or on iOS the Core module that answers it or its Info.plist purpose string
 * is missing. A fix in the app's build, not something to ask the user).
 */
export type PermissionState = 'GRANTED' | 'DENIED' | 'UNAVAILABLE';

/**
 * The settings FULL_SCREEN's steps open, with the English labels on the phone: ANDROID_FULL_SCREEN_INTENTS, "Allow
 * full screen intents" (Android 14 and newer); XIAOMI_SHOW_ON_LOCK_SCREEN, "Show on Lock screen" in the app's "Other
 * permissions" (Xiaomi, Redmi, POCO); VIVO_LOCK_SCREEN_DISPLAY, "Lock screen display" in i Manager (vivo, iQOO).
 */
export type FullScreenSetting = 'ANDROID_FULL_SCREEN_INTENTS' | 'XIAOMI_SHOW_ON_LOCK_SCREEN' | 'VIVO_LOCK_SCREEN_DISPLAY';

/** The OS's own page for the app, which lists its permissions together: the microphone's and notifications' are there. */
export type AppSettings = 'APP_SETTINGS';

/** The settings a step of permission [P] can open: each permission has its own, so a step never carries another's. */
export type PermissionSettingOf<P extends Permission> = P extends 'FULL_SCREEN' ? FullScreenSetting : AppSettings;

/**
 * What the user can do next for permission [P], handed to the app before Core does anything. One of two shapes, told
 * apart by [action]: SHOW_DIALOG, where Core shows the OS dialog; or OPEN_SETTINGS, where Core opens the page of
 * [setting] for the user to turn it on. Core knows that setting is off, except for a Xiaomi or vivo switch it couldn't
 * read, which may already be on. Without [P], a step of any permission: checking [permission] narrows [setting].
 */
export type PermissionStep<P extends Permission = Permission> = P extends Permission
  ? { permission: P; action: 'SHOW_DIALOG' } | { permission: P; action: 'OPEN_SETTINGS'; setting: PermissionSettingOf<P> }
  : never;

// Each event also carries the handle of the logger it's for.
type Tagged<T> = T & { handle: string };

type LoggerEvents = {
  callD: (call: Tagged<LokalLoggerMessageCall>) => void;
  callI: (call: Tagged<LokalLoggerMessageCall>) => void;
  callW: (call: Tagged<LokalLoggerMessageCall>) => void;
  callE: (call: Tagged<LokalLoggerErrorCall>) => void;
  callNonFatal: (call: Tagged<LokalLoggerNonFatalCall>) => void;
};

declare class LokalCoreLoggerModule extends NativeModule<LoggerEvents> {
  create(): string;
  destroy(handle: string): void;
}

/** A question an SDK's native code asks JS, by its key. */
type JsQuestionEvent = { key: string; callId: string; payload: Record<string, unknown> };

declare class LokalCoreModule extends NativeModule<{ onJsQuestion(event: JsQuestionEvent): void }> {
  setLogger(handle: string | null): void;
  setAppLinesPrinted(printed: boolean): void;
  setJsAnswerer(key: string, set: boolean): boolean;
  /** [dataJson] is the answer as JSON text ([bridgeJsonText]). */
  answerJsQuestion(key: string, callId: string, dataJson: string): boolean;
  failJsQuestion(key: string, callId: string, message: string): boolean;
  permissionState(permission: Permission): Promise<PermissionState>;
  /** The step a request would take, as JSON text, or null. */
  permissionNextStep(permission: Permission): Promise<string | null>;
  /** Takes the step (JSON text) and gives the state afterwards. */
  permissionTakeStep(step: string): Promise<PermissionState>;
  isDeviceLocked(): boolean;
  requestUnlock(): Promise<boolean>;
}

function stepFrom<P extends Permission>(json: string | null): PermissionStep<P> | null {
  return json == null ? null : (JSON.parse(json) as PermissionStep<P>);
}

/** One of the package's native modules. An app built without it fails here, saying how that happens. */
function nativeModule<T>(name: string): T {
  try {
    return requireNativeModule<T>(name);
  } catch (error) {
    throw new Error(
      `@lokal-dev/react-native-core: its native module ${name} isn't in this build of the app. ` +
        'The package has native code, so it needs a build of the app made after it was installed ' +
        '(npx expo prebuild, then a native build), and can\'t run in Expo Go. ' +
        'On iOS, check that pod install lists LokalReactNativeCore. ' +
        `(${error instanceof Error ? error.message : String(error)})`,
    );
  }
}

const loggerModule = nativeModule<LokalCoreLoggerModule>('LokalCoreLogger');
const coreModule = nativeModule<LokalCoreModule>('LokalCore');

/**
 * A logger written in JS, for every Lokal SDK in the app.
 * Make one with `create()`, add a listener for each level you want, then pass it to `LokalCore.setLogger`.
 */
export class LokalLogger {
  private constructor(
    /** @internal The native logger this one stands for. */
    readonly handle: string,
  ) {}

  static create(): LokalLogger {
    return new LokalLogger(loggerModule.create());
  }

  /** Frees the native logger. If it's the installed one, logging stops. */
  destroy(): void {
    loggerModule.destroy(this.handle);
  }

  /** Calls [listener] with each debug line. */
  onDebug(listener: (call: LokalLoggerMessageCall) => void): LokalSubscription {
    return this.listen('callD', ({ tag, forceLog, message }) => listener({ tag: tag ?? null, forceLog, message }));
  }

  /** Calls [listener] with each info line. */
  onInfo(listener: (call: LokalLoggerMessageCall) => void): LokalSubscription {
    return this.listen('callI', ({ tag, forceLog, message }) => listener({ tag: tag ?? null, forceLog, message }));
  }

  /** Calls [listener] with each warning line. */
  onWarn(listener: (call: LokalLoggerMessageCall) => void): LokalSubscription {
    return this.listen('callW', ({ tag, forceLog, message }) => listener({ tag: tag ?? null, forceLog, message }));
  }

  /** Calls [listener] with each error line. */
  onError(listener: (call: LokalLoggerErrorCall) => void): LokalSubscription {
    return this.listen('callE', ({ error, tag, forceLog, message }) =>
      listener({ error: error ?? null, tag: tag ?? null, forceLog, message }),
    );
  }

  /** Calls [listener] with each non-fatal: something the app should report to its crash or error service. */
  onNonFatal(listener: (call: LokalLoggerNonFatalCall) => void): LokalSubscription {
    return this.listen('callNonFatal', ({ error, extras, message }) => listener({ error, extras, message }));
  }

  // Every logger shares the module's events; each listener takes only its own logger's.
  private listen<E extends keyof LoggerEvents>(event: E, listener: LoggerEvents[E]): LokalSubscription {
    const own = ((call: { handle: string }) => {
      if (call.handle === this.handle) (listener as (call: { handle: string }) => void)(call);
    }) as LoggerEvents[E];
    return loggerModule.addListener(event, own);
  }
}

/**
 * For Lokal SDK packages: JS objects for native objects held by ID (native's `JsObjects`), such as an SDK's calls. One
 * JS object per ID, made on first sight, until native says the ID is released.
 */
export class JsObjectCache<T> {
  private readonly objects = new Map<string, T>();

  /** The object for [id], if JS has one. */
  get(id: string): T | undefined {
    return this.objects.get(id);
  }

  /** The object for [id]: the one JS already has, else [create]'s. */
  getOrCreate(id: string, create: () => T): T {
    let value = this.objects.get(id);
    if (value === undefined) {
      value = create();
      this.objects.set(id, value);
    }
    return value;
  }

  /** Native released [id]: drops its object. */
  release(id: string): void {
    this.objects.delete(id);
  }
}

/**
 * For Lokal SDK packages: a JS value as JSON text, to pass to a native function in place of the object. Expo's Android
 * converter can't take a null nested inside an object (`{ metadata: { offer_id: null } }`), and text keeps backend
 * JSON exactly as it arrived. Native takes a string and parses it. Undefined goes as `null`.
 */
export function bridgeJsonText(value: unknown): string {
  return JSON.stringify(value === undefined ? null : value);
}

/** Answers one kind of an SDK's questions: JS's data, or null for none. Throwing tells native it failed. */
export type QuestionAnswerer<P> = (payload: P) => Promise<Record<string, unknown> | null>;

// The SDKs' answerers, by question key. One listener on Core's module serves them all.
const answerers = new Map<string, QuestionAnswerer<never>>();
let questionListener: LokalSubscription | null = null;

async function answerQuestion({ key, callId, payload }: JsQuestionEvent): Promise<void> {
  try {
    const answerer = answerers.get(key) as QuestionAnswerer<unknown> | undefined;
    if (!answerer) throw new Error(`Nothing answers ${key}.`);
    coreModule.answerJsQuestion(key, callId, bridgeJsonText(await answerer(payload)));
  } catch (error) {
    coreModule.failJsQuestion(key, callId, error instanceof Error ? `${error.name}: ${error.message}` : String(error));
  }
}

/** What Core offers every Lokal SDK in the app. */
export const LokalCore = {
  /** Sets the logger every Lokal SDK writes to. Null stops logging. Throws if the logger was destroyed. */
  setLogger(logger: LokalLogger | null): void {
    coreModule.setLogger(logger?.handle ?? null);
  },

  /**
   * Whether the lines the app's own native code logs through Core's `Log`, the ones no Lokal SDK logged, reach the
   * logger: true until set. With false they go to log listeners only, errors too, so a tool that collects logs still shows them
   * and Logcat or Xcode's console doesn't. A non-fatal is still reported. SDK lines are unchanged.
   */
  setAppLinesPrinted(printed: boolean): void {
    coreModule.setAppLinesPrinted(printed);
  },

  /**
   * For Lokal SDK packages: answers the SDK's native questions with [key], such as `calling.connectRequest`, which its
   * native code asks through Core's `JsQuestions`. Native waits for this before it asks. Null stops answering: native
   * then hears that JS has no function. Returns false when no native code asks [key].
   */
  answerQuestions<P>(key: string, answerer: QuestionAnswerer<P> | null): boolean {
    if (answerer) answerers.set(key, answerer as QuestionAnswerer<never>);
    else answerers.delete(key);
    if (answerers.size > 0 && !questionListener) questionListener = coreModule.addListener('onJsQuestion', answerQuestion);
    if (answerers.size === 0 && questionListener) {
      questionListener.remove();
      questionListener = null;
    }
    return coreModule.setJsAnswerer(key, answerer != null);
  },

  /** [permission]'s state now, without asking. */
  permissionState(permission: Permission): Promise<PermissionState> {
    return coreModule.permissionState(permission);
  },

  /**
   * Takes the one step [permission] needs next, the OS dialog or a settings page, and gives the state once the user is
   * done with it: GRANTED when everything's on, DENIED when something's still off (the next call offers what's left),
   * or UNAVAILABLE when the app isn't set up for it. With nothing to do, gives the state at once. Call it after the
   * user chose to, such as with a tap, since the step can be a settings page. It never takes more than one step.
   *
   * With [onStep], Core asks first: it calls [onStep] once with the step it's about to take, and takes it only when
   * that gives true. Show your own education there and give the user's answer. The step's setting is one of
   * [permission]'s own. One dialog or page shows at a time for every Lokal SDK and the app.
   */
  async requestPermission<P extends Permission>(
    permission: P,
    onStep?: (step: PermissionStep<P>) => boolean | Promise<boolean>,
  ): Promise<PermissionState> {
    const step = stepFrom<P>(await coreModule.permissionNextStep(permission));
    if (step == null || (onStep != null && !(await onStep(step)))) return coreModule.permissionState(permission);
    return coreModule.permissionTakeStep(JSON.stringify(step));
  },

  /**
   * Whether the phone is locked now. An Android app can be shown over the lock screen, so ask before showing something
   * private. A phone with no screen lock is never locked. Always false on iOS, where an app is never shown over the
   * lock screen.
   */
  isDeviceLocked(): boolean {
    return coreModule.isDeviceLocked();
  },

  /**
   * Asks the system to unlock the phone, and gives true once it's unlocked. Android shows its own unlock screen over
   * the app; with a lock that needs no PIN, pattern or password, such as swipe, it unlocks at once. True at once, with
   * nothing shown, when the phone isn't locked, and always on iOS.
   *
   * False when the user backs out or the system can't unlock. Also false, with nothing shown, when the app has no
   * screen to show the unlock screen over, and on Android 7, which can't be asked.
   */
  requestUnlock(): Promise<boolean> {
    return coreModule.requestUnlock();
  },
};
