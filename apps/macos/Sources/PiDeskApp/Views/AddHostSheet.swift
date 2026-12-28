import PiDeskFFI
import SwiftUI

struct AddHostSheet: View {
    var appState: AppState
    @Environment(\.dismiss) private var dismiss

    @ViewState private var name = ""
    @ViewState private var hostname = ""
    @ViewState private var port = "22"
    @ViewState private var username = "pi"
    @ViewState private var usePassword = false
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
                Toggle("Password Auth", isOn: $usePassword)
                if !usePassword {
                    TextField("SSH Key Path", text: $keyPath)
                    SecureField("Key Passphrase (optional)", text: $secret)
                } else {
                    SecureField("Password", text: $secret)
                }
                Toggle("Save sudo password in Keychain", isOn: $saveSudo)
            }
            .formStyle(.grouped)

            HStack {
                Spacer()
                Button("Cancel") { dismiss() }
                Button(L("action.add_host")) {
                    let parsedPort = UInt16(port) ?? 22
                    let auth: FfiAuthMethod = usePassword
                        ? .password
                        : .sshKey(keyPath: keyPath, hasPassphrase: !secret.isEmpty)
                    appState.addSshHost(
                        name: name,
                        hostname: hostname,
                        port: parsedPort,
                        username: username,
                        authMethod: auth,
                        secret: secret,
                        saveSudo: saveSudo
                    )
                    dismiss()
                }
                .buttonStyle(.borderedProminent)
                .disabled(hostname.trimmingCharacters(in: .whitespaces).isEmpty)
            }
        }
        .padding()
        .frame(width: 420)
        .onAppear {
            name = appState.prefillName
            hostname = appState.prefillHostname
        }
    }
}
