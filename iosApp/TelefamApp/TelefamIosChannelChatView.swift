import CryptoKit
import Foundation
import Security
import SwiftUI
import UIKit

// MARK: - Models (Device-to-Server Encryption Only — No E2EE)

struct TelefamIosChannelDetail: Codable, Equatable {
    let channelId: String
    var ownerUserId: String = ""
    var name: String = "Channel"
    var username: String = ""
    var handleUrl: String = ""
    var description: String = ""
    var avatarUrl: String = ""
    var visibility: String = "public"
    var memberCount: Int = 1
    var isJoined: Bool = false
    var isMuted: Bool = false
    var userRole: String = ""
    var createdAtMs: Int64 = 0

    enum CodingKeys: String, CodingKey {
        case channelId = "channel_id"
        case ownerUserId = "owner_user_id"
        case name, username
        case handleUrl = "handle_url"
        case description
        case avatarUrl = "avatar_url"
        case visibility
        case memberCount = "member_count"
        case isJoined = "is_joined"
        case isMuted = "is_muted"
        case userRole = "user_role"
        case createdAtMs = "created_at_ms"
    }
}

struct TelefamIosChannelMessage: Codable, Identifiable, Equatable {
    let messageId: String
    let channelId: String
    let senderUserId: String
    var senderName: String = ""
    var senderAvatarUrl: String = ""
    var clientOpId: String = ""
    var messageType: String = "text"
    var bodyText: String = ""
    var mediaUrl: String = ""
    var mediaId: String = ""
    var voiceDurationMs: Int64 = 0
    var viewOnceTtlSec: Int = 0
    var deliveryStatus: String = "delivered"
    var viewCount: Int = 1
    var createdAtMs: Int64 = 0

    var id: String { clientOpId.isEmpty ? messageId : clientOpId }

    enum CodingKeys: String, CodingKey {
        case messageId = "message_id"
        case channelId = "channel_id"
        case senderUserId = "sender_user_id"
        case senderName = "sender_name"
        case senderAvatarUrl = "sender_avatar_url"
        case clientOpId = "client_op_id"
        case messageType = "message_type"
        case bodyText = "body_text"
        case mediaUrl = "media_url"
        case mediaId = "media_id"
        case voiceDurationMs = "voice_duration_ms"
        case viewOnceTtlSec = "view_once_ttl_sec"
        case deliveryStatus = "delivery_status"
        case viewCount = "view_count"
        case createdAtMs = "created_at_ms"
    }
}

private struct IosChannelSnapshot: Codable {
    var detail: TelefamIosChannelDetail?
    var messages: [TelefamIosChannelMessage]
    var hasMore: Bool
    var updatedAtMs: Int64
}

private struct IosChannelDetailResponse: Decodable {
    let success: Bool
    let channel: TelefamIosChannelDetail?
}

private struct IosChannelJoinResponse: Decodable {
    let success: Bool
    let isJoined: Bool
    let isMuted: Bool
    let userRole: String?
    let memberCount: Int

    enum CodingKeys: String, CodingKey {
        case success
        case isJoined = "is_joined"
        case isMuted = "is_muted"
        case userRole = "user_role"
        case memberCount = "member_count"
    }
}

private struct IosChannelMessagesResponse: Decodable {
    let success: Bool
    let messages: [TelefamIosChannelMessage]
    let hasMore: Bool

    enum CodingKeys: String, CodingKey {
        case success, messages
        case hasMore = "has_more"
    }
}

private struct IosChannelMessageSingleResponse: Decodable {
    let success: Bool
    let message: TelefamIosChannelMessage?
}

private struct IosChannelViewsResponse: Decodable {
    let success: Bool
    let viewCounts: [String: Int]?

    enum CodingKeys: String, CodingKey {
        case success
        case viewCounts = "view_counts"
    }
}

// MARK: - Keychain-backed AES-256-GCM Encrypted Local Cache

private enum TelefamIosChannelCacheVault {
    private static func hashId(_ raw: String) -> String {
        let digest = SHA256.hash(data: Data(raw.trimmingCharacters(in: .whitespacesAndNewlines).utf8))
        return digest.prefix(16).map { String(format: "%02x", $0) }.joined()
    }

    private static func keyAccount(_ userId: String) -> String {
        "telefam.channel.vault.key.\(hashId(userId))"
    }

