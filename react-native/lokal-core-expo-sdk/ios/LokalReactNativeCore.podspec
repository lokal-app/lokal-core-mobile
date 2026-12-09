require 'json'

package = JSON.parse(File.read(File.join(__dir__, '..', 'package.json')))

Pod::Spec.new do |s|
  s.name = 'LokalReactNativeCore'
  s.version = package['version']
  s.summary = 'React Native bridge for the Lokal Core SDK'
  s.description = s.summary
  s.license = 'UNLICENSED'
  s.author = 'Lokal'
  s.homepage = 'https://getlokalapp.com'
  s.source = { :git => '' }
  # The lowest iOS Core runs on. Core's Gradle host plugin holds the number (CORE_IOS_MINIMUM) and checks the app's
  # target against it; package.json has this copy for CocoaPods, which reads pods before any Gradle code runs, and a
  # test holds the two together. An SDK's pod reads it here too (the README says how), so no pod asks for less than
  # Core or for another number. Expo raises this pod to the app's target, so a later Expo with a higher minimum needs
  # nothing here. A pod that asks for more than the app has is left out by Expo, without a word.
  s.platforms = { :ios => package['lokalCoreSdk']['iosMinimum'] }
  s.swift_version = '5.9'
  s.static_framework = true
  s.dependency 'ExpoModulesCore'

  # The app links the Kotlin framework once, through the Swift package Core's host plugin adds.
  # This pod only needs to see it to compile, so it isn't linked here too.
  s.pod_target_xcconfig = {
    'DEFINES_MODULE' => 'YES',
    'SWIFT_COMPILATION_MODE' => 'wholemodule',
    'EXCLUDED_ARCHS[sdk=iphonesimulator*]' => 'x86_64',
    'FRAMEWORK_SEARCH_PATHS[sdk=iphonesimulator*]' => '$(inherited) "$(PODS_ROOT)/../../.lokal-kmp/build/XCFrameworks/current/LokalSdkKmp.xcframework/ios-arm64-simulator"',
    'FRAMEWORK_SEARCH_PATHS[sdk=iphoneos*]' => '$(inherited) "$(PODS_ROOT)/../../.lokal-kmp/build/XCFrameworks/current/LokalSdkKmp.xcframework/ios-arm64"',
  }

  # Sources are grouped in a folder per feature (Logging, Questions, ...); the tests are their own spec.
  s.source_files = '**/*.swift'
  s.exclude_files = 'Tests/**/*.swift'

  # The bridge's own unit tests, for an app that adds them (:testspecs => ['Tests']). Their target follows this pod's
  # minimum above, not the app's: with an Expo that needs more, raise the test target where it's added.
  s.test_spec 'Tests' do |test|
    test.source_files = 'Tests/**/*.swift'
  end
end
