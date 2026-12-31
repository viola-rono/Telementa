package telefam.company.chat

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import telefam.company.data.local.ChatConversationEntity
import telefam.company.data.local.ChatMessageEntity
import telefam.company.data.local.ChatSecurityFlagEntity
import telefam.company.data.local.PendingChatOpEntity
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class TelefamAccountChatSnapshot(
  val conversations: List<ChatConversationEntity>,
  val messages: List<ChatMessageEntity>,
  val securityFlags: List<ChatSecurityFlagEntity>,
  val pendingOps: List<PendingChatOpEntity>,
  val deltaCursors: Map<String, Long>,
)

/**
 * Per-account AES-256-GCM encrypted snapshot vault stored in app-private noBackupFilesDir.
 * Preserves decrypted chat caches across account switches & sign-outs without ever persisting
 * plaintext decrypted messages on disk. Uses Android Keystore where available and falls back
 * to a random 256-bit key in noBackupFilesDir only in non-Keystore JVM test runtimes.
 */
object TelefamPerAccountCacheVault {
  private const val ANDROID_KEYSTORE = "AndroidKeyStore"
  private const val KEY_ALIAS_PREFIX = "telefam_chat_vault_"
  private const val VAULT_DIR = "telefam_chat_vault"
  private const val GCM_TAG_BITS = 128
  private const val GCM_IV_BYTES = 12
  private const val FORMAT_VERSION = 1

  private fun vaultRoot(context: Context): File {
    val dir = File(context.noBackupFilesDir, VAULT_DIR)
    if (!dir.exists()) dir.mkdirs()
    return dir
  }

  private fun accountHash(userId: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
      .digest(userId.trim().toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }.take(32)
  }

  private fun snapshotFile(context: Context, userId: String): File =
    File(vaultRoot(context), "acct_${accountHash(userId)}.enc")

  private fun fallbackKeyFile(context: Context, userId: String): File =
    File(vaultRoot(context), "acct_${accountHash(userId)}.key")

  private fun getOrCreateKey(context: Context, userId: String): SecretKey {
    val alias = KEY_ALIAS_PREFIX + accountHash(userId)
    val keystoreKey = runCatching {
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
    if (keystoreKey != null) return keystoreKey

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

  fun saveSnapshot(
    context: Context,
    userId: String,
    snapshot: TelefamAccountChatSnapshot,
  ) {
    val cleanUid = userId.trim()
    if (cleanUid.isBlank()) return
    runCatching {
      val json = encodeSnapshot(snapshot).toString().toByteArray(Charsets.UTF_8)
      val key = getOrCreateKey(context, cleanUid)
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.ENCRYPT_MODE, key)
      val iv = cipher.iv
      val ciphertext = cipher.doFinal(json)

      val outFile = snapshotFile(context, cleanUid)
      val tmpFile = File(outFile.parentFile, "${outFile.name}.tmp")
      tmpFile.outputStream().use { out ->
        out.write(FORMAT_VERSION)
        out.write(iv.size)
        out.write(iv)
        out.write(ciphertext)
      }
      if (outFile.exists()) outFile.delete()
      tmpFile.renameTo(outFile)
    }
  }

  fun loadSnapshot(context: Context, userId: String): TelefamAccountChatSnapshot? {
    val cleanUid = userId.trim()
    if (cleanUid.isBlank()) return null
    val file = snapshotFile(context, cleanUid)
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
      val key = getOrCreateKey(context, cleanUid)
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
      val plain = cipher.doFinal(ct)
      decodeSnapshot(JSONObject(String(plain, Charsets.UTF_8)))
    }.getOrNull()
  }

  fun deleteAccountCache(context: Context, userId: String) {
    val cleanUid = userId.trim()
    if (cleanUid.isBlank()) return
    runCatching { snapshotFile(context, cleanUid).delete() }
    runCatching { fallbackKeyFile(context, cleanUid).delete() }
    runCatching {
      val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
      val alias = KEY_ALIAS_PREFIX + accountHash(cleanUid)
      if (ks.containsAlias(alias)) ks.deleteEntry(alias)
    }
  }

  fun hasAccountSnapshot(context: Context, userId: String): Boolean {
    val cleanUid = userId.trim()
    if (cleanUid.isBlank()) return false
    return snapshotFile(context, cleanUid).exists()
  }