    private static func loadOrCreateKey(userId: String) -> SymmetricKey {
        let account = keyAccount(userId)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var ref: AnyObject?
        if SecItemCopyMatching(query as CFDictionary, &ref) == errSecSuccess,
           let data = ref as? Data,
           data.count == 32 {
            return SymmetricKey(data: data)
        }
        let key = SymmetricKey(size: .bits256)
        let raw = key.withUnsafeBytes { Data($0) }
        let addQuery: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrAccount as String: account,
            kSecValueData as String: raw,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]
        SecItemDelete(addQuery as CFDictionary)
        SecItemAdd(addQuery as CFDictionary, nil)
        return key
    }

    private static func cacheURL(userId: String, channelId: String) -> URL {
        let dir = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("TelefamChannelVault", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        var rv = URLResourceValues()
        rv.isExcludedFromBackup = true
        var mutableDir = dir
        try? mutableDir.setResourceValues(rv)
        return dir.appendingPathComponent("ch_\(hashId(userId))_\(hashId(channelId)).enc")
    }

    static func save(_ snapshot: IosChannelSnapshot, userId: String, channelId: String) {
        guard !userId.isEmpty, !channelId.isEmpty else { return }
        guard let json = try? JSONEncoder().encode(snapshot) else { return }
        let key = loadOrCreateKey(userId: userId)
        guard let sealed = try? AES.GCM.seal(json, using: key),
              let combined = sealed.combined else { return }
        try? combined.write(to: cacheURL(userId: userId, channelId: channelId), options: .atomic)
    }

    static func load(userId: String, channelId: String) -> IosChannelSnapshot? {
        guard !userId.isEmpty, !channelId.isEmpty else { return nil }
        guard let combined = try? Data(contentsOf: cacheURL(userId: userId, channelId: channelId)) else { return nil }
        let key = loadOrCreateKey(userId: userId)
        guard let box = try? AES.GCM.SealedBox(combined: combined),
              let plain = try? AES.GCM.open(box, using: key) else { return nil }
        return try? JSONDecoder().decode(IosChannelSnapshot.self, from: plain)
    }
}

private func formatIosChannelViews(_ count: Int) -> String {
    let safe = max(0, count)
    if safe >= 1_000_000 {
        return String(format: "%.1fM", Double(safe) / 1_000_000.0).replacingOccurrences(of: ".0M", with: "M")
    }
    if safe >= 1_000 {
        return String(format: "%.1fK", Double(safe) / 1_000.0).replacingOccurrences(of: ".0K", with: "K")
    }
    return "\(safe)"
}

// MARK: - Broadcast Channel Conversation View

struct TelefamIosChannelChatView: View {
    let channelId: String
    let apiBaseURL: String
    let accessToken: String
    let deviceFingerprint: String
    let currentUserId: String
    let currentUserName: String
    let currentUserAvatarUrl: String
    let chatPrivacy: ChatPrivacySettingsState
    let onBack: () -> Void

    @Environment(\.colorScheme) private var colorScheme

    @State private var detail: TelefamIosChannelDetail
    @State private var messages: [TelefamIosChannelMessage] = []
    @State private var hasMore: Bool = false
    @State private var isLoadingInitial: Bool = true
    @State private var showSkeleton: Bool = false
    @State private var isLoadingMore: Bool = false
    @State private var isJoining: Bool = false
    @State private var composerText: String = ""
    @State private var showGifPicker: Bool = false
    @State private var voiceViewOnce: Bool = false
    @State private var toastText: String? = nil
    @State private var reportedViewIds: Set<String> = []
    @State private var gifQuery: String = ""
    @State private var gifResults: [TelefamIosGiflyItem] = []

    init(
        channelId: String,
        apiBaseURL: String,
        accessToken: String,
        deviceFingerprint: String,
        currentUserId: String,
        currentUserName: String,
        currentUserAvatarUrl: String,
        chatPrivacy: ChatPrivacySettingsState,
        onBack: @escaping () -> Void
    ) {
        self.channelId = channelId
        self.apiBaseURL = apiBaseURL
        self.accessToken = accessToken
        self.deviceFingerprint = deviceFingerprint
        self.currentUserId = currentUserId
        self.currentUserName = currentUserName
        self.currentUserAvatarUrl = currentUserAvatarUrl
        self.chatPrivacy = chatPrivacy
        self.onBack = onBack
        _detail = State(initialValue: TelefamIosChannelDetail(channelId: channelId))
    }

