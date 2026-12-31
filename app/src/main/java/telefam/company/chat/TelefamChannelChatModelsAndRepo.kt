package telefam.company.chat

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import telefam.company.data.network.ChannelDetailDto
import telefam.company.data.network.ChannelMessageDto
import telefam.company.data.network.ChannelMuteRequestDto
import telefam.company.data.network.ChannelViewsBatchRequestDto
import telefam.company.data.network.GiflyMediaItemDto
import telefam.company.data.network.SendChannelMessageRequestDto
import telefam.company.data.network.TelefamApiService

/**
 * Formats broadcast message view counts compactly (e.g. 12, 1.4K, 2.3M).
 */
fun formatChannelViewCount(count: Int): String {
  val safe = count.coerceAtLeast(0)
  return when {
    safe >= 1_000_000 -> String.format(Locale.US, "%.1fM", safe / 1_000_000.0).replace(".0M", "M")
    safe >= 1_000 -> String.format(Locale.US, "%.1fK", safe / 1_000.0).replace(".0K", "K")
    else -> safe.toString()
  }
}

/**
 * Broadcast channel metadata cached per account. Device-to-server encryption only (no E2EE).
 */
data class ChannelDetailModel(
  val channelId: String = "",
  val ownerUserId: String = "",
  val name: String = "",
  val username: String = "",
  val handleUrl: String = "",
  val description: String = "",
  val avatarUrl: String = "",
  val visibility: String = "public",
  val memberCount: Int = 1,
  val isJoined: Boolean = false,
  val isMuted: Boolean = false,
  val userRole: String = "",
  val createdAtMs: Long = 0L,
)

data class ChannelMessageModel(
  val messageId: String,
  val channelId: String,
  val senderUserId: String,
  val senderName: String = "",
  val senderAvatarUrl: String = "",
  val clientOpId: String = "",
  val messageType: String = "text", // system | text | gif | sticker | clip | voice | voice_once
  val bodyText: String = "",
  val mediaUrl: String = "",
  val mediaId: String = "",
  val voiceDurationMs: Long = 0L,
  val viewOnceTtlSec: Int = 0,
  val deliveryStatus: String = "delivered", // queued | delivered
  val viewCount: Int = 1,
  val createdAtMs: Long = 0L,
)

data class PendingChannelOp(
  val opId: String,
  val channelId: String,
  val kind: String, // send | mute | views
  val payloadJson: String,
  val createdAtMs: Long = System.currentTimeMillis(),
)

data class ChannelChatSnapshot(
  val detail: ChannelDetailModel? = null,
  val messages: List<ChannelMessageModel> = emptyList(),
  val hasMore: Boolean = false,
  val pendingOps: List<PendingChannelOp> = emptyList(),
  val updatedAtMs: Long = 0L,
)

data class ChannelChatUiState(
  val channelId: String = "",
  val detail: ChannelDetailModel = ChannelDetailModel(),
  val messages: List<ChannelMessageModel> = emptyList(),
  val hasMore: Boolean = false,
  val isLoadingInitial: Boolean = false,
  val showSkeleton: Boolean = false,
  val isLoadingMore: Boolean = false,
  val isJoining: Boolean = false,
  val composerText: String = "",
  val errorMessage: String? = null,
  val toastMessage: String? = null,
  val pendingSyncCount: Int = 0,
  val giflyPickerOpen: Boolean = false,
  val giflyActiveTab: String = "gifs",
  val giflyQuery: String = "",
  val giflyItems: List<GiflyMediaItemDto> = emptyList(),
  val giflyHasNext: Boolean = false,
  val giflyIsLoading: Boolean = false,
  val giflyIsLoadingMore: Boolean = false,
  val giflyPreviewItem: GiflyMediaItemDto? = null,
  val voiceRecording: VoiceRecordingState = VoiceRecordingState(),
  val voicePlayback: VoicePlaybackState = VoicePlaybackState(),
  val voicePreviewViewOnce: Boolean = false,
  val voicePreviewTtlSec: Int = 10,
)

