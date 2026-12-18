# netconfd-mobile-0.3

Version 0.3 adds camera discovery and JPEG capture over NETCONF. Android
and iPhone use build 4 and retain the identifier `com.lsi.netconfd`.
The app embeds the released yuma123 2.15 agent maintained by Lightside
Instruments. The SSH username remains `netconf`.

## Upgrading from 0.2

Camera sharing is off by default. The agent advertises
[lsi-camera](mobile/yang/lsi-camera.yang) revision 2022-03-07.
List the detected cameras without taking pictures in yangcli.

```
xget /cameras/camera/name
```

Grant camera access and select the cameras to share. Read the rear camera
with the following command, or substitute `front`.

```
xget /cameras/camera[name='rear']/image
```

**An unfiltered NETCONF get takes a photo with every shared camera.**
Any authenticated client can read shared images. Check automated polling
before enabling access. A name-only request returns no images.

Android remembers the selected cameras for subsequent starts. When
background operation is enabled, sharing can continue with the screen
locked. Uncheck both cameras to disable sharing while keeping NETCONF
running. On iPhone, leaving the foreground clears camera sharing.

## Builds and verification

See the [build, connection and test instructions](mobile/README.md) for
the XML request, JPEG decoding and integration tests. The mobile socket
writer now waits for space during large replies. A stalled transfer closes
the affected connection instead of returning a partial image as valid XML.

The debug APK is installable for testing. The unsigned release APK needs
a distribution signature. Verify camera capture during screen lock on
the target Android device and validate the iPhone build with Xcode before
distribution.