    private var isDark: Bool { colorScheme == .dark }
    private var activeTheme: ChatThemeSpec { TelefamChatPrivacyCatalog.themeById(chatPrivacy.chatThemeId) }
    private var activeBubble: ChatBubbleColorOption { TelefamChatPrivacyCatalog.bubbleColorById(chatPrivacy.bubbleColorId) }
    private var accentColor: Color {
        if activeTheme.themeId == "none" {
            return Color(red: 0.365, green: 0.545, blue: 0.957)
        }
        return TelefamChatPrivacyCatalog.color(isDark ? activeBubble.darkEndHex : activeBubble.lightEndHex)
    }
    private var pillSurface: Color {
        isDark ? Color(red: 0.125, green: 0.141, blue: 0.176).opacity(0.84) : Color(red: 0.969, green: 0.973, blue: 0.988).opacity(0.90)
    }
    private var composerSurface: Color {
        isDark ? Color(red: 0.106, green: 0.122, blue: 0.153).opacity(0.92) : Color.white.opacity(0.92)
    }
    private var pillText: Color { isDark ? .white : Color(red: 0.08, green: 0.08, blue: 0.10) }
    private var pillSub: Color { isDark ? Color(red: 0.68, green: 0.71, blue: 0.76) : Color(red: 0.36, green: 0.39, blue: 0.45) }
    private var glassStroke: Color { isDark ? Color.white.opacity(0.09) : Color.black.opacity(0.07) }

    var body: some View {
        ZStack {
            // Viewer's own personal chat theme wallpaper (never forced on other members)
            TelefamIosChatWallpaperView(theme: activeTheme, isDark: isDark)
                .ignoresSafeArea()

            VStack(spacing: 0) {
                headerBar
                messageArea
                bottomBar
            }

            if let toast = toastText {
                VStack {
                    Spacer()
                    Text(toast)
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(pillText)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .background(pillSurface)
                        .clipShape(Capsule())
                        .padding(.bottom, 74)
                }
                .transition(.opacity)
            }
        }
        .navigationBarBackButtonHidden(true)
        .sheet(isPresented: $showGifPicker) {
            gifPickerSheet
        }
        .task(id: channelId) {
            await hydrateAndRefresh()
        }
    }

