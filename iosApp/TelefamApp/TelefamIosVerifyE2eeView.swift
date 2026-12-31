import AVFoundation
import CoreImage
import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit

struct TelefamIosVerifyE2eeView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.colorScheme) private var colorScheme

    let peerName: String
    let state: TelefamIosE2eeVerificationResult
    let accentColor: Color
    let onRetry: () -> Void
    let onToast: (String) -> Void

    @State private var showScanner: Bool = false
    @State private var manualInput: String = ""
    @State private var matchResult: Bool? = nil

    private var qrContext: CIContext { CIContext() }

    var body: some View {
        NavigationStack {
            Group {
                switch state {
                case .loading:
                    VStack(spacing: 14) {
                        ProgressView()
                            .tint(accentColor)
                            .scaleEffect(1.15)
                        Text("Loading safety number...")
                            .font(.system(size: 14, weight: .medium))
                            .foregroundColor(.secondary)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)

                case .notStarted:
                    VStack(spacing: 14) {
                        Image(systemName: "lock.shield")
                            .font(.system(size: 40))
                            .foregroundColor(accentColor)
                        Text("Start a conversation first")
                            .font(.system(size: 17, weight: .bold))
                        Button("Done") { dismiss() }
                            .buttonStyle(.borderedProminent)
                            .tint(accentColor)
                    }
                    .padding(24)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)

                case .error(let message):
                    VStack(spacing: 14) {
                        Image(systemName: "exclamationmark.shield")
                            .font(.system(size: 38))
                            .foregroundColor(TelefamPalette.crimson)
                        Text(message)
                            .font(.system(size: 14.5))
                            .multilineTextAlignment(.center)
                            .foregroundColor(.primary)
                        Button("Retry", action: onRetry)
                            .buttonStyle(.borderedProminent)
                            .tint(accentColor)
                    }
                    .padding(24)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)

                case .ready(let fp):
                    ScrollView {
                        VStack(spacing: 18) {
                            HStack(spacing: 6) {
                                Image(systemName: "lock.fill")
                                    .font(.system(size: 12, weight: .semibold))
                                Text(fp.protocolLabel)
                                    .font(.system(size: 12.5, weight: .semibold))
                            }
                            .foregroundColor(accentColor)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                            .background(accentColor.opacity(0.14))
                            .clipShape(Capsule())

                            if let qrImg = generateQrImage(from: fp.qrPayload) {
                                Image(uiImage: qrImg)
                                    .interpolation(.none)
                                    .resizable()
                                    .scaledToFit()
                                    .frame(width: 210, height: 210)
                                    .padding(14)
                                    .background(Color.white)
                                    .clipShape(RoundedRectangle(cornerRadius: 18))
                                    .shadow(color: .black.opacity(0.08), radius: 8, y: 3)
                            }

                            VStack(spacing: 10) {
                                let rows = stride(from: 0, to: fp.groups.count, by: 4).map {
                                    Array(fp.groups[$0..<min($0 + 4, fp.groups.count)])
                                }
                                ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                                    HStack(spacing: 0) {
                                        ForEach(Array(row.enumerated()), id: \.offset) { _, group in
                                            Text(group)
                                                .font(.system(size: 16, weight: .bold, design: .monospaced))
                                                .frame(maxWidth: .infinity)
                                        }
                                    }
                                }
                            }
                            .padding(16)
                            .background(colorScheme == .dark ? Color(.secondarySystemBackground) : Color(.systemBackground))
                            .clipShape(RoundedRectangle(cornerRadius: 16))
                            .overlay(
                                RoundedRectangle(cornerRadius: 16)
                                    .stroke(Color.primary.opacity(0.10), lineWidth: 1)
                            )

                            HStack(spacing: 10) {
                                Button {
                                    UIPasteboard.general.string = fp.fullDigits
                                    onToast("Copied")
                                } label: {
                                    Label("Copy", systemImage: "doc.on.doc")
                                        .frame(maxWidth: .infinity, minHeight: 44)
                                }
                                .buttonStyle(.bordered)

                                Button {
                                    showScanner = true
                                } label: {
                                    Label("Scan QR", systemImage: "qrcode.viewfinder")
                                        .frame(maxWidth: .infinity, minHeight: 44)
                                }
                                .buttonStyle(.borderedProminent)
                                .tint(accentColor)
                            }

                            VStack(spacing: 10) {
                                TextField("Paste safety number or code", text: $manualInput)
                                    .textFieldStyle(.roundedBorder)
                                    .textInputAutocapitalization(.never)
                                    .autocorrectionDisabled()
                                    .onChange(of: manualInput) { _ in matchResult = nil }

                                Button("Check match") {
                                    matchResult = fp.matchesInput(manualInput)
                                }
                                .buttonStyle(.bordered)
                                .disabled(manualInput.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                                .frame(maxWidth: .infinity, minHeight: 44)
                            }

                            if let result = matchResult {
                                HStack(spacing: 8) {
                                    Image(systemName: result ? "checkmark.seal.fill" : "xmark.octagon.fill")
                                    Text(result ? "Verified match" : "Codes do not match")
                                        .font(.system(size: 14, weight: .semibold))
                                }
                                .foregroundColor(result ? .green : TelefamPalette.crimson)
                                .padding(.vertical, 12)
                                .frame(maxWidth: .infinity)
                                .background((result ? Color.green : TelefamPalette.crimson).opacity(0.14))
                                .clipShape(RoundedRectangle(cornerRadius: 12))
                            }
                        }
                        .padding(20)
                    }
                    .sheet(isPresented: $showScanner) {
                        TelefamIosQrScannerSheet(accentColor: accentColor) { scanned in
                            showScanner = false
                            manualInput = scanned
                            let matched = fp.matchesInput(scanned)
                            matchResult = matched
                            onToast(matched ? "Verified match" : "Codes do not match")
                        }
                    }
                }
            }
            .navigationTitle(peerName.isEmpty ? "Verify E2EE" : peerName)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { dismiss() }
                }
            }
        }
    }

    private func generateQrImage(from payload: String) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(payload.utf8)
        filter.correctionLevel = "M"
        guard let output = filter.outputImage else { return nil }
        let scaled = output.transformed(by: CGAffineTransform(scaleX: 8, y: 8))
        guard let cgImage = qrContext.createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: cgImage)
    }
}

