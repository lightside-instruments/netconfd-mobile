# netconfd-mobile-0.4

The app embeds yuma123 2.15, the open-source NETCONF implementation maintained by Lightside Instruments. Android uses Kotlin and JNI. iPhone uses SwiftUI and the same C agent. Both use Go's golang.org/x/crypto/ssh for the SSH server.

See the [release notes](RELEASE.md) for changes in 0.4 and upgrade instructions.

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

## Take a photo with NETCONF

The agent advertises [lsi-camera.yang](mobile/yang/lsi-camera.yang), revision
2022-03-07, from Lightside Instruments' lsi-camera 1.0 release. Its
[license](mobile/yang/lsi-camera.LICENSE) accompanies the model. The data is
read-only. Use `<get>` to retrieve it. There is no capture RPC.

Start the agent and list the detected cameras in yangcli, even when
camera sharing is off.

```
xget /cameras/camera/name
```

The result includes `rear` and `front` when present. This query does
not take a photo. To allow image reads, follow these steps.

1. Tap **Allow camera access** if prompted.
2. Select **Share rear camera**, **Share front camera**, or both.
   Only selected cameras provide an `image` leaf.
3. On Android, select cameras before starting the agent or while it runs.
   The app remembers your selection for future starts. With **Keep running
   when locked or in the background** enabled, the foreground service keeps
   the selected cameras available when you switch apps or lock the screen.
   Uncheck both cameras to stop sharing without stopping NETCONF. Stopping
   the service ends access until you start it again.
4. On iPhone, keep the app visible and unlocked. Leaving the app clears
   camera sharing.

**A full `<get/>` takes one photo per shared camera.** Any authenticated
client can request photos while sharing is on. To list names without
taking photos, use this subtree filter inside `<get>`.

```xml
<filter type="subtree">
  <cameras xmlns="urn:lsi:params:xml:ns:yang:lsi-camera">
    <camera><name/></camera>
  </cameras>
</filter>
```

To take a rear camera photo, send the following RPC through a NETCONF
client. Replace `rear` with `front` to choose the front camera.

```xml
<rpc xmlns="urn:ietf:params:xml:ns:netconf:base:1.0" message-id="42">
  <get>
    <filter type="subtree">
      <cameras xmlns="urn:lsi:params:xml:ns:yang:lsi-camera">
        <camera><name>rear</name><image/></camera>
      </cameras>
    </filter>
  </get>
</rpc>
```

The `image` leaf contains a Base64-encoded JPEG. The app does not save
the picture to the photo library. An unavailable camera, capture timeout
or JPEG larger than 4 MiB can leave the optional image absent. The
agent handles requests serially, so other RPCs can wait during capture.

To save the photo from a single XML reply in `reply.xml` without NETCONF
framing, run the following on the client.

```sh
python3 - <<'PY'
import base64
from pathlib import Path
import xml.etree.ElementTree as ET
reply = ET.parse("reply.xml")
text = reply.findtext(".//{urn:lsi:params:xml:ns:yang:lsi-camera}image")
if not text:
    raise SystemExit("No image returned. Check sharing and camera availability.")
Path("photo.jpg").write_bytes(base64.b64decode(text))
PY
```

## Configure a camera

[lsi-camera-settings.yang](mobile/yang/lsi-camera-settings.yang) adds writable
settings under `/camera-settings/camera`. Choose a name from
`/cameras/camera/name`. The following two RPCs set the rear camera to
midrange focus, ISO 200, 1/125 second and 1.5× zoom. Send the second RPC
after the first returns `<ok/>`.

```xml
<rpc xmlns="urn:ietf:params:xml:ns:netconf:base:1.0" message-id="10">
  <edit-config>
    <target><candidate/></target>
    <config>
      <camera-settings xmlns="urn:lsi:params:xml:ns:yang:lsi-camera-settings">
        <camera>
          <name>rear</name>
          <resolution>1920x1080</resolution>
          <manual-focus>500</manual-focus>
          <manual-exposure>
            <iso>200</iso>
            <shutter-speed>8000</shutter-speed>
          </manual-exposure>
          <zoom-percent>150</zoom-percent>
        </camera>
      </camera-settings>
    </config>
  </edit-config>
</rpc>
```

```xml
<rpc xmlns="urn:ietf:params:xml:ns:netconf:base:1.0" message-id="11">
  <commit/>
</rpc>
```

- `manual-focus` ranges from 0 (farthest) to 1000 (nearest). Delete the
  leaf for automatic focus. Fixed-focus cameras cannot apply manual focus.
- `manual-exposure` requires both ISO and shutter duration in microseconds
  (1 to 1,000,000). Delete the container for automatic exposure.
- `zoom-percent` defaults to 100 (1×). The camera determines the maximum.

Read the running settings with `<get-config><source><running/></source></get-config>`
without taking a photo. Settings apply to all clients on the next capture
after commit. They never enable sharing. The phone checks hardware limits
at capture time, so a valid configuration can still yield no image.
To reset the rear camera, replace the entire `<camera>` element in the
edit above with the following element and commit again.

```xml
<camera xmlns:nc="urn:ietf:params:xml:ns:netconf:base:1.0" nc:operation="delete">
  <name>rear</name>
</camera>
```

Restarting the agent clears all camera settings.

