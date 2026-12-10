require 'json'

# Core's package.json, found from this folder as Node finds it: it holds the lowest iOS Core runs on, which is this
# pod's too, as it is every SDK's.
core = Dir.chdir(__dir__) { JSON.parse(File.read(`node --print "require.resolve('@lokal-dev/react-native-core/package.json')"`.strip)) }

Pod::Spec.new do |s|
  s.name = 'CoreLogProbe'
  s.version = '0.0.1'
  s.summary = 'Test only: writes to the Lokal Core log the way an SDK does'
  s.description = s.summary
  s.license = 'UNLICENSED'
  s.author = 'Lokal'
  s.homepage = 'https://getlokalapp.com'
  s.source = { :git => '' }
  s.platforms = { :ios => core['lokalCoreSdk']['iosMinimum'] }
  s.swift_version = '5.9'
  s.static_framework = true
  s.dependency 'ExpoModulesCore'
  s.dependency 'LokalReactNativeCore'

  # Sees the app's Kotlin framework to compile; the app links it once, through the Swift package.
  s.pod_target_xcconfig = {
    'DEFINES_MODULE' => 'YES',
    'EXCLUDED_ARCHS[sdk=iphonesimulator*]' => 'x86_64',
    'FRAMEWORK_SEARCH_PATHS[sdk=iphonesimulator*]' => '$(inherited) "$(PODS_ROOT)/../../.lokal-kmp/build/XCFrameworks/current/LokalSdkKmp.xcframework/ios-arm64-simulator"',
    'FRAMEWORK_SEARCH_PATHS[sdk=iphoneos*]' => '$(inherited) "$(PODS_ROOT)/../../.lokal-kmp/build/XCFrameworks/current/LokalSdkKmp.xcframework/ios-arm64"',
  }

  s.source_files = '*.swift'
end
