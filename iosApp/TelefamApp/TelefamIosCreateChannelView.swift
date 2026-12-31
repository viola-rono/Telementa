import PhotosUI
import SwiftUI
import UIKit

private enum IosChannelUsernameStatus: Equatable {
    case idle
    case checking
    case available
    case invalid
    case reserved
    case taken
    case offline
}

private struct IosCreatedChannelSummary: Identifiable, Decodable {
    let channelId: String
    let name: String
    let username: String
    let handleUrl: String
    let description: String
    let visibility: String
    let inviteEnabled: Bool
    let inviteLink: String
    let memberCount: Int

    var id: String { channelId }

    enum CodingKeys: String, CodingKey {
        case channelId = "channel_id"
        case name
        case username
        case handleUrl = "handle_url"
        case description
        case visibility
        case inviteEnabled = "invite_enabled"
        case inviteLink = "invite_link"
        case memberCount = "member_count"
    }
}

private struct IosChannelUsernameCheckResponse: Decodable {
    let success: Bool
    let username: String?
    let available: Bool
    let reason: String?
}

private struct IosCreateChannelResponse: Decodable {
    let success: Bool
    let channel: IosCreatedChannelSummary?
    let error: String?
}

private let iosChannelReservedUsernames: Set<String> = [
    "admin", "administrator", "support", "telefam", "official", "security",
    "settings", "notifications", "explore", "discover", "channels", "channel",
    "chats", "login", "signup", "profile", "stars", "billing", "payments",
    "system", "helpdesk", "moderator", "verified", "privacy", "terms",
]

private func normalizeIosChannelUsername(_ raw: String) -> String {
    var clean = raw.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
    while clean.hasPrefix("@") {
        clean.removeFirst()
    }
    return clean
}

private func validateIosChannelUsername(_ normalized: String) -> String? {
    guard let regex = try? NSRegularExpression(pattern: "^[a-z][a-z0-9_]{4,31}$") else {
        return "invalid_format"
    }
    let range = NSRange(location: 0, length: normalized.utf16.count)
    if regex.firstMatch(in: normalized, options: [], range: range) == nil
        || normalized.contains("__")
        || normalized.hasSuffix("_") {
        return "invalid_format"
    }
    if iosChannelReservedUsernames.contains(normalized) {
        return "reserved"
    }
    return nil
}

struct TelefamIosCreateChannelView: View {
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss

    @ObservedObject var sessionStore: TelefamIosSessionStore
    let serverURL: URL
    let onDone: () -> Void

    @State private var channelName: String = ""
    @State private var usernameInput: String = ""
    @State private var channelDescription: String = ""
    @State private var channelType: String = "public"
    @State private var inviteLinkEnabled: Bool = false

    @State private var pickerItem: PhotosPickerItem? = nil
    @State private var rawPickedImage: UIImage? = nil
    @State private var showCropSheet: Bool = false
    @State private var previewImage: UIImage? = nil
    @State private var croppedJpegData: Data? = nil
    @State private var cropCx: Float = 0.5
    @State private var cropCy: Float = 0.5
    @State private var cropScale: Float = 1.1

    @State private var usernameStatus: IosChannelUsernameStatus = .idle
    @State private var checkTask: Task<Void, Never>? = nil
    @State private var isSubmitting: Bool = false
    @State private var errorMessage: String? = nil
    @State private var clientOpId: String = "ch_\(UUID().uuidString)"
    @State private var createdSummary: IosCreatedChannelSummary? = nil
    @State private var copiedBadge: String? = nil

    private let crimson = Color(red: 229 / 255, green: 9 / 255, blue: 43 / 255)
    private let successGreen = Color(red: 34 / 255, green: 197 / 255, blue: 94 / 255)

    private var isDark: Bool { colorScheme == .dark }
    private var canvasBg: Color { isDark ? Color.black : Color(red: 0.965, green: 0.969, blue: 0.976) }
    private var cardBg: Color { isDark ? Color(red: 0.078, green: 0.078, blue: 0.082) : Color.white }
    private var cardBorder: Color { isDark ? Color(red: 0.133, green: 0.133, blue: 0.149) : Color(red: 0.898, green: 0.906, blue: 0.922) }
    private var primaryText: Color { isDark ? .white : Color(red: 0.067, green: 0.075, blue: 0.094) }
    private var secondaryText: Color { isDark ? Color(red: 0.62, green: 0.643, blue: 0.69) : Color(red: 0.373, green: 0.4, blue: 0.451) }
    private var backBtnBg: Color { isDark ? Color(red: 0.106, green: 0.106, blue: 0.118) : Color(red: 0.918, green: 0.925, blue: 0.937) }
    private var idleRadioBorder: Color { isDark ? Color(red: 0.816, green: 0.831, blue: 0.863) : Color(red: 0.482, green: 0.51, blue: 0.565) }

