{
  description = "HeliBoard fork dev shell: JDK 17, Android SDK platform 37, NDK 28.0.13004108";

  inputs = {
    nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";
  };

  outputs = { self, nixpkgs }:
    let
      system = "x86_64-linux";

      pkgs = import nixpkgs {
        inherit system;
        config = {
          # Android SDK, build tools and NDK are unfree.
          allowUnfree = true;
          android_sdk.accept_license = true;
        };
      };

      # Keep these in sync with app/build.gradle.kts:
      #   compileSdk = 37
      #   ndkVersion = "28.0.13004108"
      # AGP 9.1.1 asks for build-tools 36.0.0 by default; 37.0.0 matches
      # the platform.
      androidComposition = pkgs.androidenv.composeAndroidPackages {
        platformVersions = [ "37" ];
        buildToolsVersions = [ "36.0.0" "37.0.0" ];
        ndkVersions = [ "28.0.13004108" ];
        includeNDK = true;
        includeEmulator = false;
        includeSystemImages = false;
        includeSources = false;
      };

      androidSdk = androidComposition.androidsdk;
      jdk = pkgs.jdk17;

      # app/src/test/resources/robolectric.properties pins Robolectric to
      # Android SDK 36, whose sandbox needs a Java 21 JVM. The build itself
      # asks for Java 17, so that stays the default: run the unit tests with
      #   ./gradlew -Dorg.gradle.java.home=$JAVA21_HOME :app:test
      jdk21 = pkgs.jdk21;
    in
    {
      devShells.${system}.default = pkgs.mkShell {
        name = "heliboard";

        packages = [
          androidSdk
          androidComposition.platform-tools
          jdk
          jdk21
          pkgs.curl
          pkgs.git
          pkgs.unzip
        ];

        JAVA_HOME = jdk.home;
        JAVA21_HOME = jdk21.home;
        ANDROID_HOME = "${androidSdk}/libexec/android-sdk";
        ANDROID_SDK_ROOT = "${androidSdk}/libexec/android-sdk";
      };
    };
}
