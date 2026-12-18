# netconfd-mobile-0.2

Android and iPhone use version 0.2, build 3, and retain the identifier
`com.lsi.netconfd`. Both embed the released yuma123 2.15 agent maintained
by Lightside Instruments. Platform adaptations apply to build copies.

## Upgrading from 0.1

Change the SSH username in your NETCONF client from `instrument` to
`netconf`. The agent gives this account NETCONF superuser access.
Review the saved public key before starting the server.

- Use an Ed25519 key, an RSA key of at least 2048 bits with SHA-2 signatures,
  or a password for the current run. If both a key and a password are set,
  either one grants access. Clear the saved key for password-only login.
- Check the displayed IPv4 addresses, TCP port and SSH host fingerprint.
  The server listens on all IPv4 interfaces. It tries port 10830 if the
  default port 830 is unavailable.
- The NETCONF idle timeout defaults to 3600 seconds. Use 0 to disable it.

## Screen lock and background operation

Android keeps the agent running by default when the screen locks or the
app moves to the background. Stop the agent in the app or from its
notification. The optional CPU wake lock uses additional battery power.
Network changes and system power management can still interrupt sessions.

On iPhone, the agent prevents automatic screen lock while running in the
foreground. Locking the phone manually or leaving the app stops the agent.

## Builds and testing

See the [build, connection and test instructions](mobile/README.md).
The Android debug APK is installable for testing. The unsigned release APK
requires a distribution signature. Validate the iPhone target in Xcode
on a physical device before distribution.

Camera and sensor instrumentation are outside this release.