  private fun encodeSnapshot(snapshot: TelefamAccountChatSnapshot): JSONObject {
    val root = JSONObject()
    root.put("conversations", JSONArray().apply {
      snapshot.conversations.forEach { c ->
        put(
          JSONObject()
            .put("conversationId", c.conversationId)
            .put("peerUserId", c.peerUserId)
            .put("peerFullName", c.peerFullName)
            .put("peerUsername", c.peerUsername)
            .put("peerAvatarUrl", c.peerAvatarUrl)
            .put("lastMessageId", c.lastMessageId)
            .put("lastMessageType", c.lastMessageType)
            .put("lastSenderId", c.lastSenderId)
            .put("lastMessagePreviewPlain", c.lastMessagePreviewPlain)
            .put("lastDeliveryStatus", c.lastDeliveryStatus)
            .put("lastMessageAtMs", c.lastMessageAtMs)
            .put("unreadCount", c.unreadCount)
            .put("isArchived", c.isArchived)
            .put("isMuted", c.isMuted)
            .put("isDeletedLocally", c.isDeletedLocally)
            .put("isOnline", c.isOnline)
            .put("lastSeenMs", c.lastSeenMs)
            .put("lastSeenLabel", c.lastSeenLabel)
            .put("canCall", c.canCall)
            .put("canScreenshot", c.canScreenshot)
            .put("canShareChats", c.canShareChats)
            .put("canCopyMessages", c.canCopyMessages)
            .put("canDownloadMedia", c.canDownloadMedia)
            .put("showReadReceipts", c.showReadReceipts)
            .put("showTypingIndicator", c.showTypingIndicator)
            .put("showOnlineIndicator", c.showOnlineIndicator)
            .put("showLastSeen", c.showLastSeen)
            .put("peerDeleted", c.peerDeleted)
            .put("peerVerificationTier", c.peerVerificationTier)
            .put("requestStatus", c.requestStatus)
            .put("isGroup", c.isGroup)
            .put("isChannel", c.isChannel)
            .put("isBlocked", c.isBlocked)
            .put("draftText", c.draftText)
            .put("updatedAtMs", c.updatedAtMs),
        )
      }
    })
    root.put("messages", JSONArray().apply {
      snapshot.messages.forEach { m ->
        put(
          JSONObject()
            .put("messageId", m.messageId)
            .put("conversationId", m.conversationId)
            .put("senderUserId", m.senderUserId)
            .put("recipientUserId", m.recipientUserId)
            .put("clientOpId", m.clientOpId)
            .put("messageType", m.messageType)
            .put("plainText", m.plainText)
            .put("mediaUrl", m.mediaUrl)
            .put("mediaLocalPath", m.mediaLocalPath)
            .put("mediaId", m.mediaId)
            .put("voiceDurationMs", m.voiceDurationMs)
            .put("viewOnceTtlSec", m.viewOnceTtlSec)
            .put("viewOnceOpenedAtMs", m.viewOnceOpenedAtMs)
            .put("viewOnceExpiresAtMs", m.viewOnceExpiresAtMs)
            .put("forwardedFromUserId", m.forwardedFromUserId)
            .put("deliveryStatus", m.deliveryStatus)
            .put("syncState", m.syncState)
            .put("editedAtMs", m.editedAtMs)
            .put("isPendingUnsend", m.isPendingUnsend)
            .put("createdAtMs", m.createdAtMs)
            .put("starGiftAmount", m.starGiftAmount)
            .put("starGiftTxId", m.starGiftTxId)
            .put("starGiftVerified", m.starGiftVerified),
        )
      }
    })
    root.put("securityFlags", JSONArray().apply {
      snapshot.securityFlags.forEach { f ->
        put(
          JSONObject()
            .put("flagId", f.flagId)
            .put("conversationId", f.conversationId)
            .put("messageId", f.messageId)
            .put("actorUserId", f.actorUserId)
            .put("targetUserId", f.targetUserId)
            .put("flagType", f.flagType)
            .put("details", f.details)
            .put("isSynced", f.isSynced)
            .put("createdAtMs", f.createdAtMs),
        )
      }
    })
    root.put("pendingOps", JSONArray().apply {
      snapshot.pendingOps.forEach { op ->
        put(
          JSONObject()
            .put("opId", op.opId)
            .put("opKind", op.opKind)
            .put("conversationId", op.conversationId)
            .put("targetMessageId", op.targetMessageId)
            .put("payloadJson", op.payloadJson)
            .put("createdAtMs", op.createdAtMs)
            .put("retryCount", op.retryCount)
            .put("nextRetryAtMs", op.nextRetryAtMs),
        )
      }
    })
    root.put("deltaCursors", JSONObject().apply {
      snapshot.deltaCursors.forEach { (convId, ts) -> put(convId, ts) }
    })
    return root
  }

