import SwiftUI
import Combine

@main
struct YumaPhone: App {
    var body: some Scene {
        WindowGroup { AgentView() }
    }
}

struct AgentView: View {
    @Environment(\.scenePhase) private var phase
    @State private var state = ym_status()
    @State private var error: String?
    private let clock = Timer.publish(every: 0.25, on: .main, in: .common).autoconnect()

    private var label: String {
        switch state {
        case 0: return "Stopped"
        case 1: return "Starting…"
        case 2: return "Running · private socket only"
        case 3: return "Stopping…"
        default: return "Agent error \(state)"
        }
    }

    var body: some View {
        VStack(spacing: 20) {
            Text("Yuma123 NETCONF").font(.title)
            Text(error ?? label)
            Button(state == 2 ? "Stop agent" : "Start agent") {
                if ym_status() == 2 {
                    ym_stop()
                } else {
                    start()
                }
                state = ym_status()
            }
            .buttonStyle(.borderedProminent)
            .disabled(state == 1 || state == 3)
        }
        .padding()
        .onReceive(clock) { _ in state = ym_status() }
        .onChange(of: phase) { newPhase in
            if newPhase == .background { ym_stop() }
        }
    }

    private func start() {
        error = nil
        guard let modules = Bundle.main.resourceURL?.appendingPathComponent("modules") else {
            error = "Missing YANG modules"
            return
        }
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent("ym")
        do {
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            if ym_start(modules.path, directory.path) == -2 {
                error = "The agent socket path is too long."
            }
        } catch {
            self.error = error.localizedDescription
        }
    }
}
