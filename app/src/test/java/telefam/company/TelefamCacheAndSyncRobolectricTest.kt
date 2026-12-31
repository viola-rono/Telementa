package telefam.company

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import retrofit2.Response
import telefam.company.chat.TelefamAccountChatSnapshot
import telefam.company.chat.TelefamPerAccountCacheVault
import telefam.company.data.local.ChatConversationEntity
import telefam.company.data.local.ChatMessageEntity
import telefam.company.data.local.DeviceIdentityStore
import telefam.company.data.local.TelefamDatabase
import telefam.company.data.network.ChatConversationDto
import telefam.company.data.network.ChatMessageDto
import telefam.company.data.network.ChatMessageSingleResponseDto
import telefam.company.data.network.ChatMessagesListResponseDto
import telefam.company.data.network.ChatReceiptRequestDto
import telefam.company.data.network.NetworkQualityMonitor
import telefam.company.data.repository.TelefamChatRepository
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TelefamCacheAndSyncRobolectricTest {

  private lateinit var context: Context
  private lateinit var db: TelefamDatabase
  private lateinit var identityStore: DeviceIdentityStore
  private lateinit var networkMonitor: NetworkQualityMonitor

  @Before
  fun setup() = runBlocking {
    context = ApplicationProvider.getApplicationContext()
    setNetworkOnline(true)
    db = Room.inMemoryDatabaseBuilder(context, TelefamDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    identityStore = DeviceIdentityStore(context)
    identityStore.saveEncryptedSession(
      userId = "user_alice",
      email = "alice@telefam.test",
      accessToken = "acc_alice",
      refreshToken = "ref_alice",
      accessExpiresInSec = 900L,
      refreshExpiresInSec = 2_592_000L,
      profileCompleted = true,
    )
    networkMonitor = NetworkQualityMonitor(context)
    TelefamPerAccountCacheVault.deleteAccountCache(context, "user_alice")
    TelefamPerAccountCacheVault.deleteAccountCache(context, "user_bob")
  }

  @After
  fun tearDown() {
    TelefamPerAccountCacheVault.deleteAccountCache(context, "user_alice")
    TelefamPerAccountCacheVault.deleteAccountCache(context, "user_bob")
    db.close()
  }

  private fun setNetworkOnline(online: Boolean) {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val shadowCm = shadowOf(cm)
    val caps = ShadowNetworkCapabilities.newInstance()
    if (online) {
      shadowOf(caps).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
      shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
      shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
    shadowCm.setNetworkCapabilities(cm.activeNetwork, caps)
  }

  private fun testConversation(
    conversationId: String,
    peerUserId: String,
    peerFullName: String,
    peerUsername: String,
    lastMessagePreviewPlain: String = "",
    updatedAtMs: Long,
  ) = ChatConversationEntity(
    conversationId = conversationId,
    peerUserId = peerUserId,
    peerFullName = peerFullName,
    peerUsername = peerUsername,
    peerAvatarUrl = "",
    lastMessageId = "",
    lastMessageType = "text",
    lastSenderId = "",
    lastMessagePreviewPlain = lastMessagePreviewPlain,
    lastDeliveryStatus = "sent",
    lastMessageAtMs = updatedAtMs,
    unreadCount = 0,
    isArchived = false,
    isMuted = false,
    isDeletedLocally = false,
    isOnline = false,
    lastSeenMs = 0L,
    lastSeenLabel = "",
    canCall = true,
    canScreenshot = true,
    canShareChats = true,
    canCopyMessages = true,
    canDownloadMedia = true,
    showReadReceipts = true,
    showTypingIndicator = true,
    showOnlineIndicator = true,
    isBlocked = false,
    draftText = "",
    updatedAtMs = updatedAtMs,
  )

  private fun testMessage(
    messageId: String,
    conversationId: String,
    senderUserId: String,
    recipientUserId: String,
    messageType: String = "text",
    plainText: String,
    deliveryStatus: String = "sent",
    syncState: String = "synced",
    createdAtMs: Long,
  ) = ChatMessageEntity(
    messageId = messageId,
    conversationId = conversationId,
    senderUserId = senderUserId,
    recipientUserId = recipientUserId,
    clientOpId = "op_$messageId",
    messageType = messageType,
    plainText = plainText,
    mediaUrl = "",
    mediaLocalPath = "",
    mediaId = "",
    voiceDurationMs = 0L,
    viewOnceTtlSec = 0,
    viewOnceOpenedAtMs = 0L,
    viewOnceExpiresAtMs = 0L,
    forwardedFromUserId = "",
    deliveryStatus = deliveryStatus,
    syncState = syncState,
    editedAtMs = 0L,
    isPendingUnsend = false,
    createdAtMs = createdAtMs,
  )

  @Test
  fun `per account vault encrypts plaintext on disk and isolates accounts`() {
    val secretAlice = "ALICE_PRIVATE_TOKEN_994411"
    val secretBob = "BOB_PRIVATE_TOKEN_887722"

    TelefamPerAccountCacheVault.saveSnapshot(
      context,
      "user_alice",
      TelefamAccountChatSnapshot(
        conversations = listOf(
          testConversation(
            conversationId = "conv_a",
            peerUserId = "peer_a",
            peerFullName = "Peer A",
            peerUsername = "peera",
            lastMessagePreviewPlain = secretAlice,
            updatedAtMs = 1000L,
          ),
        ),
        messages = listOf(
          testMessage(
            messageId = "msg_a1",
            conversationId = "conv_a",
            senderUserId = "user_alice",
            recipientUserId = "peer_a",
            messageType = "text",
            plainText = secretAlice,
            syncState = "synced",
            createdAtMs = 1000L,
          ),
        ),
        securityFlags = emptyList(),
        pendingOps = emptyList(),
        deltaCursors = mapOf("conv_a" to 1000L),
      ),
    )

    TelefamPerAccountCacheVault.saveSnapshot(
      context,
      "user_bob",
      TelefamAccountChatSnapshot(
        conversations = listOf(
          testConversation(
            conversationId = "conv_b",
            peerUserId = "peer_b",
            peerFullName = "Peer B",
            peerUsername = "peerb",
            lastMessagePreviewPlain = secretBob,
            updatedAtMs = 2000L,
          ),
        ),
        messages = emptyList(),
        securityFlags = emptyList(),
        pendingOps = emptyList(),
        deltaCursors = mapOf("conv_b" to 2000L),
      ),
    )

    val vaultDir = File(context.noBackupFilesDir, "telefam_chat_vault")
    val encFiles = vaultDir.listFiles { f -> f.extension == "enc" }.orEmpty()
    assertEquals(2, encFiles.size)
    encFiles.forEach { file ->
      val rawText = file.readBytes().toString(Charsets.ISO_8859_1)
      assertFalse("Plaintext leaked into ${file.name}", rawText.contains(secretAlice))
      assertFalse("Plaintext leaked into ${file.name}", rawText.contains(secretBob))
    }

    val aliceLoaded = TelefamPerAccountCacheVault.loadSnapshot(context, "user_alice")
    val bobLoaded = TelefamPerAccountCacheVault.loadSnapshot(context, "user_bob")
    assertNotNull(aliceLoaded)
    assertNotNull(bobLoaded)
    assertEquals(listOf("conv_a"), aliceLoaded!!.conversations.map { it.conversationId })
    assertEquals(secretAlice, aliceLoaded.messages.single().plainText)
    assertEquals(listOf("conv_b"), bobLoaded!!.conversations.map { it.conversationId })
    assertTrue(bobLoaded.messages.isEmpty())
  }

  @Test
  fun `sign out preserves vault cache while explicit account delete removes it`() = runBlocking {
    val dao = db.telefamDao()
    dao.upsertConversations(
      listOf(
        testConversation(
          conversationId = "conv_keep",
          peerUserId = "peer_keep",
          peerFullName = "Keep Me",
          peerUsername = "keepme",
          updatedAtMs = 5000L,
        ),
      ),
    )
    dao.upsertChatMessages(
      listOf(
        testMessage(
          messageId = "msg_keep",
          conversationId = "conv_keep",
          senderUserId = "user_alice",
          recipientUserId = "peer_keep",
          messageType = "text",
          plainText = "Persistent encrypted draft",
          syncState = "synced",
          createdAtMs = 5000L,
        ),
      ),
    )

    val repo = TelefamChatRepository(
      appContext = context,
      dao = dao,
      identityStore = identityStore,
      networkMonitor = networkMonitor,
      apiService = null,
      baseHttpUrl = "http://localhost:8080",
      deviceFingerprintProvider = { "fp_test" },
    )

    repo.resetAllStateOnSignOut(preserveVaultCache = true)
    assertTrue(TelefamPerAccountCacheVault.hasAccountSnapshot(context, "user_alice"))

    db.clearAllTables()
    assertTrue(dao.getAllChatMessages().isEmpty())

    repo.restoreAccountVaultSnapshotIfNeeded("user_alice")
    val restored = dao.getAllChatMessages()
    assertEquals(1, restored.size)
    assertEquals("Persistent encrypted draft", restored.first().plainText)

    repo.deleteLocalAccountCache("user_alice")
    assertFalse(TelefamPerAccountCacheVault.hasAccountSnapshot(context, "user_alice"))
    assertNull(TelefamPerAccountCacheVault.loadSnapshot(context, "user_alice"))
  }

  @Test
  fun `delta sync preserves older synced messages and queues then flushes failed receipts`() = runBlocking {
    val dao = db.telefamDao()
    dao.upsertConversations(
      listOf(
        testConversation(
          conversationId = "conv_delta",
          peerUserId = "peer_bob",
          peerFullName = "Bob",
          peerUsername = "bob",
          updatedAtMs = 1000L,
        ),
      ),
    )
    dao.upsertChatMessages(
      listOf(
        testMessage(
          messageId = "msg_old",
          conversationId = "conv_delta",
          senderUserId = "peer_bob",
          recipientUserId = "user_alice",
          messageType = "text",
          plainText = "Older synced message",
          deliveryStatus = "seen",
          syncState = "synced",
          createdAtMs = 1000L,
        ),
      ),
    )

    var lastSinceMs: Long? = null
    var failReceipt = true
    val flushedReceipts = mutableListOf<Pair<String, String>>()

    val stubApi = object : AbstractTestChatApiStub() {
      override suspend fun listChatMessages(
        bearer: String,
        deviceFingerprint: String,
        conversationId: String,
        sinceMs: Long?,
      ): Response<ChatMessagesListResponseDto> {
        lastSinceMs = sinceMs
        return Response.success(
          ChatMessagesListResponseDto(
            success = true,
            conversation = ChatConversationDto(
              conversationId = "conv_delta",
              peerUserId = "peer_bob",
              peerFullName = "Bob",
              peerUsername = "bob",
            ),
            messages = listOf(
              ChatMessageDto(
                messageId = "msg_new",
                conversationId = "conv_delta",
                senderUserId = "peer_bob",
                recipientUserId = "user_alice",
                messageType = "text",
                ciphertextB64 = "",
                deliveryStatus = "sent",
                createdAtMs = 5000L,
              ),
            ),
            isDelta = true,
            serverEpochMs = 5050L,
          ),
        )
      }

      override suspend fun sendChatReceipt(
        bearer: String,
        deviceFingerprint: String,
        messageId: String,
        body: ChatReceiptRequestDto,
      ): Response<ChatMessageSingleResponseDto> {
        return if (failReceipt) {
          Response.error(
            503,
            "{\"error\":\"offline\"}".toResponseBody("application/json".toMediaType()),
          )
        } else {
          flushedReceipts.add(messageId to body.status)
          Response.success(ChatMessageSingleResponseDto(success = true))
        }
      }
    }

    val repo = TelefamChatRepository(
      appContext = context,
      dao = dao,
      identityStore = identityStore,
      networkMonitor = networkMonitor,
      apiService = stubApi,
      baseHttpUrl = "http://localhost:8080",
      deviceFingerprintProvider = { "fp_test" },
    )

    repo.loadConversationMessages("conv_delta")

    assertEquals(1000L, lastSinceMs)
    val msgsAfterDelta = dao.observeMessagesForConversation("conv_delta").first()
    val ids = msgsAfterDelta.map { it.messageId }.toSet()
    assertTrue("Older synced message must be preserved during delta sync", ids.contains("msg_old"))
    assertTrue("New delta message must be inserted", ids.contains("msg_new"))

    val queuedReceipts = dao.getAllPendingChatOps().filter { it.opKind == "receipt" }
    assertTrue("Failed receipt should be queued for background retry", queuedReceipts.isNotEmpty())

    dao.upsertChatOps(queuedReceipts.map { it.copy(nextRetryAtMs = 0L) })
    failReceipt = false
    repo.flushPendingChatOps()

    assertTrue("Queued receipt should flush once server recovers", flushedReceipts.any { it.first == "msg_new" })
    assertTrue(
      "Flushed receipt op should be removed from pending queue",
      dao.getAllPendingChatOps().none { it.opKind == "receipt" && it.targetMessageId == "msg_new" },
    )
  }
}