    // MARK: Header (NO calls, NO E2EE)
    private var headerBar: some View {
        HStack(spacing: 8) {
            Button(action: onBack) {
                Image(systemName: "arrow.left")
                    .font(.system(size: 18, weight: .semibold))
                    .foregroundColor(pillText)
                    .frame(width: 44, height: 44)
                    .background(pillSurface)
                    .overlay(Circle().stroke(glassStroke, lineWidth: 0.8))
                    .clipShape(Circle())
            }
            .accessibilityLabel("Back")

            HStack(spacing: 10) {
                ZStack {
                    Circle().fill(Color(red: 0.85, green: 0.48, blue: 0.40))
                    if let url = URL(string: detail.avatarUrl), !detail.avatarUrl.isEmpty {
                        AsyncImage(url: url) { img in
                            img.resizable().scaledToFill()
                        } placeholder: {
                            Text(initials(detail.name))
                                .font(.system(size: 13, weight: .bold))
                                .foregroundColor(.white)
                        }
                        .clipShape(Circle())
                    } else {
                        Text(initials(detail.name))
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(.white)
                    }
                }
                .frame(width: 36, height: 36)

                VStack(alignment: .leading, spacing: 1) {
                    Text(detail.name.isEmpty ? "Channel" : detail.name)
                        .font(.system(size: 15.5, weight: .bold))
                        .foregroundColor(pillText)
                        .lineLimit(1)
                    Text(detail.memberCount == 1 ? "1 subscriber" : "\(detail.memberCount) subscribers")
                        .font(.system(size: 12))
                        .foregroundColor(pillSub)
                        .lineLimit(1)
                }
                Spacer()
            }
            .padding(.leading, 6)
            .padding(.trailing, 14)
            .frame(height: 48)
            .background(pillSurface)
            .overlay(Capsule().stroke(glassStroke, lineWidth: 0.8))
            .clipShape(Capsule())
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
    }

    // MARK: Message Area
    private var messageArea: some View {
        ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(spacing: 6) {
                    if showSkeleton && messages.isEmpty {
                        ForEach(0..<3, id: \.self) { idx in
                            HStack {
                                if idx % 2 == 1 { Spacer() }
                                RoundedRectangle(cornerRadius: 18)
                                    .fill(pillSurface.opacity(0.6))
                                    .frame(width: idx == 1 ? 160 : 220, height: 36)
                                if idx % 2 == 0 { Spacer() }
                            }
                            .padding(.horizontal, 12)
                        }
                    } else if messages.isEmpty && !isLoadingInitial {
                        centerPill(formatDatePill(detail.createdAtMs > 0 ? detail.createdAtMs : Int64(Date().timeIntervalSince1970 * 1000)))
                        centerPill("Channel created")
                    } else {
                        if hasMore {
                            ProgressView()
                                .onAppear {
                                    Task { await loadOlder() }
                                }
                        }
                        ForEach(Array(messages.enumerated()), id: \.element.id) { idx, msg in
                            if idx == 0 || !sameDay(messages[idx - 1].createdAtMs, msg.createdAtMs) {
                                centerPill(formatDatePill(msg.createdAtMs))
                            }
                            if msg.messageType == "system" {
                                centerPill(msg.bodyText.isEmpty ? "Channel created" : msg.bodyText)
                            } else {
                                messageBubble(msg)
                                    .onAppear {
                                        recordViewIfNeeded(msg.messageId)
                                    }
                            }
                        }
                    }
                    Color.clear.frame(height: 2).id("channel_bottom_anchor")
                }
                .padding(.top, 8)
                .padding(.bottom, 8)
            }
            .onChange(of: messages.count) { _ in
                withAnimation(.easeOut(duration: 0.2)) {
                    proxy.scrollTo("channel_bottom_anchor", anchor: .bottom)
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func centerPill(_ text: String) -> some View {
        Text(text)
            .font(.system(size: 12, weight: .semibold))
            .foregroundColor(pillText)
            .padding(.horizontal, 13)
            .padding(.vertical, 4)
            .background(pillSurface)
            .clipShape(Capsule())
            .padding(.vertical, 3)
    }

    private func messageBubble(_ msg: TelefamIosChannelMessage) -> some View {
        let isOwn = msg.senderUserId == currentUserId
        let fg = (isOwn || isDark) ? Color.white : pillText
        let meta = isOwn ? Color.white.opacity(0.82) : pillSub

        return HStack {
            if isOwn { Spacer(minLength: 48) }
            VStack(alignment: .trailing, spacing: 3) {
                if ["gif", "sticker", "clip"].contains(msg.messageType), let url = URL(string: msg.mediaUrl), !msg.mediaUrl.isEmpty {
                    AsyncImage(url: url) { img in
                        img.resizable().scaledToFill()
                    } placeholder: {
                        RoundedRectangle(cornerRadius: 12).fill(Color.black.opacity(0.15))
                    }
                    .frame(width: 210, height: 150)
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                } else {
                    Text(msg.bodyText.isEmpty ? msg.messageType.uppercased() : msg.bodyText)
                        .font(.system(size: 15))
                        .foregroundColor(fg)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }

                // Inline eye view count (visible to ALL members) + time + default double-tick
                HStack(spacing: 4) {
                    Image(systemName: "eye")
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundColor(meta)
                    Text(formatIosChannelViews(msg.viewCount))
                        .font(.system(size: 10.5))
                        .foregroundColor(meta)
                    Text(formatTime(msg.createdAtMs))
                        .font(.system(size: 10.5))
                        .foregroundColor(meta)
                    if isOwn {
                        Image(systemName: msg.deliveryStatus == "queued" ? "clock" : "checkmark.done")
                            .font(.system(size: 10.5, weight: .semibold))
                            .foregroundColor(meta)
                    }
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 7)
            .background(
                Group {
                    if isOwn {
                        LinearGradient(
                            colors: [
                                TelefamChatPrivacyCatalog.color(isDark ? activeBubble.darkStartHex : activeBubble.lightStartHex),
                                accentColor,
                            ],
                            startPoint: .leading,
                            endPoint: .trailing
                        )
                    } else {
                        pillSurface
                    }
                }
            )
            .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
            .frame(maxWidth: 290, alignment: isOwn ? .trailing : .leading)

            if !isOwn { Spacer(minLength: 48) }
        }
        .padding(.horizontal, 10)
    }

    // MARK: Bottom Bar (Join -> Broadcast Composer)
    @ViewBuilder
    private var bottomBar: some View {
        if !detail.isJoined {
            Button {
                Task { await joinChannel() }
            } label: {
                HStack(spacing: 8) {
                    if isJoining { ProgressView().tint(.white) }
                    Text(isJoining ? "Joining…" : "Join")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(.white)
                }
                .frame(maxWidth: .infinity)
                .frame(height: 48)
                .background(accentColor)
                .clipShape(Capsule())
            }
            .disabled(isJoining)
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .background(composerSurface)
        } else {
            let hasText = !composerText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            HStack(spacing: 4) {
                // Current user avatar
                ZStack {
                    Circle().fill(Color(red: 0.29, green: 0.33, blue: 0.39))
                    if let url = URL(string: currentUserAvatarUrl), !currentUserAvatarUrl.isEmpty {
                        AsyncImage(url: url) { img in
                            img.resizable().scaledToFill()
                        } placeholder: {
                            Text(initials(currentUserName))
                                .font(.system(size: 12, weight: .bold))
                                .foregroundColor(.white)
                        }
                        .clipShape(Circle())
                    } else {
                        Text(initials(currentUserName))
                            .font(.system(size: 12, weight: .bold))
                            .foregroundColor(.white)
                    }
                }
                .frame(width: 34, height: 34)
                .accessibilityLabel("Your avatar")

                // GIF button
                Button {
                    showGifPicker = true
                } label: {
                    Text("GIF")
                        .font(.system(size: 10.5, weight: .bold))
                        .foregroundColor(pillSub)
                        .padding(.horizontal, 5)
                        .padding(.vertical, 2)
                        .overlay(RoundedRectangle(cornerRadius: 6).stroke(pillSub, lineWidth: 1.5))
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel("GIF")

                // Broadcast input
                TextField("Broadcast", text: $composerText, axis: .vertical)
                    .font(.system(size: 16))
                    .foregroundColor(pillText)
                    .lineLimit(1...4)

                // View-once toggle for voice notes
                if !hasText {
                    Button {
                        voiceViewOnce.toggle()
                        showToast(voiceViewOnce ? "View-once voice on" : "View-once voice off")
                    } label: {
                        Text("1")
                            .font(.system(size: 11, weight: .bold))
                            .foregroundColor(voiceViewOnce ? accentColor : pillSub)
                            .frame(width: 22, height: 22)
                            .overlay(Circle().stroke(voiceViewOnce ? accentColor : pillSub, lineWidth: 1.5))
                            .frame(width: 44, height: 44)
                    }
                    .accessibilityLabel("View-once voice toggle")
                }

                // Mute bell icon
                Button {
                    Task { await toggleMute() }
                } label: {
                    Image(systemName: detail.isMuted ? "bell.slash" : "bell")
                        .font(.system(size: 18, weight: .medium))
                        .foregroundColor(detail.isMuted ? accentColor : pillSub)
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel(detail.isMuted ? "Unmute notifications" : "Mute notifications")

                // Paperclip (Coming soon)
                if !hasText {
                    Button {
                        showToast("Coming soon")
                    } label: {
                        Image(systemName: "paperclip")
                            .font(.system(size: 18, weight: .medium))
                            .foregroundColor(pillSub)
                            .frame(width: 44, height: 44)
                    }
                    .accessibilityLabel("Attach file")
                }

                // Mic / Send circular button
                Button {
                    if hasText {
                        let text = composerText
                        composerText = ""
                        Task { await sendMessage(type: "text", bodyText: text) }
                    } else {
                        showToast(voiceViewOnce ? "Voice note (view-once) ready" : "Voice note ready")
                    }
                } label: {
                    Image(systemName: hasText ? "paperplane.fill" : "mic.fill")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundColor(.white)
                        .frame(width: 46, height: 46)
                        .background(accentColor)
                        .clipShape(Circle())
                }
                .accessibilityLabel(hasText ? "Send" : "Record voice note")
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .background(composerSurface)
            .overlay(Rectangle().frame(height: 0.6).foregroundColor(glassStroke), alignment: .top)
        }
    }

    private var gifPickerSheet: some View {
        NavigationStack {
            VStack(spacing: 12) {
                TextField("Search GIFs", text: $gifQuery)
                    .textFieldStyle(.roundedBorder)
                    .padding(.horizontal)
                ScrollView {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 110), spacing: 8)], spacing: 8) {
                        ForEach(gifResults) { item in
                            Button {
                                showGifPicker = false
                                Task { await sendMessage(type: "gif", mediaUrl: item.mediaUrl) }
                            } label: {
                                AsyncImage(url: URL(string: item.previewUrl)) { img in
                                    img.resizable().scaledToFill()
                                } placeholder: {
                                    RoundedRectangle(cornerRadius: 10).fill(Color.gray.opacity(0.2))
                                }
                                .frame(height: 100)
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                            }
                        }
                    }
                    .padding(.horizontal)
                }
            }
            .navigationTitle("GIF")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { showGifPicker = false }
                }
            }
        }
    }

    // MARK: Network + Cache
    private func persist() {
        TelefamIosChannelCacheVault.save(
            IosChannelSnapshot(detail: detail, messages: messages, hasMore: hasMore, updatedAtMs: Int64(Date().timeIntervalSince1970 * 1000)),
            userId: currentUserId,
            channelId: channelId
        )
    }

    private func makeRequest(_ path: String, method: String = "GET", body: Data? = nil) -> URLRequest? {
        guard let url = URL(string: apiBaseURL.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + path) else { return nil }
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.setValue("Bearer \(accessToken)", forHTTPHeaderField: "Authorization")
        req.setValue(deviceFingerprint, forHTTPHeaderField: "X-Telefam-Device-FP")
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.httpBody = body
        req.timeoutInterval = 15
        return req
    }

    private func hydrateAndRefresh() async {
        if let cached = TelefamIosChannelCacheVault.load(userId: currentUserId, channelId: channelId) {
            if let d = cached.detail { detail = d }
            messages = cached.messages
            hasMore = cached.hasMore
        }
        let skeletonTask = Task {
            try? await Task.sleep(nanoseconds: 220_000_000)
            if isLoadingInitial && messages.isEmpty { showSkeleton = true }
        }
        if let req = makeRequest("/v1/channels/\(channelId)"),
           let (data, resp) = try? await URLSession.shared.data(for: req),
           let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
           let decoded = try? JSONDecoder().decode(IosChannelDetailResponse.self, from: data),
           let d = decoded.channel {
            detail = d
        }
        if let req = makeRequest("/v1/channels/\(channelId)/messages?limit=30"),
           let (data, resp) = try? await URLSession.shared.data(for: req),
           let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
           let decoded = try? JSONDecoder().decode(IosChannelMessagesResponse.self, from: data) {
            messages = decoded.messages
            hasMore = decoded.hasMore
        }
        skeletonTask.cancel()
        showSkeleton = false
        isLoadingInitial = false
        persist()
    }

    private func loadOlder() async {
        guard hasMore, !isLoadingMore, let oldest = messages.first?.createdAtMs else { return }
        isLoadingMore = true
        if let req = makeRequest("/v1/channels/\(channelId)/messages?before=\(oldest)&limit=30"),
           let (data, resp) = try? await URLSession.shared.data(for: req),
           let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
           let decoded = try? JSONDecoder().decode(IosChannelMessagesResponse.self, from: data) {
            let existing = Set(messages.map(\.messageId))
            let prepended = decoded.messages.filter { !existing.contains($0.messageId) }
            messages.insert(contentsOf: prepended, at: 0)
            hasMore = decoded.hasMore
            persist()
        }
        isLoadingMore = false
    }

    private func joinChannel() async {
        isJoining = true
        if let req = makeRequest("/v1/channels/\(channelId)/join", method: "POST", body: Data("{}".utf8)),
           let (data, resp) = try? await URLSession.shared.data(for: req),
           let http = resp as? HTTPURLResponse {
            if (200...299).contains(http.statusCode),
               let decoded = try? JSONDecoder().decode(IosChannelJoinResponse.self, from: data) {
                detail.isJoined = true
                detail.isMuted = decoded.isMuted
                detail.userRole = decoded.userRole ?? "subscriber"
                detail.memberCount = max(1, decoded.memberCount)
                persist()
            } else if http.statusCode == 403 {
                showToast("Invite link required")
            }
        }
        isJoining = false
    }

    private func toggleMute() async {
        let target = !detail.isMuted
        detail.isMuted = target
        showToast(target ? "Notifications muted" : "Notifications unmuted")
        persist()
        let body = try? JSONSerialization.data(withJSONObject: ["is_muted": target])
        if let req = makeRequest("/v1/channels/\(channelId)/mute", method: "PUT", body: body) {
            _ = try? await URLSession.shared.data(for: req)
        }
    }

    private func sendMessage(type: String, bodyText: String = "", mediaUrl: String = "") async {
        let cleanBody = bodyText.trimmingCharacters(in: .whitespacesAndNewlines)
        if type == "text" && cleanBody.isEmpty { return }
        if !mediaUrl.isEmpty && !(mediaUrl.hasPrefix("https://") || mediaUrl.hasPrefix("/")) {
            showToast("Invalid media link")
            return
        }
        let opId = UUID().uuidString.replacingOccurrences(of: "-", with: "").prefix(24)
        let local = TelefamIosChannelMessage(
            messageId: "local_\(opId)",
            channelId: channelId,
            senderUserId: currentUserId,
            clientOpId: String(opId),
            messageType: type,
            bodyText: cleanBody,
            mediaUrl: mediaUrl,
            deliveryStatus: "delivered",
            viewCount: 1,
            createdAtMs: Int64(Date().timeIntervalSince1970 * 1000)
        )
        messages.append(local)
        persist()

        let payload: [String: Any] = [
            "client_op_id": String(opId),
            "message_type": type,
            "body_text": cleanBody,
            "media_url": mediaUrl,
        ]
        let body = try? JSONSerialization.data(withJSONObject: payload)
        if let req = makeRequest("/v1/channels/\(channelId)/messages", method: "POST", body: body),
           let (data, resp) = try? await URLSession.shared.data(for: req),
           let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
           let decoded = try? JSONDecoder().decode(IosChannelMessageSingleResponse.self, from: data),
           let serverMsg = decoded.message,
           let idx = messages.firstIndex(where: { $0.clientOpId == String(opId) }) {
            messages[idx] = serverMsg
        } else if let idx = messages.firstIndex(where: { $0.clientOpId == String(opId) }) {
            messages[idx].deliveryStatus = "queued"
        }
        persist()
    }

    private func recordViewIfNeeded(_ messageId: String) {
        guard !messageId.isEmpty, !messageId.hasPrefix("local_"), !reportedViewIds.contains(messageId) else { return }
        reportedViewIds.insert(messageId)
        Task {
            let body = try? JSONSerialization.data(withJSONObject: ["message_ids": [messageId]])
            if let req = makeRequest("/v1/channels/\(channelId)/views", method: "POST", body: body),
               let (data, resp) = try? await URLSession.shared.data(for: req),
               let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode),
               let decoded = try? JSONDecoder().decode(IosChannelViewsResponse.self, from: data),
               let count = decoded.viewCounts?[messageId],
               let idx = messages.firstIndex(where: { $0.messageId == messageId }),
               count > messages[idx].viewCount {
                messages[idx].viewCount = count
                persist()
            }
        }
    }

    private func showToast(_ text: String) {
        withAnimation { toastText = text }
        Task {
            try? await Task.sleep(nanoseconds: 2_000_000_000)
            if toastText == text {
                withAnimation { toastText = nil }
            }
        }
    }

    private func initials(_ name: String) -> String {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? "CH" : String(trimmed.prefix(2)).uppercased()
    }

    private func formatDatePill(_ ms: Int64) -> String {
        let df = DateFormatter()
        df.dateFormat = "MMMM d"
        return df.string(from: Date(timeIntervalSince1970: Double(ms) / 1000.0))
    }

    private func formatTime(_ ms: Int64) -> String {
        guard ms > 0 else { return "" }
        let df = DateFormatter()
        df.dateFormat = "HH:mm"
        return df.string(from: Date(timeIntervalSince1970: Double(ms) / 1000.0))
    }

    private func sameDay(_ a: Int64, _ b: Int64) -> Bool {
        let cal = Calendar.current
        return cal.isDate(Date(timeIntervalSince1970: Double(a) / 1000.0), inSameDayAs: Date(timeIntervalSince1970: Double(b) / 1000.0))
    }
}