    private var normalizedUsername: String { normalizeIosChannelUsername(usernameInput) }
    private var privateInviteLocked: Bool { channelType == "private" }
    private var canSubmit: Bool {
        !isSubmitting &&
        !channelName.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
        usernameStatus == .available
    }

    var body: some View {
        ZStack {
            canvasBg.ignoresSafeArea()

            VStack(spacing: 0) {
                // Header
                HStack {
                    Button {
                        dismiss()
                    } label: {
                        Image(systemName: "arrow.left")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundColor(primaryText)
                            .frame(width: 44, height: 44)
                            .background(backBtnBg)
                            .clipShape(Circle())
                    }
                    .accessibilityLabel("Back")

                    Spacer()

                    Text("Create Channel")
                        .font(.system(size: 20, weight: .bold))
                        .foregroundColor(primaryText)

                    Spacer()

                    Color.clear.frame(width: 44, height: 44)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)

                ScrollView {
                    VStack(spacing: 14) {
                        // Avatar circle + Upload Photo pill
                        VStack(spacing: 12) {
                            PhotosPicker(selection: $pickerItem, matching: .images) {
                                ZStack {
                                    Circle()
                                        .fill(isDark ? Color(red: 0.04, green: 0.04, blue: 0.045) : Color.white)
                                        .frame(width: 124, height: 124)
                                    if let img = previewImage {
                                        Image(uiImage: img)
                                            .resizable()
                                            .scaledToFill()
                                            .frame(width: 124, height: 124)
                                            .clipShape(Circle())
                                    } else {
                                        Image(systemName: "camera.fill")
                                            .font(.system(size: 40, weight: .medium))
                                            .foregroundColor(primaryText)
                                            .overlay(alignment: .bottomTrailing) {
                                                Image(systemName: "plus.circle.fill")
                                                    .font(.system(size: 22))
                                                    .foregroundColor(primaryText)
                                                    .background(Circle().fill(cardBg).padding(2))
                                                    .offset(x: 6, y: 6)
                                            }
                                    }
                                }
                                .overlay(Circle().stroke(crimson, lineWidth: 2.5))
                            }
                            .accessibilityLabel("Channel photo")

                            HStack(spacing: 10) {
                                PhotosPicker(selection: $pickerItem, matching: .images) {
                                    Text(previewImage == nil ? "Upload Photo" : "Change Photo")
                                        .font(.system(size: 14, weight: .semibold))
                                        .foregroundColor(.white)
                                        .padding(.horizontal, 24)
                                        .padding(.vertical, 10)
                                        .background(crimson)
                                        .clipShape(Capsule())
                                }

                                if previewImage != nil {
                                    Button("Remove") {
                                        previewImage = nil
                                        croppedJpegData = nil
                                    }
                                    .font(.system(size: 13.5, weight: .medium))
                                    .foregroundColor(secondaryText)
                                    .frame(minHeight: 44)
                                }
                            }
                        }
                        .padding(.top, 4)
                        .padding(.bottom, 6)

                        // Card 1: Channel Name
                        formCard {
                            HStack(alignment: .center, spacing: 14) {
                                Image(systemName: "tag")
                                    .font(.system(size: 22, weight: .semibold))
                                    .foregroundColor(crimson)
                                    .frame(width: 28)

                                VStack(alignment: .leading, spacing: 6) {
                                    Text("Channel Name")
                                        .font(.system(size: 14, weight: .medium))
                                        .foregroundColor(primaryText)

                                    TextField("Telefam Updates", text: $channelName)
                                        .font(.system(size: 17))
                                        .foregroundColor(primaryText)
                                        .onChange(of: channelName) { val in
                                            if val.count > 80 { channelName = String(val.prefix(80)) }
                                        }

                                    Rectangle().fill(crimson).frame(height: 1.5)
                                }
                            }
                        }

                        // Card 2: Username
                        formCard {
                            HStack(alignment: .center, spacing: 14) {
                                Image(systemName: "at")
                                    .font(.system(size: 23, weight: .bold))
                                    .foregroundColor(crimson)
                                    .frame(width: 28)

                                VStack(alignment: .leading, spacing: 6) {
                                    Text("Username")
                                        .font(.system(size: 14, weight: .medium))
                                        .foregroundColor(primaryText)

                                    HStack(spacing: 8) {
                                        TextField("telefam_updates", text: $usernameInput)
                                            .font(.system(size: 17))
                                            .foregroundColor(primaryText)
                                            .autocapitalization(.none)
                                            .disableAutocorrection(true)
                                            .onChange(of: usernameInput) { val in
                                                let filtered = String(val.lowercased().filter {
                                                    ($0 >= "a" && $0 <= "z") || ($0 >= "0" && $0 <= "9") || $0 == "_"
                                                }.prefix(32))
                                                if filtered != val { usernameInput = filtered }
                                                errorMessage = nil
                                                scheduleUsernameCheck(filtered)
                                            }

                                        usernameStatusIcon
                                    }

                                    Rectangle().fill(crimson).frame(height: 1.5)

                                    Text(usernameHelperText)
                                        .font(.system(size: 13))
                                        .foregroundColor(usernameHelperColor)
                                        .lineLimit(1)
                                }
                            }
                        }

                        // Card 3: Channel Description
                        formCard {
                            HStack(alignment: .top, spacing: 14) {
                                Image(systemName: "text.alignleft")
                                    .font(.system(size: 22, weight: .semibold))
                                    .foregroundColor(crimson)
                                    .frame(width: 28)
                                    .padding(.top, 2)

                                VStack(alignment: .leading, spacing: 6) {
                                    Text("Channel Description")
                                        .font(.system(size: 14, weight: .medium))
                                        .foregroundColor(primaryText)

                                    TextField("Tell people about your channel…", text: $channelDescription, axis: .vertical)
                                        .font(.system(size: 16))
                                        .foregroundColor(primaryText)
                                        .lineLimit(2...5)
                                        .onChange(of: channelDescription) { val in
                                            if val.count > 255 { channelDescription = String(val.prefix(255)) }
                                        }

                                    HStack {
                                        Spacer()
                                        Text("\(channelDescription.count)/255")
                                            .font(.system(size: 13, weight: .medium))
                                            .foregroundColor(secondaryText)
                                    }
                                }
                            }
                        }

                        // Card 4: Channel Type
                        formCard {
                            VStack(alignment: .leading, spacing: 14) {
                                Text("Channel Type")
                                    .font(.system(size: 17, weight: .bold))
                                    .foregroundColor(primaryText)

                                radioRow(
                                    title: "Public Channel",
                                    subtitle: "Anyone can find and join your channel.",
                                    selected: channelType == "public"
                                ) {
                                    channelType = "public"
                                }

                                radioRow(
                                    title: "Private Channel",
                                    subtitle: "Only people with an invite link can join.",
                                    selected: channelType == "private"
                                ) {
                                    channelType = "private"
                                    inviteLinkEnabled = true
                                }
                            }
                        }

                        // Card 5: Invite Link Toggle
                        formCard {
                            HStack(spacing: 14) {
                                Image(systemName: "link")
                                    .font(.system(size: 21, weight: .semibold))
                                    .foregroundColor(crimson)
                                    .frame(width: 28)

                                VStack(alignment: .leading, spacing: 2) {
                                    Text("Invite Link")
                                        .font(.system(size: 16, weight: .semibold))
                                        .foregroundColor(primaryText)
                                    Text("Create an invite link for your channel.")
                                        .font(.system(size: 13))
                                        .foregroundColor(secondaryText)
                                }

                                Spacer()

                                Toggle(
                                    "",
                                    isOn: Binding(
                                        get: { inviteLinkEnabled || privateInviteLocked },
                                        set: { if !privateInviteLocked { inviteLinkEnabled = $0 } }
                                    )
                                )
                                .labelsHidden()
                                .tint(crimson)
                                .disabled(privateInviteLocked)
                            }
                        }

                        if let err = errorMessage, !err.isEmpty {
                            Text(err)
                                .font(.system(size: 13.5, weight: .medium))
                                .foregroundColor(crimson)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .padding(.horizontal, 4)
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                    .frame(maxWidth: 600)
                    .frame(maxWidth: .infinity)
                }

                // Bottom full-width crimson CTA
                Button {
                    Task { await submitChannel() }
                } label: {
                    Group {
                        if isSubmitting {
                            ProgressView().tint(.white)
                        } else {
                            Text("Create Channel")
                                .font(.system(size: 17, weight: .semibold))
                                .foregroundColor(.white)
                        }
                    }
                    .frame(maxWidth: .infinity)
                    .frame(height: 54)
                    .background(crimson.opacity(canSubmit ? 1.0 : 0.42))
                    .clipShape(RoundedRectangle(cornerRadius: 18))
                }
                .disabled(!canSubmit)
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .frame(maxWidth: 600)
            }
        }
        .onChange(of: pickerItem) { newItem in
            guard let newItem else { return }
            Task {
                if let data = try? await newItem.loadTransferable(type: Data.self),
                   let img = UIImage(data: data) {
                    rawPickedImage = img
                    showCropSheet = true
                }
            }
        }
        .sheet(isPresented: $showCropSheet) {
            if let img = rawPickedImage {
                IosChannelAvatarCropSheet(
                    image: img,
                    accent: crimson,
                    onCancel: {
                        showCropSheet = false
                        pickerItem = nil
                    },
                    onConfirm: { jpeg, preview, cx, cy, scale in
                        croppedJpegData = jpeg
                        previewImage = preview
                        cropCx = cx
                        cropCy = cy
                        cropScale = scale
                        showCropSheet = false
                        pickerItem = nil
                    }
                )
            }
        }
        .overlay {
            if let summary = createdSummary {
                summaryModal(summary)
            }
        }
        .onDisappear {
            checkTask?.cancel()
        }
    }

    @ViewBuilder
    private var usernameStatusIcon: some View {
        switch usernameStatus {
        case .checking:
            ProgressView()
                .scaleEffect(0.85)
                .frame(width: 22, height: 22)
        case .available:
            Image(systemName: "checkmark.circle.fill")
                .font(.system(size: 21))
                .foregroundColor(successGreen)
        case .invalid, .reserved, .taken:
            Image(systemName: "xmark.circle.fill")
                .font(.system(size: 21))
                .foregroundColor(crimson)
        case .idle, .offline:
            Color.clear.frame(width: 22, height: 22)
        }
    }

    private var usernameHelperText: String {
        switch usernameStatus {
        case .invalid: return "Use 5–32 lowercase letters, numbers, or underscores."
        case .reserved: return "This username is reserved."
        case .taken: return "Username is already taken."
        default: return "t.me/\(normalizedUsername.isEmpty ? "username" : normalizedUsername)"
        }
    }

    private var usernameHelperColor: Color {
        switch usernameStatus {
        case .invalid, .reserved, .taken: return crimson
        default: return secondaryText
        }
    }

    @ViewBuilder
    private func formCard<Content: View>(@ViewBuilder content: () -> Content) -> some View {
        content()
            .padding(.horizontal, 16)
            .padding(.vertical, 14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(cardBg)
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(cardBorder, lineWidth: 1))
    }

    private func radioRow(title: String, subtitle: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                ZStack {
                    Circle()
                        .stroke(selected ? crimson : idleRadioBorder, lineWidth: 2.2)
                        .frame(width: 24, height: 24)
                    if selected {
                        Circle()
                            .fill(crimson)
                            .frame(width: 12, height: 12)
                    }
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundColor(primaryText)
                    Text(subtitle)
                        .font(.system(size: 13))
                        .foregroundColor(secondaryText)
                        .multilineTextAlignment(.leading)
                }
                Spacer()
            }
            .frame(minHeight: 44)
        }
        .buttonStyle(.plain)
    }

