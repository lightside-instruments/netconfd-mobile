import SwiftUI
import AVFoundation
import UIKit
import Darwin
import Combine

@main
struct NetconfdMobile: App {
    var body: some Scene {
        WindowGroup { AgentView() }
    }
}

struct AgentView: View {
    @Environment(\.scenePhase) private var phase
    @State private var state = ym_status()
    @State private var available: Int32 = 0
    @State private var shared: Int32 = 0
    @State private var permission = AVCaptureDevice.authorizationStatus(for: .video)
    @State private var password = ""
    @State private var interfaces = ""
    @State private var loginMethods = ""
    @State private var error: String?
    @AppStorage("idle") private var idle = "3600"
    @AppStorage("port") private var port = "830"
    @AppStorage("publicKey") private var publicKey = ""
    private let clock = Timer.publish(every: 0.25, on: .main, in: .common).autoconnect()

    private var label: String {
        switch state {
        case 0: return "Stopped"
        case 1: return "Starting…"
        case 2: return "Listening on all IPv4 interfaces\nnetconf · TCP \(ym_port())\n\(loginMethods)\n\n\(interfaces)\n\nHost key\n\(String(cString: ym_fingerprint()))"
        case 3: return "Stopping…"
        case -8: return "Enter a password or a public key"
        case -4: return "Enter one ssh-ed25519 or ssh-rsa public key"
        case -7: return "Use an RSA key of at least 2048 bits"
        case -5: return "Cannot load host key"
        case -6: return "Cannot bind port"
        default: return "Agent error \(state)"
        }
    }

    private func sharing(_ lens: Int32) -> Binding<Bool> {
        Binding(get: { shared & lens != 0 }, set: { enabled in
            guard phase == .active, state == 2 else { return }
            shared = enabled ? (shared | lens) : (shared & ~lens)
            ym_camera_enable(shared)
        })
    }

    private func revokeCameras() {
        shared = 0
        ym_camera_enable(0)
    }

    var body: some View {
        NavigationView {
            Form {
                Section("SSH password for netconf") {
                    SecureField("Password for this run only", text: $password)
                }.disabled(state > 0)
                Section("Authorized public key (optional with password)") {
                    TextField("ssh-ed25519 or ssh-rsa", text: $publicKey)
                        .textInputAutocapitalization(.never)
                        .disableAutocorrection(true)
                }.disabled(state > 0)
                Section("SSH port (830 falls back to 10830)") {
                    TextField("830", text: $port).keyboardType(.numberPad)
                }.disabled(state > 0)
                Section("Idle timeout in seconds (0 disables it)") {
                    TextField("3600", text: $idle).keyboardType(.numberPad)
                }.disabled(state > 0)
                Section("yuma123 2.15 · Lightside Instruments") {
                    Text(error ?? label).textSelection(.enabled)
                    Button(state == 2 ? "Stop agent" : "Start agent") {
                        if ym_status() == 2 {
                            ym_stop()
                        } else {
                            start()
                        }
                        state = ym_status()
                    }
                    .disabled(state == 1 || state == 3)
                }
                if state == 2 {
                    Section("Remote photos") {
                        Text("Authenticated NETCONF clients can take photos with shared cameras on any full get. Sharing stops when you leave this screen.")
                        switch permission {
                        case .authorized:
                            if available & Int32(YM_REAR) != 0 {
                                Toggle("Share rear camera", isOn: sharing(Int32(YM_REAR)))
                            }
                            if available & Int32(YM_FRONT) != 0 {
                                Toggle("Share front camera", isOn: sharing(Int32(YM_FRONT)))
                            }
                        case .notDetermined:
                            Button("Allow camera access") {
                                AVCaptureDevice.requestAccess(for: .video) { _ in
                                    DispatchQueue.main.async {
                                        permission = AVCaptureDevice.authorizationStatus(for: .video)
                                    }
                                }
                            }
                        default:
                            Text("Camera access is unavailable. Check Camera in Settings.")
                        }
                    }
                }
            }.navigationTitle("netconfd-mobile")
        }
        .onReceive(clock) { _ in state = ym_status() }
        .task(id: state) {
            guard state == 2 else {
                interfaces = ""
                return
            }
            while !Task.isCancelled {
                let snapshot = await Task.detached(priority: .utility) {
                    guard let text = ym_ipv4_interfaces() else { return "IPv4 addresses unavailable" }
                    defer { free(text) }
                    let addresses = String(cString: text)
                    return addresses.isEmpty ? "No active IPv4 addresses" : addresses
                }.value
                if Task.isCancelled { return }
                interfaces = snapshot
                try? await Task.sleep(nanoseconds: 3_000_000_000)
            }
        }
        .onChange(of: state) { current in
            if current != 2 { revokeCameras() }
            UIApplication.shared.isIdleTimerDisabled = current == 2 && phase == .active
        }
        .onDisappear {
            revokeCameras()
            UIApplication.shared.isIdleTimerDisabled = false
        }
        .onChange(of: phase) { newPhase in
            if newPhase != .active { revokeCameras() }
            else { permission = AVCaptureDevice.authorizationStatus(for: .video) }
            UIApplication.shared.isIdleTimerDisabled = state == 2 && newPhase == .active
            if newPhase == .background {
                password = ""
                ym_stop()
            }
        }
    }

    private func start() {
        error = nil
        let key = publicKey.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty || !password.isEmpty else {
            error = "Enter an SSH password or paste your public key."
            return
        }
        guard let number = UInt16(port), number > 0 else {
            error = "Enter a port from 1 to 65535"
            return
        }
        guard let seconds = Int32(idle), seconds == 0 || (10...360000).contains(seconds) else {
            error = "Enter 0 or 10–360000 seconds for the idle timeout."
            return
        }
        guard let modules = Bundle.main.resourceURL?.appendingPathComponent("modules") else {
            error = "Missing YANG modules"
            return
        }
        do {
            let library = try FileManager.default.url(for: .libraryDirectory, in: .userDomainMask,
                                                       appropriateFor: nil, create: true)
            var directory = library.appendingPathComponent("ym")
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            var attributes = URLResourceValues()
            attributes.isExcludedFromBackup = true
            try directory.setResourceValues(attributes)
            loginMethods = password.isEmpty ? "Public key" : (key.isEmpty ? "Password" : "Password or public key")
            let rear = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .back)
            let front = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .front)
            available = (rear == nil ? 0 : Int32(YM_REAR)) | (front == nil ? 0 : Int32(YM_FRONT))
            reportResolutions(rear, lens: Int32(YM_REAR))
            reportResolutions(front, lens: Int32(YM_FRONT))
            ym_camera_inventory(available)
            let result = ym_start_configured(modules.path, directory.path, key, Int32(number),
                                       password, Int32(password.utf8.count), seconds)
            password = ""
            if result == -2 {
                error = "The agent socket path is too long."
            }
        } catch {
            self.error = error.localizedDescription
        }
    }
}
