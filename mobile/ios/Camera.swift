import AVFoundation
import Foundation

private final class Photo: NSObject, AVCapturePhotoCaptureDelegate {
    let done = DispatchSemaphore(value: 0)
    var jpeg: Data?

    func photoOutput(_ output: AVCapturePhotoOutput, didFinishProcessingPhoto photo: AVCapturePhoto,
                     error: Error?) {
        if error == nil { jpeg = photo.fileDataRepresentation() }
        done.signal()
    }
}

// Invoked synchronously on the NETCONF worker, never on the main thread.
@_cdecl("ym_capture_jpeg")
public func captureJPEG(_ lens: Int32,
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
        if session.canSetSessionPreset(.hd1280x720) { session.sessionPreset = .hd1280x720 }
        let output = AVCapturePhotoOutput()
        guard session.canAddOutput(output) else { return 0 }
        session.addOutput(output)
        guard output.availablePhotoCodecTypes.contains(.jpeg) else { return 0 }
        session.startRunning()
        defer { session.stopRunning() }
        guard session.isRunning, ym_camera_allowed(lens) != 0 else { return 0 }
        let photo = Photo()
        let settings = AVCapturePhotoSettings(format: [AVVideoCodecKey: AVVideoCodecType.jpeg])
        output.capturePhoto(with: settings, delegate: photo)
        guard photo.done.wait(timeout: .now() + 5) == .success,
              let jpeg = photo.jpeg, !jpeg.isEmpty, jpeg.count <= 4 * 1024 * 1024,
              let memory = malloc(jpeg.count) else { return 0 }
        let buffer = memory.assumingMemoryBound(to: UInt8.self)
        jpeg.copyBytes(to: buffer, count: jpeg.count)
        bytes.pointee = buffer
        return Int32(jpeg.count)
    }
}
