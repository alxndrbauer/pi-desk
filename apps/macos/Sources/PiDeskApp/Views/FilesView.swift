import AppKit
import PiDeskFFI
import SwiftUI

struct FilesView: View {
    @Bindable var appState: AppState
    @ViewState private var pathInput = "~"
    @ViewState private var editorText = ""
    @ViewState private var showNewFolderAlert = false
    @ViewState private var newFolderName = ""
    @ViewState private var deleteTarget: FfiRemoteFileEntry?

    var body: some View {
        VStack(spacing: 0) {
            // Top Path & Actions Toolbar
            HStack(spacing: 8) {
                Button {
                    appState.navigateUpDirectory()
                } label: {
                    Image(systemName: "chevron.up")
                }
                .controlSize(.small)

                TextField("/home/pi", text: $pathInput)
                    .textFieldStyle(.roundedBorder)
                    .font(.callout.monospaced())
                    .onSubmit {
                        appState.loadDirectory(pathInput)
                    }

                Button(L("files.new_folder")) {
                    newFolderName = ""
                    showNewFolderAlert = true
                }
                .controlSize(.small)

                Button(L("files.upload")) {
                    let panel = NSOpenPanel()
                    panel.canChooseFiles = true
                    panel.canChooseDirectories = false
                    if panel.runModal() == .OK, let url = panel.url {
                        appState.uploadLocalFile(from: url)
                    }
                }
                .controlSize(.small)

                Button {
                    appState.loadDirectory(appState.currentRemotePath)
                } label: {
                    Image(systemName: "arrow.clockwise")
                }
                .controlSize(.small)
            }
            .padding(.horizontal, 18)
            .padding(.vertical, 10)
            .background(PiPalette.topBar)

            Rectangle().fill(PiPalette.border).frame(height: 1)

            // Split View: Directory List + File Preview/Editor
            HStack(spacing: 0) {
                // Directory List
                Group {
                    if appState.isLoadingFiles && appState.fileEntries.isEmpty {
                        ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
                    } else if appState.fileEntries.isEmpty {
                        Text(L("files.empty"))
                            .font(.callout)
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                    } else {
                        ScrollView {
                            LazyVStack(spacing: 8) {
                                ForEach(appState.fileEntries, id: \.path) { entry in
                                    FileRowCard(
                                        entry: entry,
                                        isSelected: appState.selectedFileEntry?.path == entry.path,
                                        onOpen: {
                                            if entry.kind == .directory {
                                                appState.loadDirectory(entry.path)
                                            } else {
                                                appState.previewFile(entry)
                                            }
                                        },
                                        onDownload: {
                                            let panel = NSSavePanel()
                                            panel.nameFieldStringValue = entry.name
                                            if panel.runModal() == .OK, let url = panel.url {
                                                appState.downloadFile(entry, to: url)
                                            }
                                        },
                                        onDelete: {
                                            deleteTarget = entry
                                        }
                                    )
                                }
                            }
                            .padding(14)
                        }
                    }
                }
                .frame(minWidth: 240, maxWidth: .infinity)

                Rectangle().fill(PiPalette.border).frame(width: 1)

                // File Preview / Editor Pane
                VStack(spacing: 0) {
                    if let selected = appState.selectedFileEntry {
                        HStack(spacing: 8) {
                            Image(systemName: "doc.text")
                                .foregroundStyle(Color.accentColor)
                            Text(selected.name)
                                .font(.callout.monospaced().weight(.semibold))
                                .lineLimit(1)
                            Spacer()
                            if !appState.isBinaryPreview && appState.selectedFilePreviewText != nil {
                                Button(L("files.save")) {
                                    appState.savePreviewedFile(content: editorText)
                                }
                                .buttonStyle(.borderedProminent)
                                .controlSize(.small)
                            }
                            Button(L("files.download")) {
                                let panel = NSSavePanel()
                                panel.nameFieldStringValue = selected.name
                                if panel.runModal() == .OK, let url = panel.url {
                                    appState.downloadFile(selected, to: url)
                                }
                            }
                            .controlSize(.small)
                        }
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                        .background(PiPalette.card)

                        Rectangle().fill(PiPalette.border).frame(height: 1)

                        if appState.isBinaryPreview {
                            VStack(spacing: 8) {
                                Image(systemName: "doc.zipper")
                                    .font(.largeTitle)
                                    .foregroundStyle(.secondary)
                                Text("Binary file (\(ByteCountFormatter.string(fromByteCount: Int64(selected.sizeBytes), countStyle: .file)))")
                                    .font(.callout)
                                    .foregroundStyle(.secondary)
                            }
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                        } else if appState.selectedFilePreviewText != nil {
                            TextEditor(text: $editorText)
                                .font(.system(size: 12.5, design: .monospaced))
                                .padding(8)
                                .frame(maxWidth: .infinity, maxHeight: .infinity)
                        } else {
                            ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
                        }
                    } else {
                        Text(L("files.select_hint"))
                            .font(.callout)
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                }
                .frame(minWidth: 240, maxWidth: .infinity)
                .background(PiPalette.canvas)
            }
        }
        .onAppear {
            if appState.fileEntries.isEmpty {
                appState.loadDirectory(appState.currentRemotePath)
            }
            pathInput = appState.currentRemotePath
        }
        .onChange(of: appState.currentRemotePath) { _, newVal in
            pathInput = newVal
        }
        .onChange(of: appState.selectedFilePreviewText) { _, newVal in
            editorText = newVal ?? ""
        }
        .alert(L("files.new_folder"), isPresented: $showNewFolderAlert) {
            TextField("Folder name", text: $newFolderName)
            Button(L("files.new_folder")) {
                appState.createRemoteFolder(name: newFolderName)
            }
            Button("Cancel", role: .cancel) {}
        }
        .alert("Delete \(deleteTarget?.name ?? "")?", isPresented: Binding(
            get: { deleteTarget != nil },
            set: { if !$0 { deleteTarget = nil } }
        )) {
            Button("Delete", role: .destructive) {
                if let target = deleteTarget {
                    appState.deleteRemoteEntry(target)
                }
                deleteTarget = nil
            }
            Button("Cancel", role: .cancel) {
                deleteTarget = nil
            }
        }
    }
}

private struct FileRowCard: View {
    let entry: FfiRemoteFileEntry
    let isSelected: Bool
    let onOpen: () -> Void
    let onDownload: () -> Void
    let onDelete: () -> Void

    var body: some View {
        PiCard(isHighlighted: isSelected, padding: 10) {
            HStack(spacing: 10) {
                Image(systemName: entry.kind == .directory ? "folder.fill" : "doc.text")
                    .foregroundStyle(entry.kind == .directory ? Color.accentColor : Color.secondary)
                    .frame(width: 20)

                VStack(alignment: .leading, spacing: 2) {
                    Text(entry.name)
                        .font(.callout.weight(.medium))
                        .lineLimit(1)
                    Text("\(entry.permissions) · \(entry.kind == .directory ? "dir" : ByteCountFormatter.string(fromByteCount: Int64(entry.sizeBytes), countStyle: .file))")
                        .font(.caption2.monospaced())
                        .foregroundStyle(.secondary)
                }

                Spacer()

                if entry.kind != .directory {
                    Button(action: onDownload) {
                        Image(systemName: "arrow.down.circle")
                    }
                    .buttonStyle(.plain)
                    .foregroundStyle(.secondary)
                }

                Button(action: onDelete) {
                    Image(systemName: "trash")
                }
                .buttonStyle(.plain)
                .foregroundStyle(.red.opacity(0.8))
            }
            .contentShape(Rectangle())
            .onTapGesture(perform: onOpen)
        }
    }
}
