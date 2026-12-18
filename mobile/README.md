# Embedded Yuma123

The Kotlin and SwiftUI apps use the same process-wide C agent. Start creates a worker thread. Stop requests shutdown on the next event-loop tick. Wait for status zero before restarting. Negative status indicates failure. The app stops the agent when backgrounded.

The socket named `s` in the app's private directory is the internal Yuma subsystem endpoint. It trusts an already authenticated transport. Never forward it directly to the network. SSH transport, camera access and sensor callbacks remain future work. The old TCP listener in server.c is excluded from the build.

## Source layout

Keep these source trees together under one parent directory.

- netconfd-android
- yuma123 with netconf/src and netconf/modules
- libxml2 with its CMake project
- libssh2 with include/libssh2.h for Yuma's manager types

CMake builds the agent and NCX sources listed in the Yuma makefiles. Mobile adaptations in port.cmake apply to generated copies. Review those substitutions after upgrading Yuma. No system daemon or shell process is launched. The app uses one private writable directory for Yuma state. The socket path, including the directory and /s, must fit in sockaddr_un.sun_path.

## Android

Use Android Studio with SDK 36.1, NDK 28.2.13676358 and CMake 3.22.1. From netconfd-android run

```sh
./gradlew assembleDebug
```

The output is app/build/outputs/apk/debug/app-debug.apk. Tap Start agent and check for Running. Stop and start again to exercise cleanup. Bundled modules are extracted to private storage before startup.

## iPhone

On macOS with Xcode and CMake, run from netconfd-android

```sh
cmake -S mobile -B build/iphone -G Xcode \
  -DCMAKE_SYSTEM_NAME=iOS -DCMAKE_OSX_SYSROOT=iphoneos \
  -DCMAKE_OSX_DEPLOYMENT_TARGET=15.0 -DCMAKE_OSX_ARCHITECTURES=arm64
open build/iphone/YumaMobile.xcodeproj
```

Select the YumaPhone target, set the signing team and an available bundle identifier, then run on a physical iPhone. Long simulator container paths can exceed the Unix socket limit. The iOS target requires validation on macOS.

## Linux integration test

With CMake, Ninja and OpenSSL development headers installed, run from netconfd-android

```sh
cmake -S mobile -B build/host -G Ninja
cmake --build build/host --target smoke
timeout 18 python3 mobile/test_agent.py build/host/smoke "$PWD/../yuma123/netconf/modules"
```

The test simulates a trusted subsystem inside a temporary directory. It checks NETCONF 1.0 hello, get, close-session, shutdown and restart. The second session sends hello and get in a single write. To exercise the Android module selection after building the APK, pass "$PWD/app/build/generated/yangAssets/modules" as the final argument.
