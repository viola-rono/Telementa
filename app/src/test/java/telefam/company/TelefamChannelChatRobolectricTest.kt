package telefam.company

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Response
import telefam.company.chat.ChannelChatSnapshot
import telefam.company.chat.ChannelDetailModel
import telefam.company.chat.ChannelMessageModel
import telefam.company.chat.TelefamChannelCacheVault
import telefam.company.chat.TelefamChannelChatRepository
import telefam.company.chat.formatChannelViewCount
import telefam.company.data.network.ChannelDetailDto
import telefam.company.data.network.ChannelDetailResponseDto
import telefam.company.data.network.ChannelJoinResponseDto
import telefam.company.data.network.ChannelMessageDto
import telefam.company.data.network.ChannelMessageSingleResponseDto
import telefam.company.data.network.ChannelMessagesListResponseDto
import telefam.company.data.network.ChannelMuteRequestDto
import telefam.company.data.network.ChannelMuteResponseDto
import telefam.company.data.network.ChannelViewsBatchRequestDto
import telefam.company.data.network.ChannelViewsBatchResponseDto
import telefam.company.data.network.SendChannelMessageRequestDto

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TelefamChannelChatRobolectricTest {

  private class FakeChannelChatApi : AbstractTestChatApiStub() {
    var offline = false
    var isJoined = false
    var isMuted = false
    var memberCount = 2
    val storedMessages = mutableListOf<ChannelMessageDto>()
    val seenByUser = mutableMapOf<String, MutableSet<String>>()
    var sendCalls = 0
    var muteCalls = 0

    override suspend fun getChannelDetail(
      bearer: String,
      deviceFingerprint: String,
      channelId: String,
    ): Response<ChannelDetailResponseDto> {
      if (offline) throw RuntimeException("offline")
      return Response.success(
        ChannelDetailResponseDto(
          success = true,
          channel = ChannelDetailDto(
            channelId = channelId,
            ownerUserId = "owner_1",
            name = "Date hub",
            username = "date_hub",
            handleUrl = "t.me/date_hub",
            visibility = "public",
            memberCount = memberCount,
            isJoined = isJoined,
            isMuted = isMuted,
            userRole = if (isJoined) "subscriber" else "",
            createdAtMs = 1_735_516_800_000L,
          ),
        ),
      )
    }

    override suspend fun joinChannel(
      bearer: String,
      deviceFingerprint: String,
      channelId: String,
    ): Response<ChannelJoinResponseDto> {
      if (offline) throw RuntimeException("offline")
      if (!isJoined) {
        isJoined = true
        memberCount += 1
      }
      return Response.success(
        ChannelJoinResponseDto(
          success = true,
          isJoined = true,
          isMuted = isMuted,
          userRole = "subscriber",
          memberCount = memberCount,
        ),
      )
    }

    override suspend fun setChannelMute(
      bearer: String,
      deviceFingerprint: String,
      channelId: String,
      request: ChannelMuteRequestDto,
    ): Response<ChannelMuteResponseDto> {
      if (offline) throw RuntimeException("offline")
      muteCalls += 1
      isMuted = request.isMuted
      return Response.success(ChannelMuteResponseDto(success = true, isMuted = isMuted))
    }

    override suspend fun listChannelMessages(
      bearer: String,
      deviceFingerprint: String,
      channelId: String,
      beforeMs: Long?,
      limit: Int,
    ): Response<ChannelMessagesListResponseDto> {
      if (offline) throw RuntimeException("offline")
      return Response.success(
        ChannelMessagesListResponseDto(
          success = true,
          messages = storedMessages.toList(),
          hasMore = false,
        ),
      )
    }

    override suspend fun sendChannelMessage(
      bearer: String,
      deviceFingerprint: String,
      channelId: String,
      request: SendChannelMessageRequestDto,
    ): Response<ChannelMessageSingleResponseDto> {
      if (offline) throw RuntimeException("offline")
      sendCalls += 1
      val existing = storedMessages.firstOrNull { it.clientOpId == request.clientOpId && request.clientOpId.isNotBlank() }
      if (existing != null) {
        return Response.success(ChannelMessageSingleResponseDto(success = true, message = existing))
      }
      val msg = ChannelMessageDto(
        messageId = "chm_${storedMessages.size + 1}",
        channelId = channelId,
        senderUserId = "user_a",
        clientOpId = request.clientOpId,
        messageType = request.messageType,
        bodyText = request.bodyText,
        mediaUrl = request.mediaUrl,
        deliveryStatus = "delivered",
        viewCount = 1,
        createdAtMs = 1_735_516_900_000L + storedMessages.size * 1000L,
      )
      storedMessages.add(msg)
      seenByUser.getOrPut(msg.messageId) { mutableSetOf() }.add("user_a")
      return Response.success(ChannelMessageSingleResponseDto(success = true, message = msg))
    }

    override suspend fun recordChannelViews(
      bearer: String,
      deviceFingerprint: String,
      channelId: String,
      request: ChannelViewsBatchRequestDto,
    ): Response<ChannelViewsBatchResponseDto> {
      if (offline) throw RuntimeException("offline")
      val counts = mutableMapOf<String, Int>()
      val viewer = bearer.removePrefix("Bearer ").trim()
      request.messageIds.forEach { id ->
        val idx = storedMessages.indexOfFirst { it.messageId == id }
        if (idx >= 0) {
          val set = seenByUser.getOrPut(id) { mutableSetOf() }
          set.add(viewer)
          val updated = storedMessages[idx].copy(viewCount = set.size)
          storedMessages[idx] = updated
          counts[id] = updated.viewCount
        }
      }
      return Response.success(ChannelViewsBatchResponseDto(success = true, viewCounts = counts))
    }
  }

  @Test
  fun formatChannelViewCount_formatsCompactly() {
    assertEquals("0", formatChannelViewCount(0))
    assertEquals("12", formatChannelViewCount(12))
    assertEquals("999", formatChannelViewCount(999))
    assertEquals("1K", formatChannelViewCount(1_000))
    assertEquals("1.5K", formatChannelViewCount(1_500))
    assertEquals("2.3M", formatChannelViewCount(2_300_000))
  }

  @Test
  fun encryptedChannelCache_storesNoPlaintextAndIsolatesAccounts() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val secretText = "TOP_SECRET_BROADCAST_98472"
    val snap = ChannelChatSnapshot(
      detail = ChannelDetailModel(channelId = "ch_enc", name = "Date hub", memberCount = 2, isJoined = true),
      messages = listOf(
        ChannelMessageModel(
          messageId = "m1",
          channelId = "ch_enc",
          senderUserId = "user_a",
          bodyText = secretText,
          deliveryStatus = "delivered",
          viewCount = 3,
          createdAtMs = 1_735_516_800_000L,
        ),
      ),
      updatedAtMs = 1_735_516_800_000L,
    )

    TelefamChannelCacheVault.save(context, "user_a", "ch_enc", snap)

    val files = TelefamChannelCacheVault.vaultFilesForAccount(context, "user_a")
    assertTrue("Expected encrypted cache file on disk", files.isNotEmpty())
    val diskText = files.joinToString("\n") { it.readBytes().toString(Charsets.UTF_8) }
    assertFalse("Plaintext must never be written to disk", diskText.contains(secretText))

    val loadedA = TelefamChannelCacheVault.load(context, "user_a", "ch_enc")
    assertNotNull(loadedA)
    assertEquals(secretText, loadedA?.messages?.first()?.bodyText)
    assertEquals(3, loadedA?.messages?.first()?.viewCount)

    // Account isolation
    val loadedB = TelefamChannelCacheVault.load(context, "user_b", "ch_enc")
    assertNull(loadedB)
  }

  @Test
  fun joinMuteDefaultDoubleTickAndDeduplicatedViews_workEndToEnd() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val api = FakeChannelChatApi()
    var activeBearer = "Bearer user_a"
    val repo = TelefamChannelChatRepository(
      context = context,
      apiProvider = { api },
      bearerProvider = { activeBearer },
      deviceFingerprintProvider = { "fp_test" },
      currentUserIdProvider = { "user_a" },
    )

    repo.refreshChannel("ch_1")
    assertFalse(repo.state.value.detail.isJoined)
    assertEquals(2, repo.state.value.detail.memberCount)

    // Join transitions to joined state and increments subscriber count
    assertTrue(repo.joinChannel("ch_1"))
    assertTrue(repo.state.value.detail.isJoined)
    assertEquals(3, repo.state.value.detail.memberCount)

    // Mute toggle persists
    assertTrue(repo.toggleMute("ch_1"))
    assertTrue(repo.state.value.detail.isMuted)

    // Sending defaults to double tick (delivered) and 1 view
    assertTrue(repo.sendMessage("ch_1", "text", bodyText = "Welcome everyone!"))
    val sent = repo.state.value.messages.last()
    assertEquals("delivered", sent.deliveryStatus)
    assertEquals(1, sent.viewCount)

    // Duplicate view by same user stays 1; new user bumps to 2
    repo.recordViewsBatch("ch_1", listOf(sent.messageId))
    assertEquals(1, repo.state.value.messages.last().viewCount)

    activeBearer = "Bearer user_b"
    repo.recordViewsBatch("ch_1", listOf(sent.messageId))
    assertEquals(2, repo.state.value.messages.last().viewCount)
  }

  @Test
  fun offlineSendAndMuteQueue_flushIdempotentlyWhenOnline() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val api = FakeChannelChatApi()
    val repo = TelefamChannelChatRepository(
      context = context,
      apiProvider = { api },
      bearerProvider = { "Bearer user_a" },
      deviceFingerprintProvider = { "fp_test" },
      currentUserIdProvider = { "user_a" },
    )

    repo.refreshChannel("ch_q")
    assertTrue(repo.joinChannel("ch_q"))

    // Go offline and queue send + mute
    api.offline = true
    assertFalse(repo.sendMessage("ch_q", "text", bodyText = "Queued hello"))
    assertTrue(repo.toggleMute("ch_q"))
    assertEquals(2, repo.state.value.pendingSyncCount)
    assertEquals("queued", repo.state.value.messages.last().deliveryStatus)

    // Reconnect and flush
    api.offline = false
    repo.flushPendingQueue("ch_q")
    assertEquals(0, repo.state.value.pendingSyncCount)
    assertEquals("delivered", repo.state.value.messages.last().deliveryStatus)
    assertEquals(1, api.sendCalls)
    assertEquals(1, api.muteCalls)
    assertTrue(api.isMuted)
  }
}