/**
 * Per-account AES-256-GCM encrypted cache vault for broadcast channel messages, channel metadata,
 * and offline pending actions (send, mute, views). Never writes plaintext messages to disk.
 * Stored under noBackupFilesDir with Android Keystore key wrapping (random 256-bit key fallback
 * strictly for JVM Robolectric runtimes where AndroidKeyStore is unavailable).
 */
object TelefamChannelCacheVault {
  private const val ANDROID_KEYSTORE = "AndroidKeyStore"
  private const val KEY_ALIAS_PREFIX = "telefam_channel_vault_"
  private const val VAULT_DIR = "telefam_channel_vault"
  private const val GCM_TAG_BITS = 128
  private const val GCM_IV_BYTES = 12
  private const val FORMAT_VERSION = 1

  private fun vaultRoot(context: Context): File {
    val dir = File(context.noBackupFilesDir, VAULT_DIR)
    if (!dir.exists()) dir.mkdirs()
    return dir
  }

  private fun sha256Hex(raw: String): String =
    MessageDigest.getInstance("SHA-256")
      .digest(raw.trim().toByteArray(Charsets.UTF_8))
      .joinToString("") { "%02x".format(it) }
      .take(32)

  private fun snapshotFile(context: Context, userId: String, channelId: String): File =
    File(vaultRoot(context), "ch_${sha256Hex(userId)}_${sha256Hex(channelId)}.enc")

  private fun fallbackKeyFile(context: Context, userId: String): File =
    File(vaultRoot(context), "ch_key_${sha256Hex(userId)}.key")

