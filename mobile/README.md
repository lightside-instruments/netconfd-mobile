# netconfd-mobile-0.1

The app embeds yuma123 2.15, the open-source NETCONF implementation maintained by Lightside Instruments. Android uses Kotlin and JNI. iPhone uses SwiftUI and the same C agent. Both use Go's golang.org/x/crypto/ssh for the SSH server.

## Connect

1. On the client, generate a dedicated Ed25519 key if needed with `ssh-keygen -t ed25519 -f ~/.ssh/netconfd-mobile`.
2. Paste the **public** line from `~/.ssh/netconfd-mobile.pub` into the app. The app accepts one plain ssh-ed25519 key without authorized_keys options.
3. Tap **Start agent**. The service listens on all IPv4 interfaces while the app is open. Use a trusted network. The authorized client has access to the agent's NETCONF operations. No shell, port forwarding or password login is offered.
4. Check the displayed port. The default is 830. If binding 830 fails the app tries 10830. For any other selected port, a bind failure stops startup.
5. Replace the example IP and port below with the phone's Wi-Fi address and displayed port. Compare the SHA256 fingerprint shown by SSH with the one shown on the phone before trusting the host.

```sh
ssh -T -i ~/.ssh/netconfd-mobile -o IdentitiesOnly=yes -p 830 -s instrument@192.168.1.100 netconf
```

The server sends a NETCONF hello. Use a NETCONF client for RPCs. Stop closes the listener and sessions. Moving the app to the background requests shutdown. The host key persists in private app storage. Removing the app or clearing its data can change the fingerprint.

## Architecture

The native worker starts one yuma123 agent. Its socket named `s` in the app's private directory trusts the local SSH subsystem and must never be exposed directly. The transport permits up to four simultaneous connections, one session channel per connection and only the netconf subsystem. The server imposes a 15-second deadline through authentication and subsystem selection. The C API also retains a private-only entry point for tests. Camera and sensor instrumentation are outside this release.

## Source layout

Keep these source trees together under one parent directory.

- netconfd-mobile (current checkout named netconfd-android)
- yuma123-2.15 extracted from the released yuma123-2.15.tar.gz
- libxml2 at ddcb79dc9934fd8a26263f6368c4eb7aa43f6d49
- libssh2 at f6694beb21518491fe9d02c56ae14a0319d79a8d with include/libssh2.h for yuma123's manager types

Verify the release archive in the parent directory before extracting it into a new directory.

```sh
echo '363fba40403d55ab1115a0716bea87fbf14bd180ccc6832512bccca0eb0437f7  yuma123-2.15.tar.gz' | sha256sum -c -
tar xzf yuma123-2.15.tar.gz
```

CMake builds the agent and NCX sources listed in the yuma123 makefiles. Mobile adaptations in port.cmake apply to generated copies. Review those substitutions after upgrading yuma123. No system daemon or shell process is launched. The app uses one private writable directory for yuma123 state. The socket path, including the directory and /s, must fit in sockaddr_un.sun_path.

Install Go 1.27.5 and put go on PATH for Gradle, CMake and Xcode. The locked Go dependencies are under mobile/ssh. Run `go mod download` there before offline builds.

## Android

Use Android Studio with SDK 36.1, NDK 28.2.13676358 and CMake 3.22.1. From netconfd-android run

```sh
./gradlew assembleDebug assembleRelease
```

The installable test build is app/build/outputs/apk/debug/app-debug.apk. The unsigned release APK requires your own signing key before installation. Bundled modules are extracted to private storage before startup.

## iPhone

On macOS with Xcode and CMake, run from netconfd-android

```sh
cmake -S mobile -B build/iphone -G Xcode \
  -DCMAKE_SYSTEM_NAME=iOS -DCMAKE_OSX_SYSROOT=iphoneos \
  -DCMAKE_OSX_DEPLOYMENT_TARGET=15.0 -DCMAKE_OSX_ARCHITECTURES=arm64
open build/iphone/NetconfdMobile.xcodeproj
```

Select the NetconfdMobile target, set the signing team and an available bundle identifier, then run on a physical iPhone. Long simulator container paths can exceed the Unix socket limit. The iOS target requires validation on macOS.

## Linux integration test

With Paramiko, ssh-keygen, CMake, Ninja and OpenSSL development headers installed, run from netconfd-android

```sh
cmake -S mobile -B build/host -G Ninja
cmake --build build/host --target smoke
timeout 18 python3 mobile/test_agent.py build/host/smoke "$PWD/../yuma123-2.15/netconf/modules"
```

The test simulates a trusted subsystem inside a temporary directory. It checks NETCONF 1.0 hello, get, close-session, shutdown and restart. The second session sends hello and get in a single write. To exercise the Android module selection after building the APK, pass "$PWD/app/build/generated/yangAssets/modules" as the final argument.

Run the SSH test on an isolated development host. It temporarily binds TCP 830 and 10830 and uses ephemeral test credentials.

```sh
timeout 25 python3 mobile/test_ssh.py build/host/smoke "$PWD/app/build/generated/yangAssets/modules"
```

The test forces fallback, checks host identity and key authentication, rejects a shell request, exchanges NETCONF messages and restarts. It checks 830 on the second cycle when that port is available.
