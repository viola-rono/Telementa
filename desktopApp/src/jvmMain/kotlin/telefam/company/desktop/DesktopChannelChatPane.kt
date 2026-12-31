package telefam.company.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DesktopChannelDetail(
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

data class DesktopChannelJoinResult(
  val isJoined: Boolean = true,
  val isMuted: Boolean = false,
  val userRole: String = "subscriber",
  val memberCount: Int = 1,
)

data class DesktopChannelMessage(
  val messageId: String,
  val channelId: String,
  val senderUserId: String,
  val senderName: String = "",
  val senderAvatarUrl: String = "",
  val clientOpId: String = "",
  val messageType: String = "text",
  val bodyText: String = "",
  val mediaUrl: String = "",
  val mediaId: String = "",
  val voiceDurationMs: Long = 0L,
  val viewOnceTtlSec: Int = 0,
  val deliveryStatus: String = "delivered",
  val viewCount: Int = 1,
  val createdAtMs: Long = 0L,
)

data class DesktopChannelMessagesPage(
  val messages: List<DesktopChannelMessage> = emptyList(),
  val hasMore: Boolean = false,
)

private fun formatDesktopChannelViewCount(count: Int): String {
  val safe = count.coerceAtLeast(0)
  return when {
    safe >= 1_000_000 -> String.format(Locale.US, "%.1fM", safe / 1_000_000.0).replace(".0M", "M")
    safe >= 1_000 -> String.format(Locale.US, "%.1fK", safe / 1_000.0).replace(".0K", "K")
    else -> safe.toString()
  }
}

/**
 * Owner-only (POSIX 0600) AES-256-GCM encrypted local cache for Desktop broadcast channels.
 * Device-to-server encryption only (no E2EE).
 */
object DesktopChannelCacheVault {
  private val rootDir: File by lazy {
    File(System.getProperty("user.home"), ".telefam/channel_vault").apply {
      mkdirs()
      hardenDir(this)
    }
  }

  private fun sha256(raw: String): String =
    MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
      .joinToString("") { "%02x".format(it) }.take(32)

  private fun hardenDir(dir: File) {
    runCatching {
      Files.setPosixFilePermissions(
        dir.toPath(),
        setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE),
      )
    }
  }

  private fun hardenFile(file: File) {
    runCatching {
      Files.setPosixFilePermissions(
        file.toPath(),
        setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE),
      )
    }
  }

  private fun keyFor(userId: String): SecretKeySpec {
    val kf = File(rootDir, "k_${sha256(userId)}.key")
    val bytes = if (kf.exists() && kf.length() == 32L) {
      kf.readBytes()
    } else {
      ByteArray(32).also { SecureRandom().nextBytes(it) }.also {
        kf.writeBytes(it)
        hardenFile(kf)
      }
    }
    return SecretKeySpec(bytes, "AES")
  }

  fun saveRaw(userId: String, channelId: String, jsonPayload: String) {
    if (userId.isBlank() || channelId.isBlank()) return
    runCatching {
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.ENCRYPT_MODE, keyFor(userId))
      val iv = cipher.iv
      val ct = cipher.doFinal(jsonPayload.toByteArray(Charsets.UTF_8))
      val out = File(rootDir, "c_${sha256(userId)}_${sha256(channelId)}.enc")
      out.outputStream().use {
        it.write(1)
        it.write(iv.size)
        it.write(iv)
        it.write(ct)
      }
      hardenFile(out)
    }
  }

  fun loadRaw(userId: String, channelId: String): String? {
    if (userId.isBlank() || channelId.isBlank()) return null
    val f = File(rootDir, "c_${sha256(userId)}_${sha256(channelId)}.enc")
    if (!f.exists()) return null
    return runCatching {
      val b = f.readBytes()
      if (b.size < 14 || b[0].toInt() != 1) return null
      val ivLen = b[1].toInt() and 0xFF
      val iv = b.copyOfRange(2, 2 + ivLen)
      val ct = b.copyOfRange(2 + ivLen, b.size)
      val cipher = Cipher.getInstance("AES/GCM/NoPadding")
      cipher.init(Cipher.DECRYPT_MODE, keyFor(userId), GCMParameterSpec(128, iv))
      String(cipher.doFinal(ct), Charsets.UTF_8)
    }.getOrNull()
  }
}