  private fun decodeSnapshot(root: JSONObject): TelefamAccountChatSnapshot {
    val convs = buildList {
      val arr = root.optJSONArray("conversations") ?: return@buildList
      for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        add(
          ChatConversationEntity(
            conversationId = o.optString("conversationId"),
            peerUserId = o.optString("peerUserId"),
            peerFullName = o.optString("peerFullName"),
            peerUsername = o.optString("peerUsername"),
            peerAvatarUrl = o.optString("peerAvatarUrl"),
            lastMessageId = o.optString("lastMessageId"),
            lastMessageType = o.optString("lastMessageType"),
            lastSenderId = o.optString("lastSenderId"),
            lastMessagePreviewPlain = o.optString("lastMessagePreviewPlain"),
            lastDeliveryStatus = o.optString("lastDeliveryStatus"),
            lastMessageAtMs = o.optLong("lastMessageAtMs"),
            unreadCount = o.optInt("unreadCount"),
            isArchived = o.optBoolean("isArchived"),
            isMuted = o.optBoolean("isMuted"),
            isDeletedLocally = o.optBoolean("isDeletedLocally"),
            isOnline = o.optBoolean("isOnline"),
            lastSeenMs = o.optLong("lastSeenMs"),
            lastSeenLabel = o.optString("lastSeenLabel"),
            canCall = o.optBoolean("canCall", true),
            canScreenshot = o.optBoolean("canScreenshot", true),
            canShareChats = o.optBoolean("canShareChats", true),
            canCopyMessages = o.optBoolean("canCopyMessages", true),
            canDownloadMedia = o.optBoolean("canDownloadMedia", true),
            showReadReceipts = o.optBoolean("showReadReceipts", true),
            showTypingIndicator = o.optBoolean("showTypingIndicator", true),
            showOnlineIndicator = o.optBoolean("showOnlineIndicator", true),
            showLastSeen = o.optBoolean("showLastSeen", true),
            peerDeleted = o.optBoolean("peerDeleted"),
            peerVerificationTier = o.optString("peerVerificationTier"),
            requestStatus = o.optString("requestStatus", "none"),
            isGroup = o.optBoolean("isGroup"),
            isChannel = o.optBoolean("isChannel"),
            isBlocked = o.optBoolean("isBlocked"),
            draftText = o.optString("draftText"),
            updatedAtMs = o.optLong("updatedAtMs"),
          ),
        )
      }
    }
    val msgs = buildList {
      val arr = root.optJSONArray("messages") ?: return@buildList
      for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        add(
          ChatMessageEntity(
            messageId = o.optString("messageId"),
            conversationId = o.optString("conversationId"),
            senderUserId = o.optString("senderUserId"),
            recipientUserId = o.optString("recipientUserId"),
            clientOpId = o.optString("clientOpId"),
            messageType = o.optString("messageType"),
            plainText = o.optString("plainText"),
            mediaUrl = o.optString("mediaUrl"),
            mediaLocalPath = o.optString("mediaLocalPath"),
            mediaId = o.optString("mediaId"),
            voiceDurationMs = o.optLong("voiceDurationMs"),
            viewOnceTtlSec = o.optInt("viewOnceTtlSec"),
            viewOnceOpenedAtMs = o.optLong("viewOnceOpenedAtMs"),
            viewOnceExpiresAtMs = o.optLong("viewOnceExpiresAtMs"),
            forwardedFromUserId = o.optString("forwardedFromUserId"),
            deliveryStatus = o.optString("deliveryStatus"),
            syncState = o.optString("syncState"),
            editedAtMs = o.optLong("editedAtMs"),
            isPendingUnsend = o.optBoolean("isPendingUnsend"),
            createdAtMs = o.optLong("createdAtMs"),
            starGiftAmount = o.optLong("starGiftAmount"),
            starGiftTxId = o.optString("starGiftTxId"),
            starGiftVerified = o.optBoolean("starGiftVerified"),
          ),
        )
      }
    }
    val flags = buildList {
      val arr = root.optJSONArray("securityFlags") ?: return@buildList
      for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        add(
          ChatSecurityFlagEntity(
            flagId = o.optString("flagId"),
            conversationId = o.optString("conversationId"),
            messageId = o.optString("messageId"),
            actorUserId = o.optString("actorUserId"),
            targetUserId = o.optString("targetUserId"),
            flagType = o.optString("flagType"),
            details = o.optString("details"),
            isSynced = o.optBoolean("isSynced"),
            createdAtMs = o.optLong("createdAtMs"),
          ),
        )
      }
    }
    val ops = buildList {
      val arr = root.optJSONArray("pendingOps") ?: return@buildList
      for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        add(
          PendingChatOpEntity(
            opId = o.optString("opId"),
            opKind = o.optString("opKind"),
            conversationId = o.optString("conversationId"),
            targetMessageId = o.optString("targetMessageId"),
            payloadJson = o.optString("payloadJson"),
            createdAtMs = o.optLong("createdAtMs"),
            retryCount = o.optInt("retryCount"),
            nextRetryAtMs = o.optLong("nextRetryAtMs"),
          ),
        )
      }
    }
    val cursors = mutableMapOf<String, Long>()
    val curObj = root.optJSONObject("deltaCursors")
    if (curObj != null) {
      val keys = curObj.keys()
      while (keys.hasNext()) {
        val k = keys.next()
        cursors[k] = curObj.optLong(k)
      }
    }
    return TelefamAccountChatSnapshot(convs, msgs, flags, ops, cursors)
  }
}
