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
  # ExpoModulesCore's minimum. Expo raises this pod to it anyway; its test target follows only this value.
  s.platforms = { :ios => '16.4' }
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

  # The bridge's own unit tests. The test app adds them only when asked (LOKAL_POD_TESTS=1): see its Podfile plugin.
  s.test_spec 'Tests' do |test|
    test.source_files = 'Tests/**/*.swift'
  end
end