    private func summaryModal(_ summary: IosCreatedChannelSummary) -> some View {
        ZStack {
            Color.black.opacity(0.6).ignoresSafeArea()

            VStack(spacing: 14) {
                ZStack {
                    Circle()
                        .fill(successGreen.opacity(0.14))
                        .frame(width: 74, height: 74)
                    if let img = previewImage {
                        Image(uiImage: img)
                            .resizable()
                            .scaledToFill()
                            .frame(width: 74, height: 74)
                            .clipShape(Circle())
                    } else {
                        Image(systemName: "checkmark")
                            .font(.system(size: 30, weight: .bold))
                            .foregroundColor(successGreen)
                    }
                }
                .overlay(Circle().stroke(successGreen, lineWidth: 2))

                Text("Channel Created")
                    .font(.system(size: 19, weight: .bold))
                    .foregroundColor(primaryText)

                Text(summary.name)
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundColor(primaryText)
                    .lineLimit(1)

                Text(summary.visibility == "private" ? "Private Channel" : "Public Channel")
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundColor(crimson)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 5)
                    .background(crimson.opacity(0.14))
                    .clipShape(Capsule())

                summaryCopyRow(summary.handleUrl)
                if !summary.inviteLink.isEmpty {
                    summaryCopyRow(summary.inviteLink)
                }

                if let copiedBadge {
                    Text(copiedBadge)
                        .font(.system(size: 12.5, weight: .medium))
                        .foregroundColor(successGreen)
                }

                Button {
                    createdSummary = nil
                    onDone()
                    dismiss()
                } label: {
                    Text("Done")
                        .font(.system(size: 15.5, weight: .semibold))
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity)
                        .frame(height: 48)
                        .background(crimson)
                        .clipShape(RoundedRectangle(cornerRadius: 14))
                }
                .padding(.top, 4)
            }
            .padding(22)
            .background(cardBg)
            .clipShape(RoundedRectangle(cornerRadius: 22))
            .overlay(RoundedRectangle(cornerRadius: 22).stroke(cardBorder, lineWidth: 1))
            .padding(.horizontal, 24)
            .frame(maxWidth: 420)
        }
    }

    private func summaryCopyRow(_ label: String) -> some View {
        HStack {
            Text(label)
                .font(.system(size: 13, weight: .medium))
                .foregroundColor(primaryText)
                .lineLimit(1)
            Spacer()
            Button("Copy Link") {
                UIPasteboard.general.string = "https://\(label)"
                copiedBadge = "Copied"
            }
            .font(.system(size: 13, weight: .semibold))
            .foregroundColor(crimson)
            .frame(minHeight: 44)
        }
        .padding(.horizontal, 12)
        .background(RoundedRectangle(cornerRadius: 12).stroke(cardBorder, lineWidth: 1))
    }

    private func scheduleUsernameCheck(_ raw: String) {
        checkTask?.cancel()
        let clean = normalizeIosChannelUsername(raw)
        if clean.isEmpty {
            usernameStatus = .idle
            return
        }
        if let localErr = validateIosChannelUsername(clean) {
            usernameStatus = localErr == "reserved" ? .reserved : .invalid
            return
        }
        usernameStatus = .checking
        checkTask = Task {
            try? await Task.sleep(nanoseconds: 350_000_000)
            if Task.isCancelled { return }
            var comps = URLComponents(url: serverURL.appendingPathComponent("v1/channels/check-username"), resolvingAgainstBaseURL: false)
            comps?.queryItems = [URLQueryItem(name: "u", value: clean)]
            guard let url = comps?.url else {
                usernameStatus = .offline
                return
            }
            var req = URLRequest(url: url)
            req.httpMethod = "GET"
            req.setValue("Bearer \(sessionStore.sessionToken)", forHTTPHeaderField: "Authorization")
            req.setValue(sessionStore.deviceFingerprint, forHTTPHeaderField: "X-Telefam-Device-FP")
            guard let (data, resp) = try? await URLSession.shared.data(for: req),
                  let http = resp as? HTTPURLResponse,
                  (200...299).contains(http.statusCode),
                  let decoded = try? JSONDecoder().decode(IosChannelUsernameCheckResponse.self, from: data) else {
                if !Task.isCancelled && normalizeIosChannelUsername(usernameInput) == clean {
                    usernameStatus = .offline
                }
                return
            }
            if !Task.isCancelled && normalizeIosChannelUsername(usernameInput) == clean {
                if decoded.available {
                    usernameStatus = .available
                } else if decoded.reason == "reserved" {
                    usernameStatus = .reserved
                } else if decoded.reason == "taken" {
                    usernameStatus = .taken
                } else {
                    usernameStatus = .invalid
                }
            }
        }
    }

    private func submitChannel() async {
        guard canSubmit else { return }
        isSubmitting = true
        errorMessage = nil

        var avatarMediaId = ""
        if let jpeg = croppedJpegData {
            guard let uploadedId = await sessionStore.uploadAvatar(jpegData: jpeg, cx: cropCx, cy: cropCy, scale: cropScale),
                  !uploadedId.isEmpty else {
                isSubmitting = false
                errorMessage = "Photo upload failed. Try again or remove the photo."
                return
            }
            avatarMediaId = uploadedId
        }

        let payload: [String: Any] = [
            "client_op_id": clientOpId,
            "name": channelName.trimmingCharacters(in: .whitespacesAndNewlines),
            "username": normalizedUsername,
            "description": String(channelDescription.trimmingCharacters(in: .whitespacesAndNewlines).prefix(255)),
            "avatar_media_id": avatarMediaId,
            "visibility": channelType,
            "invite_enabled": inviteLinkEnabled || privateInviteLocked,
        ]
        guard let body = try? JSONSerialization.data(withJSONObject: payload) else {
            isSubmitting = false
            errorMessage = "Could not encode request."
            return
        }
        var req = URLRequest(url: serverURL.appendingPathComponent("v1/channels"))
        req.httpMethod = "POST"
        req.httpBody = body
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue("Bearer \(sessionStore.sessionToken)", forHTTPHeaderField: "Authorization")
        req.setValue(sessionStore.deviceFingerprint, forHTTPHeaderField: "X-Telefam-Device-FP")

        guard let (data, resp) = try? await URLSession.shared.data(for: req),
              let http = resp as? HTTPURLResponse else {
            isSubmitting = false
            errorMessage = "Network unavailable. Please try again."
            return
        }
        isSubmitting = false
        if http.statusCode == 409 {
            usernameStatus = .taken
            errorMessage = "Username is already taken."
            return
        }
        guard (200...299).contains(http.statusCode),
              let parsed = try? JSONDecoder().decode(IosCreateChannelResponse.self, from: data),
              parsed.success,
              let ch = parsed.channel else {
            errorMessage = "Could not create channel."
            return
        }
        clientOpId = "ch_\(UUID().uuidString)"
        createdSummary = ch
    }
}

