# netconfd-mobile-0.1

This release adds an SSH server to the embedded yuma123 2.15 NETCONF agent. Lightside Instruments maintains the open-source yuma123 branch. The C sources and YANG modules come from the released 2.15 archive. Platform adaptations apply only to build-directory copies.

- Use one Ed25519 client public key and the username `instrument`.
- The default TCP port is 830 with a fallback to 10830. The app displays the bound port and the host key fingerprint.
- The server accepts only the SSH netconf subsystem. The internal Unix socket stays private.
- Android keeps application ID `com.lsi.netconfd` and uses version code 2. The iPhone target uses the same bundle identifier.

See [build and connection instructions](mobile/README.md) for dependencies, SSH client setup and tests.

## Review status

This release is for inspection and device testing. It has no camera or sensor instrumentation. The iPhone target requires Xcode validation. Before distribution, verify foreground operation and background shutdown on physical devices and sign with the intended distribution identity.
