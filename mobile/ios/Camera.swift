import AVFoundation
import Foundation

private let captureSizes: [(width: Int32, height: Int32, preset: AVCaptureSession.Preset)] = [
    (3840, 2160, .hd4K3840x2160),
    (1920, 1080, .hd1920x1080),
    (1280, 720, .hd1280x720),
    (960, 540, .qHD960x540),
    (640, 480, .vga640x480),
    (352, 288, .cif352x288)
]

func reportResolutions(_ device: AVCaptureDevice?, lens: Int32) {
    let sizes = captureSizes.filter { device?.supportsSessionPreset($0.preset) == true }
        .map { "\($0.width)x\($0.height)" }.joined(separator: " ")
    ym_camera_resolutions(lens, sizes)
}

private final class Photo: NSObject, AVCapturePhotoCaptureDelegate {
    let done = DispatchSemaphore(value: 0)
    var jpeg: Data?
    let device: AVCaptureDevice
    var focus: Int32 = -1

    init(device: AVCaptureDevice) {
        self.device = device
        super.init()
    }

    func photoOutput(_ output: AVCapturePhotoOutput,
                     didCapturePhotoFor resolvedSettings: AVCaptureResolvedPhotoSettings) {
        guard device.isFocusModeSupported(.autoFocus) ||
              device.isFocusModeSupported(.continuousAutoFocus) ||
              device.isLockingFocusWithCustomLensPositionSupported else { return }
        let position = device.lensPosition
        if (0...1).contains(position) {
            focus = Int32(((1 - position) * 1000).rounded())
        }
    }

    func photoOutput(_ output: AVCapturePhotoOutput, didFinishProcessingPhoto photo: AVCapturePhoto,
                     error: Error?) {
        if error == nil { jpeg = photo.fileDataRepresentation() }
        done.signal()
    }
}

private func configure(_ device: AVCaptureDevice, _ values: ym_camera_settings) -> Bool {
    let ready = DispatchGroup()
    do {
        try device.lockForConfiguration()
        defer { device.unlockForConfiguration() }
        let format = device.activeFormat
        let zoom = CGFloat(values.zoom_percent) / 100
        let iso = Float(values.iso)
        let duration = CMTime(value: Int64(values.shutter_us), timescale: 1_000_000)
        guard zoom >= device.minAvailableVideoZoomFactor,
              zoom <= device.maxAvailableVideoZoomFactor else { return false }
        if values.focus >= 0 {
            guard device.isFocusModeSupported(.locked),
                  device.isLockingFocusWithCustomLensPositionSupported else { return false }
        }
        if values.iso > 0 {
            guard device.isExposureModeSupported(.custom),
                  iso >= format.minISO, iso <= format.maxISO,
                  duration >= format.minExposureDuration,
                  duration <= format.maxExposureDuration else { return false }
        }
        device.videoZoomFactor = zoom
        if values.focus >= 0 {
            ready.enter()
            device.setFocusModeLocked(lensPosition: 1 - Float(values.focus) / 1000) { _ in
                ready.leave()
            }
        } else if device.isFocusModeSupported(.continuousAutoFocus) {
            device.focusMode = .continuousAutoFocus
        } else if device.isFocusModeSupported(.autoFocus) {
            device.focusMode = .autoFocus
        }
        if values.iso > 0 {
            ready.enter()
            device.setExposureModeCustom(duration: duration, iso: iso) { _ in
                ready.leave()
            }
        } else if device.isExposureModeSupported(.continuousAutoExposure) {
            device.exposureMode = .continuousAutoExposure
        }
    } catch {
        return false
    }
    return ready.wait(timeout: .now() + 4) == .success
}

// Invoked synchronously on the NETCONF worker, never on the main thread.
@_cdecl("ym_capture_jpeg")
public func captureJPEG(_ lens: Int32, _ values: UnsafePointer<ym_camera_settings>,
                        _ observedFocus: UnsafeMutablePointer<Int32>,
                        _ bytes: UnsafeMutablePointer<UnsafeMutablePointer<UInt8>?>) -> Int32 {
    autoreleasepool {
        guard AVCaptureDevice.authorizationStatus(for: .video) == .authorized,
              ym_camera_allowed(lens) != 0 else { return 0 }
        let position: AVCaptureDevice.Position = lens == Int32(YM_FRONT) ? .front : .back
        guard let camera = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video,
                                                   position: position),
              let input = try? AVCaptureDeviceInput(device: camera) else { return 0 }
        let session = AVCaptureSession()
        guard session.canAddInput(input) else { return 0 }
        session.addInput(input)
        guard let size = captureSizes.first(where: {
            $0.width == values.pointee.width && $0.height == values.pointee.height
        }), session.canSetSessionPreset(size.preset) else { return 0 }
        session.sessionPreset = size.preset
        let output = AVCapturePhotoOutput()
        guard session.canAddOutput(output) else { return 0 }
        session.addOutput(output)
        guard output.availablePhotoCodecTypes.contains(.jpeg) else { return 0 }
        session.startRunning()
        defer { session.stopRunning() }
        guard session.isRunning, ym_camera_allowed(lens) != 0 else { return 0 }
        guard configure(camera, values.pointee), ym_camera_allowed(lens) != 0 else { return 0 }
        let photo = Photo(device: camera)
        let settings = AVCapturePhotoSettings(format: [AVVideoCodecKey: AVVideoCodecType.jpeg])
        output.capturePhoto(with: settings, delegate: photo)
        guard photo.done.wait(timeout: .now() + 5) == .success,
              let jpeg = photo.jpeg, !jpeg.isEmpty, jpeg.count <= 4 * 1024 * 1024,
              let memory = malloc(jpeg.count) else { return 0 }
        let buffer = memory.assumingMemoryBound(to: UInt8.self)
        jpeg.copyBytes(to: buffer, count: jpeg.count)
        observedFocus.pointee = photo.focus
        bytes.pointee = buffer
        return Int32(jpeg.count)
    }
}
