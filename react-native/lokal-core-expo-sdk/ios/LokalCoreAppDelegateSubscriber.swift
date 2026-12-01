import LokalSdkKmp

/// Core's own launch hook: installs the optional Core modules the app's SDKs list, such as the iOS microphone, before
/// any JS runs. Core's host plugin writes `LokalCoreModules` into the app's Kotlin project from those lists.
public final class LokalCoreAppDelegateSubscriber: LokalSdkAppDelegateSubscriber {
  public override func appDidLaunch() {
    LokalCoreModules.shared.install()
  }
}
