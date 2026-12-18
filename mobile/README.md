# netconfd-mobile-0.2

The app embeds yuma123 2.15, the open-source NETCONF implementation maintained by Lightside Instruments. Android uses Kotlin and JNI. iPhone uses SwiftUI and the same C agent. Both use Go's golang.org/x/crypto/ssh for the SSH server.

## Connect

The embedded agent starts with `--superuser=netconf`. SSH accepts only `netconf` and passes this username to yuma123. Anyone authenticated with either configured method bypasses NETCONF access control. This role is local to the NETCONF agent and grants no Android or iOS system privileges.

1. Choose a strong, unique SSH password or paste an authorized public key. If you supply both, either one can authenticate as `netconf`. Clear any saved key for password-only access. Leave the password empty for key-only access. The agent refuses to start without credentials.
2. For key login, paste one complete public line from `~/.ssh/id_ed25519.pub` or `~/.ssh/id_rsa.pub`. RSA keys require at least 2048 bits and SHA-2 signatures. The host key remains Ed25519.
3. Tap **Start agent**. The service listens on all IPv4 interfaces while running. Use a trusted network. The authorized client has access to the agent's NETCONF operations. Shell and port forwarding requests are rejected.
4. Check the displayed interface names, IPv4 addresses and port. The list refreshes every three seconds while the agent is running. Use the phone’s Wi-Fi address for LAN access. Loopback works only on the phone. Network routing and firewall rules affect which addresses a client can reach. The default is 830. If binding 830 fails the app tries 10830. For any other selected port, a bind failure stops startup.
5. Replace the example IP and port below with the phone's Wi-Fi address and displayed port. Compare the SHA256 fingerprint shown by SSH with the one shown on the phone before trusting the host.

```sh
# Password login. Enter the password at the SSH prompt.
ssh -T -o PreferredAuthentications=password -p 830 -s netconf@192.168.1.100 netconf

# Key login. Substitute your own key path.
ssh -T -i ~/.ssh/id_ed25519 -o IdentitiesOnly=yes -p 830 -s netconf@192.168.1.100 netconf
```

SSH encrypts password authentication. The app retains a salted Argon2id verifier in memory while running. Enter a new password each time you start the agent to enable password login. The public key is saved separately.

The server sends a NETCONF hello. Use a NETCONF client for RPCs. Stop closes the listener and sessions. The host key persists in private app storage. Removing the app or clearing its data can change the fingerprint.

## Screen lock and long sessions

Android starts a foreground service when you tap **Start agent**. **Keep running when locked or in the background** is on by default. The server keeps its sessions when you leave the activity. Reopen the app to see its status. Stop it from the app or the notification. On Android 13 and later, use **Allow notification with Stop action** to enable the notification if needed. Disable background operation before starting if the server should stop when the app is hidden.

**Keep CPU awake** is optional and off by default. It holds a partial wake lock until the service stops and increases battery use. Deep sleep, network changes or system termination can still interrupt sessions. The agent never automatically restarts after process death or reboot. On iPhone, the app prevents automatic screen lock while the agent is running in the foreground. Manually locking the phone or backgrounding the app stops the iPhone agent.

The NETCONF idle timeout defaults to 3600 seconds. Set it to 0 to disable idle expiry or enter 10–360000 seconds. This setting applies to the agent and does not change client timeouts.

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
timeout 30 python3 mobile/test_ssh.py build/host/smoke "$PWD/app/build/generated/yangAssets/modules" 11830 rsa
timeout 30 python3 mobile/test_ssh.py build/host/smoke "$PWD/app/build/generated/yangAssets/modules" 11830 password
timeout 30 python3 mobile/test_ssh.py build/host/smoke "$PWD/app/build/generated/yangAssets/modules" 11830 both
```

The first test forces fallback, checks host identity and key authentication, rejects a shell request, exchanges NETCONF messages and restarts. It checks 830 on the second cycle when that port is available. The second test uses TCP 11830 and verifies RSA authentication with both SHA-2 signature algorithms.
