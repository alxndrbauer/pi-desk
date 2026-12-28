import PiDeskFFI
import SwiftUI

private enum AddHostAuthChoice: String, CaseIterable, Identifiable {
    case sshAgent
    case sshKey
    case password

    var id: String { rawValue }

    var title: String {
        switch self {
        case .sshAgent: return "SSH Agent"
        case .sshKey: return "SSH Key"
        case .password: return "Password"
        }
    }
}

struct AddHostSheet: View {
    var appState: AppState
    @Environment(\.dismiss) private var dismiss

    @ViewState private var name = ""
    @ViewState private var hostname = ""
    @ViewState private var port = "22"
    @ViewState private var username = "pi"
    @ViewState private var authChoice: AddHostAuthChoice = .sshAgent
    @ViewState private var keyPath = "~/.ssh/id_ed25519"
    @ViewState private var secret = ""
    @ViewState private var saveSudo = false

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(L("action.add_host"))
                .font(.title3.weight(.semibold))

            Form {
                TextField("Name", text: $name)
                TextField("Hostname / IP", text: $hostname)
                TextField("Port", text: $port)
                TextField("Username", text: $username)
                Picker("Auth", selection: $authChoice) {
                    ForEach(AddHostAuthChoice.allCases) { choice in
                        Text(choice.title).tag(choice)
                    }
                }
                .pickerStyle(.segmented)

                switch authChoice {
                case .sshAgent:
                    Text("Uses macOS ssh-agent / Keychain automatically.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                case .sshKey:
                    TextField("SSH Key Path", text: $keyPath)
                    SecureField("Key Passphrase (optional)", text: $secret)
                case .password:
                    SecureField("Password", text: $secret)
                }

                Toggle("Save sudo password in Keychain", isOn: $saveSudo)
            }
            .formStyle(.grouped)

            HStack {
                if !appState.hosts.contains(where: { $0.isDemo }) {
                    Button(L("action.try_demo")) {
                        appState.addDemoHost()
                        dismiss()
                    }
                    .buttonStyle(.borderless)
                    .foregroundStyle(.secondary)
                }
                Spacer()
                Button("Cancel") { dismiss() }
                Button(L("action.add_host")) {
                    let parsedPort = UInt16(port.trimmingCharacters(in: .whitespaces)).flatMap { $0 > 0 ? $0 : nil } ?? 22
                    let auth: FfiAuthMethod = switch authChoice {
                    case .sshAgent:
                        .sshAgent
                    case .sshKey:
                        .sshKey(keyPath: keyPath, hasPassphrase: !secret.isEmpty)
                    case .password:
                        .password
                    }
                    appState.addSshHost(
                        name: name,
                        hostname: hostname,
                        port: parsedPort,
                        username: username,
                        authMethod: auth,
                        secret: authChoice == .sshAgent ? "" : secret,
                        saveSudo: saveSudo
                    )
                    dismiss()
                }
                .buttonStyle(.borderedProminent)
                .disabled(hostname.trimmingCharacters(in: .whitespaces).isEmpty)
            }
        }
        .padding()
        .frame(width: 440)
        .onAppear {
            name = appState.prefillName
            hostname = appState.prefillHostname
            port = String(appState.prefillPort)
            username = appState.prefillUsername
            keyPath = appState.prefillKeyPath
            switch appState.prefillAuthMethod {
            case .sshAgent:
                authChoice = .sshAgent
            case .sshKey:
                authChoice = .sshKey
            case .password:
                authChoice = .password
            }
        }
    }
}