  private fun getOrCreateKey(context: Context, userId: String): SecretKey {
    val alias = KEY_ALIAS_PREFIX + sha256Hex(userId)
    val ksKey = runCatching {
      val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
      (ks.getKey(alias, null) as? SecretKey) ?: run {
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
          KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
          )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build(),
        )
        gen.generateKey()
      }
    }.getOrNull()
    if (ksKey != null) return ksKey

    val kf = fallbackKeyFile(context, userId)
    if (kf.exists() && kf.length() == 32L) {
      return SecretKeySpec(kf.readBytes(), "AES")
    }
    val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
    kf.writeBytes(raw)
    kf.setReadable(false, false)
    kf.setReadable(true, true)
    kf.setWritable(false, false)
    kf.setWritable(true, true)
    return SecretKeySpec(raw, "AES")
  }

  fun save(context: Context, userId: String, channelId: String, snapshot: ChannelChatSnapshot) {
    val uid = userId.trim()
    val cid = channelId.trim()
    if (uid.isBlank() || cid.isBlank()) return
    runCatching {
      val plaintext = encode(snapshot).toString().toByteArray(Charsets.UTF_8)
      val key = getOrCreateKey(context, uid)
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.ENCRYPT_MODE, key)
      val iv = cipher.iv
      val ct = cipher.doFinal(plaintext)
      val outFile = snapshotFile(context, uid, cid)
      val tmpFile = File(outFile.parentFile, "${outFile.name}.tmp")
      tmpFile.outputStream().use { out ->
        out.write(FORMAT_VERSION)
        out.write(iv.size)
        out.write(iv)
        out.write(ct)
      }
      tmpFile.setReadable(false, false)
      tmpFile.setReadable(true, true)
      tmpFile.setWritable(false, false)
      tmpFile.setWritable(true, true)
      if (outFile.exists()) outFile.delete()
      tmpFile.renameTo(outFile)
    }
  }

  fun load(context: Context, userId: String, channelId: String): ChannelChatSnapshot? {
    val uid = userId.trim()
    val cid = channelId.trim()
    if (uid.isBlank() || cid.isBlank()) return null
    val file = snapshotFile(context, uid, cid)
    if (!file.exists()) return null
    return runCatching {
      val bytes = file.readBytes()
      if (bytes.size < 2 + GCM_IV_BYTES) return null
      val version = bytes[0].toInt() and 0xFF
      if (version != FORMAT_VERSION) return null
      val ivLen = bytes[1].toInt() and 0xFF
      if (ivLen < 12 || 2 + ivLen >= bytes.size) return null
      val iv = bytes.copyOfRange(2, 2 + ivLen)
      val ct = bytes.copyOfRange(2 + ivLen, bytes.size)
      val key = getOrCreateKey(context, uid)
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
      val plain = cipher.doFinal(ct)
      decode(JSONObject(String(plain, Charsets.UTF_8)))
    }.getOrNull()
  }

  fun vaultFilesForAccount(context: Context, userId: String): List<File> {
    val prefix = "ch_${sha256Hex(userId)}_"
    return vaultRoot(context).listFiles()?.filter { it.name.startsWith(prefix) && it.name.endsWith(".enc") }.orEmpty()
  }

  fun deleteChannelCache(context: Context, userId: String, channelId: String) {
    runCatching { snapshotFile(context, userId, channelId).delete() }
  }

  private fun encode(snap: ChannelChatSnapshot): JSONObject {
    val root = JSONObject()
    root.put("has_more", snap.hasMore)
    root.put("updated_at_ms", snap.updatedAtMs)
    snap.detail?.let { d ->
      root.put(
        "detail",
        JSONObject()
          .put("channel_id", d.channelId)
          .put("owner_user_id", d.ownerUserId)
          .put("name", d.name)
          .put("username", d.username)
          .put("handle_url", d.handleUrl)
          .put("description", d.description)
          .put("avatar_url", d.avatarUrl)
          .put("visibility", d.visibility)
          .put("member_count", d.memberCount)
          .put("is_joined", d.isJoined)
          .put("is_muted", d.isMuted)
          .put("user_role", d.userRole)
          .put("created_at_ms", d.createdAtMs),
      )
    }
    val msgs = JSONArray()
    snap.messages.forEach { m ->
      msgs.put(
        JSONObject()
          .put("message_id", m.messageId)
          .put("channel_id", m.channelId)
          .put("sender_user_id", m.senderUserId)
          .put("sender_name", m.senderName)
          .put("sender_avatar_url", m.senderAvatarUrl)
          .put("client_op_id", m.clientOpId)
          .put("message_type", m.messageType)
          .put("body_text", m.bodyText)
          .put("media_url", m.mediaUrl)
          .put("media_id", m.mediaId)
          .put("voice_duration_ms", m.voiceDurationMs)
          .put("view_once_ttl_sec", m.viewOnceTtlSec)
          .put("delivery_status", m.deliveryStatus)
          .put("view_count", m.viewCount)
          .put("created_at_ms", m.createdAtMs),
      )
    }
    root.put("messages", msgs)
    val ops = JSONArray()
    snap.pendingOps.forEach { op ->
      ops.put(
        JSONObject()
          .put("op_id", op.opId)
          .put("channel_id", op.channelId)
          .put("kind", op.kind)
          .put("payload_json", op.payloadJson)
          .put("created_at_ms", op.createdAtMs),
      )
    }
    root.put("pending_ops", ops)
    return root
  }

  private fun decode(root: JSONObject): ChannelChatSnapshot {
    val detailObj = root.optJSONObject("detail")
    val detail = detailObj?.let {
      ChannelDetailModel(
        channelId = it.optString("channel_id"),
        ownerUserId = it.optString("owner_user_id"),
        name = it.optString("name"),
        username = it.optString("username"),
        handleUrl = it.optString("handle_url"),
        description = it.optString("description"),
        avatarUrl = it.optString("avatar_url"),
        visibility = it.optString("visibility", "public"),
        memberCount = it.optInt("member_count", 1),
        isJoined = it.optBoolean("is_joined", false),
        isMuted = it.optBoolean("is_muted", false),
        userRole = it.optString("user_role"),
        createdAtMs = it.optLong("created_at_ms", 0L),
      )
    }
    val msgsArr = root.optJSONArray("messages") ?: JSONArray()
    val messages = buildList {
      for (i in 0 until msgsArr.length()) {
        val m = msgsArr.optJSONObject(i) ?: continue
        add(
          ChannelMessageModel(
            messageId = m.optString("message_id"),
            channelId = m.optString("channel_id"),
            senderUserId = m.optString("sender_user_id"),
            senderName = m.optString("sender_name"),
            senderAvatarUrl = m.optString("sender_avatar_url"),
            clientOpId = m.optString("client_op_id"),
            messageType = m.optString("message_type", "text"),
            bodyText = m.optString("body_text"),
            mediaUrl = m.optString("media_url"),
            mediaId = m.optString("media_id"),
            voiceDurationMs = m.optLong("voice_duration_ms", 0L),
            viewOnceTtlSec = m.optInt("view_once_ttl_sec", 0),
            deliveryStatus = m.optString("delivery_status", "delivered"),
            viewCount = m.optInt("view_count", 1),
            createdAtMs = m.optLong("created_at_ms", 0L),
          ),
        )
      }
    }
    val opsArr = root.optJSONArray("pending_ops") ?: JSONArray()
    val ops = buildList {
      for (i in 0 until opsArr.length()) {
        val o = opsArr.optJSONObject(i) ?: continue
        add(
          PendingChannelOp(
            opId = o.optString("op_id"),
            channelId = o.optString("channel_id"),
            kind = o.optString("kind"),
            payloadJson = o.optString("payload_json"),
            createdAtMs = o.optLong("created_at_ms", 0L),
          ),
        )
      }
    }
    return ChannelChatSnapshot(
      detail = detail,
      messages = messages,
      hasMore = root.optBoolean("has_more", false),
      pendingOps = ops,
      updatedAtMs = root.optLong("updated_at_ms", 0L),
    )
  }
}

