import AppKit
import CoreImage.CIFilterBuiltins
import SwiftUI

private enum ExportSheetTab: String, CaseIterable, Identifiable {
    case export
    case importTab

    var id: String { rawValue }
}

struct HostExportSheet: View {
    var appState: AppState
    @Environment(\.dismiss) private var dismiss

    @ViewState private var tab: ExportSheetTab = .export
    @ViewState private var passphrase = ""
    @ViewState private var generatedUri = ""
    @ViewState private var importUri = ""
    @ViewState private var statusMessage: String?
    @ViewState private var isError = false

    private let context = CIContext()
    private let qrFilter = CIFilter.qrCodeGenerator()

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack {
                Text(L("export.title"))
                    .font(.title3.weight(.semibold))
                Spacer()
                Button {
                    dismiss()
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(.secondary)
                }
                .buttonStyle(.plain)
            }

            Picker("", selection: $tab) {
                Text(L("export.tab.export")).tag(ExportSheetTab.export)
                Text(L("export.tab.import")).tag(ExportSheetTab.importTab)
            }
            .pickerStyle(.segmented)

            if tab == .export {
                Text(L("export.subtitle"))
                    .font(.caption)
                    .foregroundStyle(.secondary)

                SecureField(L("export.passphrase"), text: $passphrase)
                    .textFieldStyle(.roundedBorder)

                HStack {
                    Button(L("export.generate")) {
                        do {
                            generatedUri = try appState.exportHostsEncrypted(passphrase: passphrase)
                            statusMessage = nil
                            isError = false
                        } catch {
                            statusMessage = error.localizedDescription
                            isError = true
                        }
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(passphrase.count < 8)

                    if !generatedUri.isEmpty {
                        Button(L("action.copy_logs")) {
                            NSPasteboard.general.clearContents()
                            NSPasteboard.general.setString(generatedUri, forType: .string)
                            statusMessage = L("export.copied")
                            isError = false
                        }
                    }
                }

                if let qrImage = renderQrImage(from: generatedUri), !generatedUri.isEmpty {
                    HStack {
                        Spacer()
                        Image(nsImage: qrImage)
                            .interpolation(.none)
                            .resizable()
                            .scaledToFit()
                            .frame(width: 190, height: 190)
                            .padding(10)
                            .background(Color.white, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        Spacer()
                    }
                }
            } else {
                TextField("pidesk://import?v=1&data=...", text: $importUri, axis: .vertical)
                    .textFieldStyle(.roundedBorder)
                    .lineLimit(3...5)
                    .font(.caption.monospaced())

                SecureField(L("export.passphrase"), text: $passphrase)
                    .textFieldStyle(.roundedBorder)

                Button(L("export.import_action")) {
                    do {
                        let count = try appState.importHostsEncrypted(uri: importUri, passphrase: passphrase)
                        statusMessage = "\(count) Host(s) imported"
                        isError = false
                    } catch {
                        statusMessage = error.localizedDescription
                        isError = true
                    }
                }
                .buttonStyle(.borderedProminent)
                .disabled(importUri.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || passphrase.isEmpty)
            }

            if let msg = statusMessage {
                Text(msg)
                    .font(.caption)
                    .foregroundStyle(isError ? Color.red : Color.green)
            }
        }
        .padding(18)
        .frame(width: 440)
    }

    private func renderQrImage(from string: String) -> NSImage? {
        guard !string.isEmpty else { return nil }
        qrFilter.message = Data(string.utf8)
        qrFilter.correctionLevel = "M"
        guard let outputImage = qrFilter.outputImage else { return nil }
        let scaled = outputImage.transformed(by: CGAffineTransform(scaleX: 8, y: 8))
        guard let cgImg = context.createCGImage(scaled, from: scaled.extent) else { return nil }
        return NSImage(cgImage: cgImg, size: NSSize(width: scaled.extent.width, height: scaled.extent.height))
    }
}