private val DesktopChannelComposerBlue = Color(0xFF5D8BF4)

/**
 * Desktop broadcast channel conversation pane matching the reference screenshot:
 * - Frosted header pill (avatar + name + subscriber count, NO calls, NO E2EE)
 * - Viewer's own personal chat theme wallpaper (never forced across members)
 * - Bottom-anchored messages with frosted date + "Channel created" pills
 * - Slim-capsule messages with default double-tick + eye view count visible to all members
 * - Join -> Broadcast composer (avatar, GIF picker, Broadcast input, mute bell, Coming soon paperclip, mic/send + view-once toggle)
 * - Encrypted POSIX 0600 local cache, delayed 220ms skeleton, lazy pagination, batched views
 * - Device-to-server encryption only (no navigation wiring yet)
 */
@Composable
fun DesktopChannelChatPane(
  channelId: String,
  currentUserId: String,
  currentUserName: String,
  chatPrivacy: DesktopChatPrivacyState,
  chatController: DesktopChatController,
  apiClient: DesktopApiClient,
  isDark: Boolean,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val scope = rememberCoroutineScope()
  val activeTheme = DesktopChatPrivacyCatalog.themeById(chatPrivacy.chatThemeId)
  val activeBubble = DesktopChatPrivacyCatalog.bubbleColorById(chatPrivacy.bubbleColorId)
  val accentColor = if (activeTheme.themeId == "none") {
    DesktopChannelComposerBlue
  } else {
    Color(if (isDark) activeBubble.darkEndHex else activeBubble.lightEndHex)
  }

  val pillSurface = if (isDark) Color(0xB820242D) else Color(0xE0F7F8FC)
  val composerSurface = if (isDark) Color(0xD91B1F27) else Color(0xEBFFFFFF)
  val glassBorder = if (isDark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.08f)
  val pillContent = if (isDark) Color.White else Color(0xFF14151A)
  val pillSecondary = if (isDark) Color(0xFFAEB5C2) else Color(0xFF5D6472)

  var detail by remember(channelId) { mutableStateOf(DesktopChannelDetail(channelId = channelId, name = "Channel")) }
  val messages = remember(channelId) { mutableStateListOf<DesktopChannelMessage>() }
  var hasMore by remember(channelId) { mutableStateOf(false) }
  var isLoadingInitial by remember(channelId) { mutableStateOf(true) }
  var showSkeleton by remember(channelId) { mutableStateOf(false) }
  var isLoadingMore by remember(channelId) { mutableStateOf(false) }
  var isJoining by remember(channelId) { mutableStateOf(false) }
  var composerText by remember(channelId) { mutableStateOf("") }
  var showGifPicker by remember(channelId) { mutableStateOf(false) }
  var voiceViewOnce by remember(channelId) { mutableStateOf(false) }
  var statusToast by remember(channelId) { mutableStateOf<String?>(null) }

  val listState = rememberLazyListState()
  val reportedViewIds = remember(channelId) { mutableSetOf<String>() }

  fun persistCache() {
    val payload = buildString {
      append('{')
      append("\"name\":\"").append(DesktopJson.escape(detail.name)).append("\",")
      append("\"username\":\"").append(DesktopJson.escape(detail.username)).append("\",")
      append("\"member_count\":").append(detail.memberCount).append(',')
      append("\"is_joined\":").append(detail.isJoined).append(',')
      append("\"is_muted\":").append(detail.isMuted).append(',')
      append("\"created_at_ms\":").append(detail.createdAtMs).append(',')
      append("\"messages\":[")
      messages.forEachIndexed { i, m ->
        if (i > 0) append(',')
        append('{')
        append("\"message_id\":\"").append(DesktopJson.escape(m.messageId)).append("\",")
        append("\"sender_user_id\":\"").append(DesktopJson.escape(m.senderUserId)).append("\",")
        append("\"client_op_id\":\"").append(DesktopJson.escape(m.clientOpId)).append("\",")
        append("\"message_type\":\"").append(DesktopJson.escape(m.messageType)).append("\",")
        append("\"body_text\":\"").append(DesktopJson.escape(m.bodyText)).append("\",")
        append("\"media_url\":\"").append(DesktopJson.escape(m.mediaUrl)).append("\",")
        append("\"delivery_status\":\"").append(DesktopJson.escape(m.deliveryStatus)).append("\",")
        append("\"view_count\":").append(m.viewCount).append(',')
        append("\"view_once_ttl_sec\":").append(m.viewOnceTtlSec).append(',')
        append("\"created_at_ms\":").append(m.createdAtMs)
        append('}')
      }
      append("]}")
    }
    DesktopChannelCacheVault.saveRaw(currentUserId, channelId, payload)
  }

  LaunchedEffect(channelId) {
    // Hydrate from encrypted local vault immediately
    val cachedRaw = withContext(Dispatchers.IO) { DesktopChannelCacheVault.loadRaw(currentUserId, channelId) }
    if (!cachedRaw.isNullOrBlank()) {
      val root = DesktopJson.parseObject(cachedRaw)
      detail = detail.copy(
        name = DesktopJson.str(root, "name").ifBlank { detail.name },
        username = DesktopJson.str(root, "username"),
        memberCount = DesktopJson.long(root, "member_count", 1L).toInt().coerceAtLeast(1),
        isJoined = DesktopJson.bool(root, "is_joined"),
        isMuted = DesktopJson.bool(root, "is_muted"),
        createdAtMs = DesktopJson.long(root, "created_at_ms", 0L),
      )
      val cachedMsgs = DesktopJson.objList(root, "messages").map { m ->
        DesktopChannelMessage(
          messageId = DesktopJson.str(m, "message_id"),
          channelId = channelId,
          senderUserId = DesktopJson.str(m, "sender_user_id"),
          clientOpId = DesktopJson.str(m, "client_op_id"),
          messageType = DesktopJson.str(m, "message_type").ifBlank { "text" },
          bodyText = DesktopJson.str(m, "body_text"),
          mediaUrl = DesktopJson.str(m, "media_url"),
          deliveryStatus = DesktopJson.str(m, "delivery_status").ifBlank { "delivered" },
          viewCount = DesktopJson.long(m, "view_count", 1L).toInt().coerceAtLeast(1),
          viewOnceTtlSec = DesktopJson.long(m, "view_once_ttl_sec", 0L).toInt(),
          createdAtMs = DesktopJson.long(m, "created_at_ms", 0L),
        )
      }
      messages.clear()
      messages.addAll(cachedMsgs)
    }

    // Delayed skeleton shimmer ONLY when local cache is empty
    val skelJob = launch {
      delay(220L)
      if (isLoadingInitial && messages.isEmpty()) showSkeleton = true
    }
    val dOut = withContext(Dispatchers.IO) { apiClient.getChannelDetail(channelId) }
    if (dOut is DesktopApiOutcome.Ok) detail = dOut.value
    val mOut = withContext(Dispatchers.IO) { apiClient.listChannelMessages(channelId, null, 30) }
    if (mOut is DesktopApiOutcome.Ok) {
      messages.clear()
      messages.addAll(mOut.value.messages)
      hasMore = mOut.value.hasMore
    }
    skelJob.cancel()
    showSkeleton = false
    isLoadingInitial = false
    persistCache()
  }

  LaunchedEffect(statusToast) {
    if (statusToast != null) {
      delay(2200L)
      statusToast = null
    }
  }

  LaunchedEffect(messages.size) {
    if (messages.isNotEmpty()) {
      listState.animateScrollToItem(messages.lastIndex)
    }
  }

  // Lazy load older messages near top
  val shouldLoadOlder by remember(hasMore, isLoadingMore, messages.size) {
    derivedStateOf { hasMore && !isLoadingMore && messages.isNotEmpty() && listState.firstVisibleItemIndex <= 2 }
  }
  LaunchedEffect(shouldLoadOlder) {
    if (shouldLoadOlder) {
      val oldest = messages.firstOrNull()?.createdAtMs ?: return@LaunchedEffect
      isLoadingMore = true
      val res = withContext(Dispatchers.IO) { apiClient.listChannelMessages(channelId, oldest, 30) }
      if (res is DesktopApiOutcome.Ok) {
        val existingIds = messages.map { it.messageId }.toSet()
        val prepended = res.value.messages.filter { it.messageId !in existingIds }
        messages.addAll(0, prepended)
        hasMore = res.value.hasMore
        persistCache()
      }
      isLoadingMore = false
    }
  }

  // Deduplicated batched view reporting
  val visibleIdsKey by remember(messages.size) {
    derivedStateOf {
      listState.layoutInfo.visibleItemsInfo
        .mapNotNull { messages.getOrNull(it.index)?.messageId }
        .filter { it.isNotBlank() && !it.startsWith("local_") && it !in reportedViewIds }
        .joinToString(",")
    }
  }
  LaunchedEffect(visibleIdsKey) {
    if (visibleIdsKey.isNotBlank()) {
      val batch = visibleIdsKey.split(",").filter { it.isNotBlank() && it !in reportedViewIds }
      if (batch.isNotEmpty()) {
        reportedViewIds.addAll(batch)
        val res = withContext(Dispatchers.IO) { apiClient.recordChannelViews(channelId, batch) }
        if (res is DesktopApiOutcome.Ok) {
          val counts = res.value
          for (i in messages.indices) {
            val c = counts[messages[i].messageId]
            if (c != null && c > messages[i].viewCount) {
              messages[i] = messages[i].copy(viewCount = c)
            }
          }
          persistCache()
        }
      }
    }
  }

  fun sendBroadcast(type: String, body: String = "", mediaUrl: String = "", ttlSec: Int = 0) {
    if (!detail.isJoined) return
    val cleanBody = body.trim()
    if (type == "text" && cleanBody.isEmpty()) return
    val opId = UUID.randomUUID().toString().replace("-", "").take(24)
    val localMsg = DesktopChannelMessage(
      messageId = "local_$opId",
      channelId = channelId,
      senderUserId = currentUserId,
      clientOpId = opId,
      messageType = type,
      bodyText = cleanBody,
      mediaUrl = mediaUrl,
      viewOnceTtlSec = ttlSec,
      deliveryStatus = "delivered",
      viewCount = 1,
      createdAtMs = System.currentTimeMillis(),
    )
    messages.add(localMsg)
    if (type == "text") composerText = ""
    persistCache()
    scope.launch {
      val out = withContext(Dispatchers.IO) {
        apiClient.sendChannelMessage(channelId, opId, type, cleanBody, mediaUrl, "", 0L, ttlSec)
      }
      val idx = messages.indexOfFirst { it.clientOpId == opId }
      if (out is DesktopApiOutcome.Ok) {
        if (idx >= 0) messages[idx] = out.value
      } else {
        if (idx >= 0) messages[idx] = messages[idx].copy(deliveryStatus = "queued")
      }
      persistCache()
    }
  }

  Box(modifier = modifier.fillMaxSize()) {
    DesktopChatWallpaperCanvas(theme = activeTheme, isDark = isDark, modifier = Modifier.fillMaxSize())

    Column(modifier = Modifier.fillMaxSize()) {
      // Frosted Header Pill (NO calls, NO E2EE)
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Box(
          modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(pillSurface)
            .border(0.8.dp, glassBorder, CircleShape)
            .clickable(onClick = onBack),
          contentAlignment = Alignment.Center,
        ) {
          DesktopChannelLucideBack(color = pillContent, size = 19.dp)
        }
        Row(
          modifier = Modifier
            .weight(1f)
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(pillSurface)
            .border(0.8.dp, glassBorder, RoundedCornerShape(24.dp))
            .padding(start = 6.dp, end = 16.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Box(
            modifier = Modifier
              .size(36.dp)
              .clip(CircleShape)
              .background(Color(0xFFD97B66)),
            contentAlignment = Alignment.Center,
          ) {
            val initials = detail.name.trim().take(2).uppercase(Locale.getDefault()).ifBlank { "CH" }
            Text(initials, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
          }
          Spacer(Modifier.width(10.dp))
          Column(modifier = Modifier.weight(1f)) {
            Text(detail.name.ifBlank { "Channel" }, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = pillContent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val subText = if (detail.memberCount == 1) "1 subscriber" else "${detail.memberCount} subscribers"
            Text(subText, fontSize = 12.sp, color = pillSecondary, maxLines = 1)
          }
        }
      }

      // Messages
      Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        if (showSkeleton && messages.isEmpty()) {
          Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.Bottom,
          ) {
            repeat(3) { i ->
              Box(
                modifier = Modifier
                  .align(if (i % 2 == 0) Alignment.Start else Alignment.End)
                  .fillMaxWidth(if (i == 1) 0.4f else 0.55f)
                  .height(36.dp)
                  .clip(RoundedCornerShape(18.dp))
                  .background(if (isDark) Color(0x55333A48) else Color(0x99D4DAE5)),
              )
              Spacer(Modifier.height(8.dp))
            }
          }
        } else {
          LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.Bottom,
            contentPadding = PaddingValues(top = 8.dp, bottom = 10.dp),
            modifier = Modifier.fillMaxSize(),
          ) {
            if (messages.isEmpty() && !isLoadingInitial) {
              item {
                val dateLabel = SimpleDateFormat("MMMM d", Locale.getDefault())
                  .format(Date(detail.createdAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()))
                DesktopChannelCenterPill(dateLabel, isDark)
                DesktopChannelCenterPill("Channel created", isDark)
              }
            } else {
              itemsIndexed(messages, key = { _, m -> m.clientOpId.ifBlank { m.messageId } }) { idx, msg ->
                val showDate = idx == 0 || SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date(messages[idx - 1].createdAtMs)) !=
                  SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date(msg.createdAtMs))
                if (showDate && msg.createdAtMs > 0L) {
                  DesktopChannelCenterPill(SimpleDateFormat("MMMM d", Locale.getDefault()).format(Date(msg.createdAtMs)), isDark)
                }
                if (msg.messageType == "system") {
                  DesktopChannelCenterPill(msg.bodyText.ifBlank { "Channel created" }, isDark)
                } else {
                  val isOwn = msg.senderUserId == currentUserId
                  val tColor = if (isOwn || isDark) Color.White else Color(0xFF14151A)
                  val mColor = if (isOwn) Color.White.copy(alpha = 0.82f) else pillSecondary
                  Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 3.dp),
                    horizontalArrangement = if (isOwn) Arrangement.End else Arrangement.Start,
                  ) {
                    Box(
                      modifier = Modifier
                        .widthIn(max = 360.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .then(
                          if (isOwn) {
                            Modifier.background(
                              Brush.horizontalGradient(
                                listOf(
                                  Color(if (isDark) activeBubble.darkStartHex else activeBubble.lightStartHex),
                                  accentColor,
                                ),
                              ),
                            )
                          } else {
                            Modifier.background(pillSurface)
                          },
                        )
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                      Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                          text = msg.bodyText.ifBlank { msg.messageType.uppercase(Locale.getDefault()) },
                          color = tColor,
                          fontSize = 14.sp,
                        )
                        Row(
                          modifier = Modifier.align(Alignment.End),
                          verticalAlignment = Alignment.CenterVertically,
                          horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                          DesktopChannelLucideEye(color = mColor, size = 12.dp)
                          Text(formatDesktopChannelViewCount(msg.viewCount), color = mColor, fontSize = 10.5.sp)
                          if (msg.createdAtMs > 0L) {
                            Text(
                              SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.createdAtMs)),
                              color = mColor,
                              fontSize = 10.5.sp,
                            )
                          }
                          if (isOwn) {
                            DesktopChannelLucideDoubleCheck(color = mColor, size = 13.dp)
                          }
                        }
                      }
                    }
                  }
                }
              }
            }
          }
        }

        if (statusToast != null) {
          Box(
            modifier = Modifier
              .align(Alignment.BottomCenter)
              .padding(bottom = 12.dp)
              .clip(RoundedCornerShape(16.dp))
              .background(if (isDark) Color(0xE6222630) else Color(0xE6FFFFFF))
              .padding(horizontal = 14.dp, vertical = 6.dp),
          ) {
            Text(statusToast.orEmpty(), fontSize = 12.5.sp, color = pillContent)
          }
        }
      }

      // Bottom Bar: Join -> Broadcast Composer
      if (!detail.isJoined) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .background(composerSurface)
            .border(0.6.dp, glassBorder)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
          Button(
            onClick = {
              isJoining = true
              scope.launch {
                val res = withContext(Dispatchers.IO) { apiClient.joinChannel(channelId) }
                if (res is DesktopApiOutcome.Ok) {
                  detail = detail.copy(
                    isJoined = true,
                    isMuted = res.value.isMuted,
                    userRole = res.value.userRole,
                    memberCount = res.value.memberCount,
                  )
                  persistCache()
                } else if (res is DesktopApiOutcome.Fail) {
                  statusToast = if (res.statusCode == 403) "Invite link required" else res.message
                }
                isJoining = false
              }
            },
            enabled = !isJoining,
            shape = RoundedCornerShape(24.dp),
            colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color.White),
            modifier = Modifier.fillMaxWidth().height(48.dp),
          ) {
            if (isJoining) {
              CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(8.dp))
              Text("Joining…", fontWeight = FontWeight.SemiBold)
            } else {
              Text("Join", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
          }
        }
      } else {
        val hasText = composerText.isNotBlank()
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .background(composerSurface)
            .border(0.6.dp, glassBorder)
            .padding(horizontal = 12.dp, vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          // User avatar
          Box(
            modifier = Modifier
              .size(34.dp)
              .clip(CircleShape)
              .background(Color(0xFF4B5563)),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              currentUserName.trim().take(2).uppercase(Locale.getDefault()).ifBlank { "U" },
              color = Color.White,
              fontSize = 12.sp,
              fontWeight = FontWeight.Bold,
            )
          }

          // GIF button
          Box(
            modifier = Modifier
              .size(48.dp)
              .clip(CircleShape)
              .clickable { showGifPicker = !showGifPicker },
            contentAlignment = Alignment.Center,
          ) {
            Box(
              modifier = Modifier
                .border(1.6.dp, if (showGifPicker) accentColor else pillSecondary, RoundedCornerShape(6.dp))
                .padding(horizontal = 4.dp, vertical = 1.dp),
            ) {
              Text("GIF", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = if (showGifPicker) accentColor else pillSecondary)
            }
          }

          // Broadcast input
          Box(modifier = Modifier.weight(1f).padding(horizontal = 4.dp), contentAlignment = Alignment.CenterStart) {
            if (composerText.isEmpty()) Text("Broadcast", color = pillSecondary, fontSize = 15.5.sp)
            BasicTextField(
              value = composerText,
              onValueChange = { composerText = it },
              maxLines = 4,
              textStyle = TextStyle(fontSize = 15.5.sp, color = pillContent),
              cursorBrush = SolidColor(accentColor),
              modifier = Modifier.fillMaxWidth(),
            )
          }

          // View-once toggle chip for voice notes
          if (!hasText) {
            Box(
              modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable {
                  voiceViewOnce = !voiceViewOnce
                  statusToast = if (voiceViewOnce) "View-once voice on" else "View-once voice off"
                },
              contentAlignment = Alignment.Center,
            ) {
              Box(
                modifier = Modifier
                  .size(22.dp)
                  .border(1.6.dp, if (voiceViewOnce) accentColor else pillSecondary, CircleShape),
                contentAlignment = Alignment.Center,
              ) {
                Text("1", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = if (voiceViewOnce) accentColor else pillSecondary)
              }
            }
          }

          // Mute bell toggle
          IconButton(
            onClick = {
              val target = !detail.isMuted
              detail = detail.copy(isMuted = target)
              statusToast = if (target) "Notifications muted" else "Notifications unmuted"
              persistCache()
              scope.launch {
                withContext(Dispatchers.IO) { apiClient.setChannelMute(channelId, target) }
              }
            },
            modifier = Modifier.size(48.dp),
          ) {
            DesktopChannelLucideBell(
              muted = detail.isMuted,
              color = if (detail.isMuted) accentColor else pillSecondary,
              size = 20.dp,
            )
          }

          // Paperclip (Coming soon)
          if (!hasText) {
            IconButton(
              onClick = { statusToast = "Coming soon" },
              modifier = Modifier.size(48.dp),
            ) {
              DesktopChannelLucidePaperclip(color = pillSecondary, size = 20.dp)
            }
          }

          // Mic / Send
          Box(
            modifier = Modifier
              .size(48.dp)
              .clip(CircleShape)
              .background(if (activeTheme.themeId == "none") DesktopChannelComposerBlue else accentColor)
              .clickable {
                if (hasText) {
                  sendBroadcast("text", composerText)
                } else {
                  statusToast = if (voiceViewOnce) "Voice note (view-once) ready" else "Voice note ready"
                }
              },
            contentAlignment = Alignment.Center,
          ) {
            if (hasText) {
              DesktopChannelLucideSend(color = Color.White, size = 20.dp)
            } else {
              DesktopChannelLucideMic(color = Color.White, size = 20.dp)
            }
          }
        }

        AnimatedVisibility(
          visible = showGifPicker,
          enter = expandVertically() + fadeIn(),
          exit = shrinkVertically() + fadeOut(),
        ) {
          DesktopGiflyPickerPanel(
            controller = chatController,
            apiClient = apiClient,
            accentColor = accentColor,
            onSendItem = { item, tab ->
              val mType = when (tab) {
                DesktopGiflyTab.GIFS -> "gif"
                DesktopGiflyTab.CLIPS -> "clip"
                else -> "sticker"
              }
              sendBroadcast(mType, "", item.mediaUrl, 0)
              showGifPicker = false
            },
            onClose = { showGifPicker = false },
          )
        }
      }
    }
  }
}

