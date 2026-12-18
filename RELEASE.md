# netconfd-mobile-0.4

Version 0.4 adds per-camera configuration over NETCONF. Android and
iPhone use build 5 and retain the identifier `com.lsi.netconfd`. The app
embeds the released yuma123 2.15 agent maintained by Lightside Instruments.
The SSH username remains `netconf`.

## Upgrading from 0.3

The existing [lsi-camera](mobile/yang/lsi-camera.yang) image and name
paths are unchanged. The new [lsi-camera-settings](mobile/yang/lsi-camera-settings.yang)
module adds writable settings and read-only camera capabilities. The
default JPEG size is now 1920×1080, or the closest available size. Larger
images can increase transfer time. The encoded image limit remains 4 MiB.

Inspect the rear camera without requesting a photo in yangcli.

```
xget /cameras/camera[name='rear']/supported-resolution
xget /cameras/camera[name='rear']/focus-calibration
xget /cameras/camera[name='rear']/supported-focus-distance-mm
```

Edit the selected entry under `/camera-settings/camera` in the candidate
datastore and commit. You can set focus position, ISO and shutter duration,
zoom and resolution. Changes apply to all clients on the next capture.
Delete the entry and commit to reset one camera. Restarting the agent
clears the settings for all cameras.

Android cameras with a physical focus scale also accept nominal distances
in millimetres. Zero means infinity. The listed presets come from the
reported lens range. Accuracy depends on calibration. For iPhone and
uncalibrated cameras, use the 0–1000 position scale. After capture, read
`last-focus` or, when available, `last-focus-distance-mm` for the observed
setting.

## Camera access

The settings do not enable sharing. Android remembers the selected cameras
and can continue sharing with the screen locked when background operation
is enabled. On iPhone, leaving the foreground clears camera sharing.

**An unfiltered NETCONF get takes a photo with every shared camera.**
Any authenticated client can read shared images. Use a filtered get to
inspect capabilities and get-config to read settings.

## Builds and verification

See the [configuration examples and test instructions](README.md).
The debug APK is installable for testing. The unsigned release APK needs
a distribution signature. Verify image dimensions, exposure, focus
readback and sharing on the target phones before distribution. The iPhone
build requires Xcode.
