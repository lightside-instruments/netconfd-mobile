import SwiftUI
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
    @State private var error: String?
    @AppStorage("port") private var port = "830"
    @AppStorage("publicKey") private var publicKey = ""
    private let clock = Timer.publish(every: 0.25, on: .main, in: .common).autoconnect()

    private var label: String {
        switch state {
        case 0: return "Stopped"
        case 1: return "Starting…"
        case 2: return "Listening on all IPv4 interfaces\ninstrument · TCP \(ym_port())\nHost key\n\(String(cString: ym_fingerprint()))"
        case 3: return "Stopping…"
        case -4: return "Enter one ssh-ed25519 public key"
        case -5: return "Cannot load host key"
        case -6: return "Cannot bind port"
        default: return "Agent error \(state)"
        }
    }

    var body: some View {
        NavigationView {
            Form {
                Section("Authorized client public key") {
                    TextField("ssh-ed25519 AAAA…", text: $publicKey)
                        .textInputAutocapitalization(.never)
                        .disableAutocorrection(true)
                }.disabled(state > 0)
                Section("SSH port (830 falls back to 10830)") {
                    TextField("830", text: $port).keyboardType(.numberPad)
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
            }.navigationTitle("netconfd-mobile")
        }
        .onReceive(clock) { _ in state = ym_status() }
        .onChange(of: phase) { newPhase in
            if newPhase == .background { ym_stop() }
        }
    }

    private func start() {
        error = nil
        guard let number = UInt16(port), number > 0 else {
            error = "Enter a port from 1 to 65535"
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
            if ym_start_ssh(modules.path, directory.path, publicKey, Int32(number)) == -2 {
                error = "The agent socket path is too long."
            }
        } catch {
            self.error = error.localizedDescription
        }
    }
}
