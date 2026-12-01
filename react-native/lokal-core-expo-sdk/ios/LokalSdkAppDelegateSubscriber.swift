import ExpoModulesCore

/// Base for an SDK package's launch hook on iOS, where a push can launch the app before JS runs. Subclass it, override
/// `appDidLaunch`, and list the subclass in the package's `expo-module.config.json` under `appDelegateSubscribers`.
/// On Android, the same hook is Core's `SdkInitializer`, declared in the package's manifest.
open class LokalSdkAppDelegateSubscriber: BaseExpoAppDelegateSubscriber, ExpoAppDelegateSubscriberProtocol {
  /// Runs once at launch, before JS: for example, makes the SDK's `JsQuestions`.
  open func appDidLaunch() {}

  public func application(
    _ application: UIApplication,
    didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
  ) -> Bool {
    appDidLaunch()
    return true
  }
}
