# Build shell for this repo: JDK 21 + a composed Android SDK
# (platform 37, build-tools 36.0.0), matching what the app builds
# against (AGP 9.2.1, compileSdk 37; the Gradle wrapper pins Gradle
# 9.6.1). Platform-tools is pinned to the version this nixpkgs
# snapshot carries; it is adb/fastboot only and plays no part in the
# build. Usage:
#
#   nix-shell --run './gradlew :app:assembleFreeDebug'
#   nix-shell --run './gradlew :app:testFreeDebugUnitTest'
#
# APK out: app/build/outputs/apk/free/debug/app-free-debug.apk
let
  nixpkgs = builtins.fetchTarball {
    url = "https://github.com/NixOS/nixpkgs/archive/b1b875982b17dabde9b4a37f3e229e74913e6db3.tar.gz";
  };
  pkgs = import nixpkgs {
    system = "x86_64-linux";
    config = {
      allowUnfree = true;
      android_sdk.accept_license = true;
    };
  };
  androidComposition = pkgs.androidenv.composeAndroidPackages {
    platformToolsVersion = "37.0.1";
    buildToolsVersions = [ "36.0.0" ];
    platformVersions = [ "37" ];
    includeEmulator = false;
    includeSystemImages = false;
    includeSources = false;
    includeNDK = false;
  };
in
pkgs.mkShell {
  buildInputs = [
    pkgs.temurin-bin-21
    pkgs.gradle
    androidComposition.androidsdk
  ];
  JAVA_HOME = "${pkgs.temurin-bin-21}";
  ANDROID_HOME = "${androidComposition.androidsdk}/libexec/android-sdk";
  ANDROID_SDK_ROOT = "${androidComposition.androidsdk}/libexec/android-sdk";
  # Robolectric's bundled conscrypt extracts its native library to /tmp,
  # so its libstdc++ dependency is found through the loader search path,
  # not the JDK's rpath. Without this every Robolectric test dies with
  # UnsatisfiedLinkError: libstdc++.so.6: cannot open shared object file.
  LD_LIBRARY_PATH = "${pkgs.stdenv.cc.cc.lib}/lib";
  # Debug keystore lives here. It must persist across wipes or upgrades, or
  # debug-signed APKs start failing with signature mismatches.
  shellHook = ''
    export ANDROID_USER_HOME="$HOME/.android"
  '';
}