@Composable
private fun DesktopChannelCenterPill(label: String, isDark: Boolean) {
  Box(
    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier = Modifier
        .clip(RoundedCornerShape(14.dp))
        .background(if (isDark) Color(0x99262B36) else Color(0xCCFFFFFF))
        .padding(horizontal = 14.dp, vertical = 4.dp),
    ) {
      Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = if (isDark) Color.White else Color(0xFF1E222B))
    }
  }
}

@Composable
private fun DesktopChannelLucideBack(color: Color, size: Dp) {
  Canvas(Modifier.size(size)) {
    val s = this.size.width / 24f
    val st = Stroke(2.1f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawLine(color, Offset(19f * s, 12f * s), Offset(5f * s, 12f * s), st.width, StrokeCap.Round)
    drawPath(Path().apply { moveTo(12f * s, 19f * s); lineTo(5f * s, 12f * s); lineTo(12f * s, 5f * s) }, color, style = st)
  }
}

@Composable
private fun DesktopChannelLucideEye(color: Color, size: Dp) {
  Canvas(Modifier.size(size)) {
    val s = this.size.width / 24f
    val st = Stroke(2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(
      Path().apply {
        moveTo(2f * s, 12f * s)
        cubicTo(5.5f * s, 6f * s, 18.5f * s, 6f * s, 22f * s, 12f * s)
        cubicTo(18.5f * s, 18f * s, 5.5f * s, 18f * s, 2f * s, 12f * s)
        close()
      },
      color,
      style = st,
    )
    drawCircle(color, 2.8f * s, Offset(12f * s, 12f * s), style = st)
  }
}

@Composable
private fun DesktopChannelLucideDoubleCheck(color: Color, size: Dp) {
  Canvas(Modifier.size(size)) {
    val s = this.size.width / 24f
    val st = Stroke(2.2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(Path().apply { moveTo(1.5f * s, 12.5f * s); lineTo(6.5f * s, 17.5f * s); lineTo(16.5f * s, 7f * s) }, color, style = st)
    drawPath(Path().apply { moveTo(11f * s, 16.5f * s); lineTo(12.2f * s, 17.5f * s); lineTo(22.5f * s, 7f * s) }, color, style = st)
  }
}

@Composable
private fun DesktopChannelLucideBell(muted: Boolean, color: Color, size: Dp) {
  Canvas(Modifier.size(size)) {
    val s = this.size.width / 24f
    val st = Stroke(1.9f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(
      Path().apply {
        moveTo(18f * s, 8f * s)
        cubicTo(18f * s, 4.7f * s, 15.3f * s, 2f * s, 12f * s, 2f * s)
        cubicTo(8.7f * s, 2f * s, 6f * s, 4.7f * s, 6f * s, 8f * s)
        cubicTo(6f * s, 15f * s, 3f * s, 17f * s, 3f * s, 17f * s)
        lineTo(21f * s, 17f * s)
        cubicTo(21f * s, 17f * s, 18f * s, 15f * s, 18f * s, 8f * s)
      },
      color,
      style = st,
    )
    if (muted) drawLine(color, Offset(2f * s, 2f * s), Offset(22f * s, 22f * s), st.width, StrokeCap.Round)
  }
}

@Composable
private fun DesktopChannelLucidePaperclip(color: Color, size: Dp) {
  Canvas(Modifier.size(size)) {
    val s = this.size.width / 24f
    val st = Stroke(1.9f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(
      Path().apply {
        moveTo(21.44f * s, 11.05f * s)
        lineTo(12.25f * s, 20.24f * s)
        cubicTo(9.9f * s, 22.6f * s, 6.1f * s, 22.6f * s, 3.76f * s, 20.24f * s)
        cubicTo(1.41f * s, 17.9f * s, 1.41f * s, 14.1f * s, 3.76f * s, 11.76f * s)
        lineTo(12.95f * s, 2.57f * s)
        cubicTo(14.5f * s, 1f * s, 17.05f * s, 1f * s, 18.6f * s, 2.57f * s)
        cubicTo(20.17f * s, 4.13f * s, 20.17f * s, 6.66f * s, 18.6f * s, 8.23f * s)
        lineTo(9.41f * s, 17.41f * s)
      },
      color,
      style = st,
    )
  }
}

@Composable
private fun DesktopChannelLucideMic(color: Color, size: Dp) {
  Canvas(Modifier.size(size)) {
    val s = this.size.width / 24f
    val st = Stroke(2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawRoundRect(color, Offset(9f * s, 2f * s), Size(6f * s, 11f * s), CornerRadius(3f * s, 3f * s), style = st)
    drawPath(
      Path().apply {
        moveTo(5f * s, 11f * s)
        cubicTo(5f * s, 15f * s, 8.1f * s, 18f * s, 12f * s, 18f * s)
        cubicTo(15.9f * s, 18f * s, 19f * s, 15f * s, 19f * s, 11f * s)
      },
      color,
      style = st,
    )
    drawLine(color, Offset(12f * s, 18f * s), Offset(12f * s, 22f * s), st.width, StrokeCap.Round)
  }
}

@Composable
private fun DesktopChannelLucideSend(color: Color, size: Dp) {
  Canvas(Modifier.size(size)) {
    val s = this.size.width / 24f
    val st = Stroke(2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(
      Path().apply {
        moveTo(22f * s, 2f * s)
        lineTo(11f * s, 13f * s)
        moveTo(22f * s, 2f * s)
        lineTo(15f * s, 22f * s)
        lineTo(11f * s, 13f * s)
        lineTo(2f * s, 9f * s)
        close()
      },
      color,
      style = st,
    )
  }
}