private struct TelefamIosQrScannerSheet: View {
    @Environment(\.dismiss) private var dismiss
    let accentColor: Color
    let onScanned: (String) -> Void

    @State private var permissionStatus: AVAuthorizationStatus = AVCaptureDevice.authorizationStatus(for: .video)

    var body: some View {
        NavigationStack {
            Group {
                if permissionStatus == .authorized {
                    TelefamIosQrCameraPreview(onScanned: onScanned)
                        .ignoresSafeArea(edges: .bottom)
                } else if permissionStatus == .notDetermined {
                    VStack(spacing: 14) {
                        Image(systemName: "camera.viewfinder")
                            .font(.system(size: 42))
                            .foregroundColor(accentColor)
                        Button("Allow Camera") {
                            AVCaptureDevice.requestAccess(for: .video) { granted in
                                DispatchQueue.main.async {
                                    permissionStatus = granted ? .authorized : .denied
                                }
                            }
                        }
                        .buttonStyle(.borderedProminent)
                        .tint(accentColor)
                    }
                } else {
                    VStack(spacing: 14) {
                        Image(systemName: "camera.fill")
                            .font(.system(size: 38))
                            .foregroundColor(.secondary)
                        Text("Camera permission disabled")
                            .font(.system(size: 15, weight: .semibold))
                        Button("Open Settings") {
                            if let url = URL(string: UIApplication.openSettingsURLString) {
                                UIApplication.shared.open(url)
                            }
                        }
                        .buttonStyle(.bordered)
                    }
                }
            }
            .navigationTitle("Scan QR")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
        }
    }
}

private struct TelefamIosQrCameraPreview: UIViewControllerRepresentable {
    let onScanned: (String) -> Void

    func makeUIViewController(context: Context) -> ScannerVC {
        let vc = ScannerVC()
        vc.onScanned = onScanned
        return vc
    }

    func updateUIViewController(_ uiViewController: ScannerVC, context: Context) {}

    final class ScannerVC: UIViewController, AVCaptureMetadataOutputObjectsDelegate {
        var onScanned: ((String) -> Void)?
        private let session = AVCaptureSession()
        private var previewLayer: AVCaptureVideoPreviewLayer?
        private var didEmit = false

        override func viewDidLoad() {
            super.viewDidLoad()
            view.backgroundColor = .black
            guard let device = AVCaptureDevice.default(for: .video),
                  let input = try? AVCaptureDeviceInput(device: device),
                  session.canAddInput(input) else { return }
            session.addInput(input)
            let output = AVCaptureMetadataOutput()
            guard session.canAddOutput(output) else { return }
            session.addOutput(output)
            output.setMetadataObjectsDelegate(self, queue: .main)
            output.metadataObjectTypes = [.qr]

            let layer = AVCaptureVideoPreviewLayer(session: session)
            layer.videoGravity = .resizeAspectFill
            layer.frame = view.bounds
            view.layer.addSublayer(layer)
            previewLayer = layer
            DispatchQueue.global(qos: .userInitiated).async { [weak self] in
                self?.session.startRunning()
            }
        }

        override func viewDidLayoutSubviews() {
            super.viewDidLayoutSubviews()
            previewLayer?.frame = view.bounds
        }

        override func viewWillDisappear(_ animated: Bool) {
            super.viewWillDisappear(animated)
            if session.isRunning {
                DispatchQueue.global(qos: .userInitiated).async { [weak self] in
                    self?.session.stopRunning()
                }
            }
        }

        func metadataOutput(_ output: AVCaptureMetadataOutput, didOutput metadataObjects: [AVMetadataObject], from connection: AVCaptureConnection) {
            guard !didEmit,
                  let obj = metadataObjects.first as? AVMetadataMachineReadableCodeObject,
                  obj.type == .qr,
                  let value = obj.stringValue,
                  !value.isEmpty else { return }
            didEmit = true
            session.stopRunning()
            onScanned?(value)
        }
    }
}