private struct IosChannelAvatarCropSheet: View {
    let image: UIImage
    let accent: Color
    let onCancel: () -> Void
    let onConfirm: (Data, UIImage, Float, Float, Float) -> Void

    @State private var scale: CGFloat = 1.1
    @State private var lastScale: CGFloat = 1.1
    @State private var offset: CGSize = .zero
    @State private var lastOffset: CGSize = .zero

    private let frameSide: CGFloat = 260

    var body: some View {
        NavigationStack {
            VStack(spacing: 24) {
                Spacer()
                ZStack {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFill()
                        .frame(width: frameSide, height: frameSide)
                        .scaleEffect(scale)
                        .offset(offset)
                        .gesture(
                            DragGesture()
                                .onChanged { value in
                                    let limit = (frameSide * (scale - 1.0)) * 0.6 + 40
                                    let nx = min(max(lastOffset.width + value.translation.width, -limit), limit)
                                    let ny = min(max(lastOffset.height + value.translation.height, -limit), limit)
                                    offset = CGSize(width: nx, height: ny)
                                }
                                .onEnded { _ in lastOffset = offset }
                        )
                        .gesture(
                            MagnificationGesture()
                                .onChanged { val in
                                    scale = min(max(lastScale * val, 1.0), 4.0)
                                }
                                .onEnded { _ in lastScale = scale }
                        )
                        .frame(width: frameSide, height: frameSide)
                        .clipShape(Circle())
                        .overlay(Circle().stroke(accent, lineWidth: 2.5))
                }
                Slider(value: $scale, in: 1.0...4.0)
                    .tint(accent)
                    .padding(.horizontal, 36)
                Spacer()
            }
            .navigationTitle("Crop Photo")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel", action: onCancel)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Use") {
                        let cx = Float(min(max(0.5 - (offset.width / max(frameSide * scale, 1)), 0.0), 1.0))
                        let cy = Float(min(max(0.5 - (offset.height / max(frameSide * scale, 1)), 0.0), 1.0))
                        let cropped = cropSquare(image: image, cx: cx, cy: cy, zoom: Float(scale))
                        let jpeg = cropped.jpegData(compressionQuality: 0.86) ?? Data()
                        onConfirm(jpeg, cropped, cx, cy, Float(scale))
                    }
                    .fontWeight(.semibold)
                }
            }
        }
    }

    private func cropSquare(image: UIImage, cx: Float, cy: Float, zoom: Float) -> UIImage {
        let renderer = UIGraphicsImageRenderer(size: image.size)
        let upright = renderer.image { _ in
            image.draw(in: CGRect(origin: .zero, size: image.size))
        }
        guard let cg = upright.cgImage else { return upright }
        let w = CGFloat(cg.width)
        let h = CGFloat(cg.height)
        let side = min(w, h) / CGFloat(max(min(zoom, 4.0), 1.0))
        let x = min(max(CGFloat(cx) * w - side / 2, 0), max(w - side, 0))
        let y = min(max(CGFloat(cy) * h - side / 2, 0), max(h - side, 0))
        guard let cut = cg.cropping(to: CGRect(x: x, y: y, width: side, height: side)) else {
            return upright
        }
        return UIImage(cgImage: cut, scale: upright.scale, orientation: .up)
    }
}
