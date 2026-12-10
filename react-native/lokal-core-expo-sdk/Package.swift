// swift-tools-version:5.9
import PackageDescription

// Runs the bridge's Swift unit tests on a Mac, with no app and no simulator: `swift test`, from this folder. CI runs
// it. Only the sources that need nothing of Expo's or Core's Kotlin framework are here; the pod
// (ios/LokalReactNativeCore.podspec) is what an app builds. This file isn't in the npm package.
let package = Package(
  name: "LokalReactNativeCore",
  platforms: [.macOS(.v13)],
  targets: [
    .target(name: "LokalReactNativeCore", path: "ios/Questions", sources: ["JsQuestions.swift"]),
    .testTarget(name: "LokalReactNativeCoreTests", dependencies: ["LokalReactNativeCore"], path: "ios/Tests"),
  ]
)