private fun ChannelDetailDto.toModel(): ChannelDetailModel = ChannelDetailModel(
  channelId = channelId,
  ownerUserId = ownerUserId,
  name = name,
  username = username,
  handleUrl = handleUrl,
  description = description,
  avatarUrl = avatarUrl,
  visibility = visibility,
  memberCount = memberCount,
  isJoined = isJoined,
  isMuted = isMuted,
  userRole = userRole,
  createdAtMs = createdAtMs,
)

private fun ChannelMessageDto.toModel(): ChannelMessageModel = ChannelMessageModel(
  messageId = messageId,
  channelId = channelId,
  senderUserId = senderUserId,
  senderName = senderName,
  senderAvatarUrl = senderAvatarUrl,
  clientOpId = clientOpId,
  messageType = messageType,
  bodyText = bodyText,
  mediaUrl = mediaUrl,
  mediaId = mediaId,
  voiceDurationMs = voiceDurationMs,
  viewOnceTtlSec = viewOnceTtlSec,
  deliveryStatus = deliveryStatus.ifBlank { "delivered" },
  viewCount = viewCount.coerceAtLeast(1),
  createdAtMs = createdAtMs,
)

/**
 * Broadcast channel repository using device-to-server encryption only (HTTPS/TLS + encrypted
 * local per-account cache vault). Supports aggressive local caching, offline queueing (send,
 * mute, views), lazy top pagination, and idempotent queue flushing when connectivity returns.
 */