### Select the capture resolution

The desired `resolution` defaults to `1920x1080` pixels per camera. Query
the read-only sizes in yangcli before choosing a different size.

```
xget /cameras/camera[name='rear']/supported-resolution
xget /cameras/camera[name='front']/supported-resolution
```

These queries work with sharing off and do not take photos. Set
`/camera-settings/camera[name='rear']/resolution` to a listed string such
as `1280x720` and commit. Deleting the leaf restores the default. When
1080p is unavailable, the agent chooses the size nearest to 1920×1080
by width and height. Other unsupported requests are rejected.

Dimensions precede JPEG display rotation. Android reports JPEG sizes up
to the desktop viewer's 24 megapixel limit. iPhone reports supported
capture presets. The 4 MiB limit per encoded image still applies, so
choose a smaller size if a high-resolution image exceeds that limit.

### Focus by distance

Query each lens independently. The first three queries work without camera
sharing. Read the final value after requesting a photo.

```
xget /cameras/camera[name='rear']/focus-calibration
xget /cameras/camera[name='rear']/minimum-focus-distance-mm
xget /cameras/camera[name='rear']/supported-focus-distance-mm
xget /cameras/camera[name='rear']/last-focus-distance-mm
```

Set `focus-distance-mm` under the selected `camera-settings/camera` entry
to a whole number of millimetres, such as 500 for half a metre. Set 0 for
infinity. Remove `manual-focus` in the same edit if it is present. Omit
both leaves for autofocus. Commit to apply the setting on the next photo.

Android converts millimetres to diopters using 1000 divided by the
distance, with 0 diopters for infinity. The agent generates nominal
presets from the lens range, including its nearest whole millimetre.
Other distances at or beyond the minimum are accepted. The actual
position can differ due to camera calibration and actuator resolution.
The readback comes from the capture result and does not measure object
distance. Uncalibrated lenses and iPhone cameras retain position control
without a physical distance list.

### Read back autofocus

Leave `manual-focus` unset and request an image. Then use yangcli to
read the lens position observed during that capture.

```
xget /cameras/camera[name='rear']/last-focus
```

The read-only `last-focus` leaf belongs to `lsi-camera-settings` and
uses the same 0–1000 scale as `manual-focus`. Copy the value into
`manual-focus` for the same camera and commit to reuse that position.
Reading this leaf alone does not open the camera. The value reflects
the latest successful capture by any client, including manual captures.
It is absent before the first capture, after sharing changes, or when
the camera provides no usable focus measurement.

Committing a new focus target leaves the previous reading in place until
the next successful image request. With manual focus on Android, the app
discards preview frames while the lens moves and waits for stable readings
before requesting the JPEG. A camera may round to a supported lens position,
so the observed value can differ slightly from the target.

Android uses the JPEG capture result. iPhone samples the lens position in
the capture callback. Neither measurement guarantees autofocus has
finished or that the subject is sharp.

## Architecture

The native worker starts one yuma123 agent. Its socket named `s` in the app's private directory trusts the local SSH subsystem and must never be exposed directly. The transport permits up to four simultaneous connections, one session channel per connection and only the netconf subsystem. The server imposes a 15-second deadline through authentication and subsystem selection. The C API also retains a private-only entry point for tests.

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

CMake builds the agent and NCX sources listed in the yuma123 makefiles. Mobile adaptations in port.cmake apply to generated copies.
The mobile build substitutes socket_writer.c for the 2.15 send_buff.c to
handle partial writes and wait for the SSH bridge when its socket fills.
A stalled write can delay other sessions for up to five seconds before
the agent shuts down the affected socket. Review those substitutions after upgrading yuma123. No system daemon or shell process is launched. The app uses one private writable directory for yuma123 state. The socket path, including the directory and /s, must fit in sockaddr_un.sun_path.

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

The test simulates a trusted subsystem inside a temporary directory. It checks NETCONF 1.0 hello, get, close-session, shutdown and restart. The host smoke executable uses synthetic binary fixtures to check camera
advertisement, capability queries, settings validation, commit and reset,
focus readback, filtered image reads, fresh data, slow readers,
revocation during capture and sharing reset on restart. The second session sends hello and get in a
single write. Verify actual JPEG capture on a phone using the RPC above. To exercise the Android module selection after building the APK, pass "$PWD/app/build/generated/yangAssets/modules" as the final argument.

Run the SSH test on an isolated development host. It temporarily binds TCP 830 and 10830 and uses ephemeral test credentials.

```sh
timeout 25 python3 mobile/test_ssh.py build/host/smoke "$PWD/app/build/generated/yangAssets/modules"
timeout 30 python3 mobile/test_ssh.py build/host/smoke "$PWD/app/build/generated/yangAssets/modules" 11830 rsa
timeout 30 python3 mobile/test_ssh.py build/host/smoke "$PWD/app/build/generated/yangAssets/modules" 11830 password
timeout 30 python3 mobile/test_ssh.py build/host/smoke "$PWD/app/build/generated/yangAssets/modules" 11830 both
```

The first test forces fallback, checks host identity and key authentication, rejects a shell request, exchanges NETCONF messages and restarts. It checks 830 on the second cycle when that port is available. The second test uses TCP 11830 and verifies RSA authentication with both SHA-2 signature algorithms.