class TelefamChannelChatRepository(
  private val context: Context,
  private val apiProvider: () -> TelefamApiService?,
  private val bearerProvider: () -> String?,
  private val deviceFingerprintProvider: () -> String,
  private val currentUserIdProvider: () -> String,
) {
  private val _state = MutableStateFlow(ChannelChatUiState())
  val state: StateFlow<ChannelChatUiState> = _state.asStateFlow()

  private var pendingOps: MutableList<PendingChannelOp> = mutableListOf()

  private fun isSafeMediaUrl(url: String): Boolean {
    val clean = url.trim()
    return clean.isEmpty() || clean.startsWith("https://") || clean.startsWith("/")
  }

  private fun persistCurrent(channelId: String) {
    val uid = currentUserIdProvider()
    val snap = _state.value
    if (uid.isBlank() || channelId.isBlank()) return
    TelefamChannelCacheVault.save(
      context = context,
      userId = uid,
      channelId = channelId,
      snapshot = ChannelChatSnapshot(
        detail = snap.detail.takeIf { it.channelId.isNotBlank() },
        messages = snap.messages,
        hasMore = snap.hasMore,
        pendingOps = pendingOps.toList(),
        updatedAtMs = System.currentTimeMillis(),
      ),
    )
  }

  /**
   * Immediately loads encrypted cached data so the screen paints instantaneously without spinner.
   */
  fun hydrateFromCache(channelId: String): Boolean {
    val uid = currentUserIdProvider()
    val cached = TelefamChannelCacheVault.load(context, uid, channelId)
    pendingOps = cached?.pendingOps?.toMutableList() ?: mutableListOf()
    _state.update {
      it.copy(
        channelId = channelId,
        detail = cached?.detail ?: ChannelDetailModel(channelId = channelId),
        messages = cached?.messages.orEmpty(),
        hasMore = cached?.hasMore ?: false,
        pendingSyncCount = pendingOps.size,
        errorMessage = null,
      )
    }
    return cached != null && cached.messages.isNotEmpty()
  }

  suspend fun refreshChannel(channelId: String) {
    val api = apiProvider() ?: return
    val bearer = bearerProvider() ?: return
    val fp = deviceFingerprintProvider()
    _state.update { it.copy(isLoadingInitial = it.messages.isEmpty()) }

    val detailResp = runCatching { api.getChannelDetail(bearer, fp, channelId) }.getOrNull()
    val fetchedDetail = detailResp?.takeIf { it.isSuccessful }?.body()?.channel?.toModel()

    val msgResp = runCatching { api.listChannelMessages(bearer, fp, channelId, beforeMs = null, limit = 30) }.getOrNull()
    val msgBody = msgResp?.takeIf { it.isSuccessful }?.body()

    _state.update { prev ->
      val merged = if (msgBody != null) {
        mergeChannelMessages(prev.messages, msgBody.messages.map { it.toModel() })
      } else {
        prev.messages
      }
      prev.copy(
        channelId = channelId,
        detail = fetchedDetail ?: prev.detail,
        messages = merged,
        hasMore = msgBody?.hasMore ?: prev.hasMore,
        isLoadingInitial = false,
        showSkeleton = false,
        errorMessage = if (detailResp == null && msgResp == null && prev.messages.isEmpty()) {
          "Unable to load channel."
        } else {
          null
        },
      )
    }
    persistCurrent(channelId)
    flushPendingQueue(channelId)
  }

  suspend fun loadOlderMessages(channelId: String) {
    val current = _state.value
    if (current.isLoadingMore || !current.hasMore) return
    val oldestMs = current.messages.firstOrNull()?.createdAtMs ?: return
    val api = apiProvider() ?: return
    val bearer = bearerProvider() ?: return
    val fp = deviceFingerprintProvider()

    _state.update { it.copy(isLoadingMore = true) }
    val resp = runCatching {
      api.listChannelMessages(bearer, fp, channelId, beforeMs = oldestMs, limit = 30)
    }.getOrNull()
    val body = resp?.takeIf { it.isSuccessful }?.body()
    _state.update { prev ->
      val merged = if (body != null) {
        mergeChannelMessages(prev.messages, body.messages.map { it.toModel() })
      } else {
        prev.messages
      }
      prev.copy(
        messages = merged,
        hasMore = body?.hasMore ?: prev.hasMore,
        isLoadingMore = false,
      )
    }
    persistCurrent(channelId)
  }

  suspend fun joinChannel(channelId: String): Boolean {
    val api = apiProvider() ?: return false
    val bearer = bearerProvider() ?: return false
    val fp = deviceFingerprintProvider()
    _state.update { it.copy(isJoining = true, errorMessage = null) }
    val resp = runCatching { api.joinChannel(bearer, fp, channelId) }.getOrNull()
    val body = resp?.takeIf { it.isSuccessful }?.body()
    if (body?.success == true) {
      _state.update { prev ->
        prev.copy(
          isJoining = false,
          detail = prev.detail.copy(
            isJoined = true,
            isMuted = body.isMuted,
            userRole = body.userRole.ifBlank { "subscriber" },
            memberCount = body.memberCount.coerceAtLeast(1),
          ),
        )
      }
      persistCurrent(channelId)
      return true
    }
    _state.update {
      it.copy(
        isJoining = false,
        toastMessage = if (resp?.code() == 403) "Invite link required" else "Could not join",
      )
    }
    return false
  }

  suspend fun toggleMute(channelId: String): Boolean {
    val currentDetail = _state.value.detail
    if (!currentDetail.isJoined) return false
    val targetMuted = !currentDetail.isMuted
    _state.update {
      it.copy(
        detail = it.detail.copy(isMuted = targetMuted),
        toastMessage = if (targetMuted) "Notifications muted" else "Notifications unmuted",
      )
    }
    persistCurrent(channelId)

    val api = apiProvider()
    val bearer = bearerProvider()
    val fp = deviceFingerprintProvider()
    val ok = if (api != null && bearer != null) {
      runCatching { api.setChannelMute(bearer, fp, channelId, ChannelMuteRequestDto(targetMuted)) }
        .getOrNull()?.isSuccessful == true
    } else {
      false
    }
    if (!ok) {
      pendingOps.removeAll { it.channelId == channelId && it.kind == "mute" }
      pendingOps.add(
        PendingChannelOp(
          opId = UUID.randomUUID().toString(),
          channelId = channelId,
          kind = "mute",
          payloadJson = JSONObject().put("is_muted", targetMuted).toString(),
        ),
      )
      _state.update { it.copy(pendingSyncCount = pendingOps.size) }
      persistCurrent(channelId)
    }
    return targetMuted
  }

  suspend fun sendMessage(
    channelId: String,
    messageType: String,
    bodyText: String = "",
    mediaUrl: String = "",
    mediaId: String = "",
    voiceDurationMs: Long = 0L,
    viewOnceTtlSec: Int = 0,
  ): Boolean {
    val detail = _state.value.detail
    if (!detail.isJoined) return false
    val cleanBody = bodyText.trim()
    val cleanUrl = mediaUrl.trim()
    if (!isSafeMediaUrl(cleanUrl)) {
      _state.update { it.copy(toastMessage = "Invalid media link") }
      return false
    }
    if (messageType == "text" && cleanBody.isEmpty()) return false

    val clientOpId = UUID.randomUUID().toString().replace("-", "").take(24)
    val nowMs = System.currentTimeMillis()
    val uid = currentUserIdProvider()
    val optimistic = ChannelMessageModel(
      messageId = "local_$clientOpId",
      channelId = channelId,
      senderUserId = uid,
      clientOpId = clientOpId,
      messageType = messageType,
      bodyText = cleanBody,
      mediaUrl = cleanUrl,
      mediaId = mediaId,
      voiceDurationMs = voiceDurationMs,
      viewOnceTtlSec = viewOnceTtlSec,
      deliveryStatus = "delivered", // Optimistic double-tick matches server default
      viewCount = 1,
      createdAtMs = nowMs,
    )

    _state.update { prev ->
      prev.copy(
        messages = prev.messages + optimistic,
        composerText = if (messageType == "text") "" else prev.composerText,
      )
    }
    persistCurrent(channelId)

    val req = SendChannelMessageRequestDto(
      clientOpId = clientOpId,
      messageType = messageType,
      bodyText = cleanBody,
      mediaUrl = cleanUrl,
      mediaId = mediaId,
      voiceDurationMs = voiceDurationMs,
      viewOnceTtlSec = viewOnceTtlSec,
    )

    val api = apiProvider()
    val bearer = bearerProvider()
    val fp = deviceFingerprintProvider()
    val resp = if (api != null && bearer != null) {
      runCatching { api.sendChannelMessage(bearer, fp, channelId, req) }.getOrNull()
    } else {
      null
    }
    val serverMsg = resp?.takeIf { it.isSuccessful }?.body()?.message?.toModel()
    if (serverMsg != null) {
      _state.update { prev ->
        prev.copy(messages = replaceByClientOpId(prev.messages, serverMsg))
      }
      persistCurrent(channelId)
      return true
    }

    // Queue offline for automatic replay when internet returns
    pendingOps.add(
      PendingChannelOp(
        opId = clientOpId,
        channelId = channelId,
        kind = "send",
        payloadJson = JSONObject()
          .put("client_op_id", clientOpId)
          .put("message_type", messageType)
          .put("body_text", cleanBody)
          .put("media_url", cleanUrl)
          .put("media_id", mediaId)
          .put("voice_duration_ms", voiceDurationMs)
          .put("view_once_ttl_sec", viewOnceTtlSec)
          .toString(),
      ),
    )
    _state.update { prev ->
      prev.copy(
        pendingSyncCount = pendingOps.size,
        messages = prev.messages.map {
          if (it.clientOpId == clientOpId) it.copy(deliveryStatus = "queued") else it
        },
      )
    }
    persistCurrent(channelId)
    return false
  }

  suspend fun recordViewsBatch(channelId: String, messageIds: List<String>) {
    val cleanIds = messageIds.map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("local_") }.distinct()
    if (cleanIds.isEmpty()) return

    val api = apiProvider()
    val bearer = bearerProvider()
    val fp = deviceFingerprintProvider()
    val resp = if (api != null && bearer != null) {
      runCatching { api.recordChannelViews(bearer, fp, channelId, ChannelViewsBatchRequestDto(cleanIds)) }.getOrNull()
    } else {
      null
    }
    val counts = resp?.takeIf { it.isSuccessful }?.body()?.viewCounts
    if (counts != null) {
      _state.update { prev ->
        prev.copy(
          messages = prev.messages.map { m ->
            val updated = counts[m.messageId]
            if (updated != null && updated > m.viewCount) m.copy(viewCount = updated) else m
          },
        )
      }
      persistCurrent(channelId)
      return
    }
    pendingOps.add(
      PendingChannelOp(
        opId = UUID.randomUUID().toString(),
        channelId = channelId,
        kind = "views",
        payloadJson = JSONObject().put("message_ids", JSONArray(cleanIds)).toString(),
      ),
    )
    _state.update { it.copy(pendingSyncCount = pendingOps.size) }
    persistCurrent(channelId)
  }

  suspend fun flushPendingQueue(channelId: String) {
    val api = apiProvider() ?: return
    val bearer = bearerProvider() ?: return
    val fp = deviceFingerprintProvider()
    val snapshotOps = pendingOps.filter { it.channelId == channelId }.toList()
    if (snapshotOps.isEmpty()) return

    val completedIds = mutableSetOf<String>()
    for (op in snapshotOps) {
      val json = runCatching { JSONObject(op.payloadJson) }.getOrNull() ?: run {
        completedIds.add(op.opId)
        continue
      }
      when (op.kind) {
        "send" -> {
          val req = SendChannelMessageRequestDto(
            clientOpId = json.optString("client_op_id"),
            messageType = json.optString("message_type", "text"),
            bodyText = json.optString("body_text"),
            mediaUrl = json.optString("media_url"),
            mediaId = json.optString("media_id"),
            voiceDurationMs = json.optLong("voice_duration_ms", 0L),
            viewOnceTtlSec = json.optInt("view_once_ttl_sec", 0),
          )
          val resp = runCatching { api.sendChannelMessage(bearer, fp, channelId, req) }.getOrNull()
          val serverMsg = resp?.takeIf { it.isSuccessful }?.body()?.message?.toModel()
          if (serverMsg != null) {
            _state.update { prev ->
              prev.copy(messages = replaceByClientOpId(prev.messages, serverMsg))
            }
            completedIds.add(op.opId)
          }
        }
        "mute" -> {
          val muted = json.optBoolean("is_muted", false)
          val resp = runCatching {
            api.setChannelMute(bearer, fp, channelId, ChannelMuteRequestDto(muted))
          }.getOrNull()
          if (resp?.isSuccessful == true) completedIds.add(op.opId)
        }
        "views" -> {
          val arr = json.optJSONArray("message_ids") ?: JSONArray()
          val ids = buildList { for (i in 0 until arr.length()) add(arr.optString(i)) }.filter { it.isNotBlank() }
          if (ids.isEmpty()) {
            completedIds.add(op.opId)
          } else {
            val resp = runCatching {
              api.recordChannelViews(bearer, fp, channelId, ChannelViewsBatchRequestDto(ids))
            }.getOrNull()
            val counts = resp?.takeIf { it.isSuccessful }?.body()?.viewCounts
            if (counts != null) {
              _state.update { prev ->
                prev.copy(
                  messages = prev.messages.map { m ->
                    val updated = counts[m.messageId]
                    if (updated != null && updated > m.viewCount) m.copy(viewCount = updated) else m
                  },
                )
              }
              completedIds.add(op.opId)
            }
          }
        }
      }
    }
    if (completedIds.isNotEmpty()) {
      pendingOps.removeAll { it.opId in completedIds }
      _state.update { it.copy(pendingSyncCount = pendingOps.size) }
      persistCurrent(channelId)
    }
  }

  fun updateComposerText(text: String) {
    _state.update { it.copy(composerText = text) }
  }

  fun setShowSkeleton(show: Boolean) {
    _state.update { it.copy(showSkeleton = show) }
  }

  fun consumeToast() {
    _state.update { it.copy(toastMessage = null) }
  }

  fun showToast(message: String) {
    _state.update { it.copy(toastMessage = message) }
  }

  fun updateUi(transform: (ChannelChatUiState) -> ChannelChatUiState) {
    _state.update(transform)
  }

  private fun replaceByClientOpId(
    list: List<ChannelMessageModel>,
    serverMsg: ChannelMessageModel,
  ): List<ChannelMessageModel> {
    var replaced = false
    val updated = list.map { existing ->
      if ((serverMsg.clientOpId.isNotBlank() && existing.clientOpId == serverMsg.clientOpId) ||
        existing.messageId == serverMsg.messageId
      ) {
        replaced = true
        serverMsg
      } else {
        existing
      }
    }
    return if (replaced) updated else (updated + serverMsg)
  }

  private fun mergeChannelMessages(
    existing: List<ChannelMessageModel>,
    incoming: List<ChannelMessageModel>,
  ): List<ChannelMessageModel> {
    val map = LinkedHashMap<String, ChannelMessageModel>()
    existing.forEach { m ->
      val key = m.clientOpId.ifBlank { m.messageId }
      map[key] = m
    }
    incoming.forEach { m ->
      val key = m.clientOpId.ifBlank { m.messageId }
      map[key] = m
    }
    return map.values.sortedWith(compareBy<ChannelMessageModel> { it.createdAtMs }.thenBy { it.messageId })
  }
}
