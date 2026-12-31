package telefam.company

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Response
import telefam.company.data.local.DeviceIdentityStore
import telefam.company.data.local.TelefamDatabase
import telefam.company.data.network.ChannelDto
import telefam.company.data.network.ChannelUsernameCheckResponseDto
import telefam.company.data.network.CreateChannelRequestDto
import telefam.company.data.network.CreateChannelResponseDto
import telefam.company.data.repository.CreateChannelOutcome
import telefam.company.data.repository.TelefamRepository
import telefam.company.data.repository.normalizeChannelUsername
import telefam.company.data.repository.validateChannelUsernameFormat

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TelefamCreateChannelRobolectricTest {

  private lateinit var context: Context
  private lateinit var db: TelefamDatabase
  private lateinit var identityStore: DeviceIdentityStore

  @Before
  fun setup() = runBlocking {
    context = ApplicationProvider.getApplicationContext()
    db = Room.inMemoryDatabaseBuilder(context, TelefamDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    identityStore = DeviceIdentityStore(context)
    identityStore.saveEncryptedSession(
      userId = "u_creator",
      email = "creator@telefam.test",
      accessToken = "tok_creator",
      refreshToken = "ref_creator",
      accessExpiresInSec = 900L,
      refreshExpiresInSec = 2_592_000L,
      profileCompleted = true,
    )
  }

  @After
  fun tearDown() {
    db.close()
  }

  @Test
  fun `username normalization and format validation enforce channel rules`() {
    assertEquals("telefam_updates", normalizeChannelUsername("  @Telefam_Updates "))
    assertNull(validateChannelUsernameFormat("telefam_updates"))
    assertEquals("reserved", validateChannelUsernameFormat("telefam"))
    assertEquals("reserved", validateChannelUsernameFormat("admin"))
    assertEquals("invalid_format", validateChannelUsernameFormat("abc"))
    assertEquals("invalid_format", validateChannelUsernameFormat("1abcde"))
    assertEquals("invalid_format", validateChannelUsernameFormat("bad__name"))
    assertEquals("invalid_format", validateChannelUsernameFormat("trailing_"))
  }

  @Test
  fun `createChannel enforces private invite link and surfaces 409 username conflict`() = runBlocking {
    var conflictMode = false
    var capturedRequest: CreateChannelRequestDto? = null

    val stubApi = object : AbstractTestChatApiStub() {
      override suspend fun checkChannelUsername(
        bearer: String,
        deviceFingerprint: String,
        username: String,
      ): Response<ChannelUsernameCheckResponseDto> = Response.success(
        ChannelUsernameCheckResponseDto(
          success = true,
          username = username,
          available = username != "taken_handle",
          reason = if (username == "taken_handle") "taken" else "",
        ),
      )

      override suspend fun createChannel(
        bearer: String,
        deviceFingerprint: String,
        request: CreateChannelRequestDto,
      ): Response<CreateChannelResponseDto> {
        capturedRequest = request
        return if (conflictMode) {
          Response.error(
            409,
            "{\"error\":\"taken\"}".toResponseBody("application/json".toMediaType()),
          )
        } else {
          Response.success(
            CreateChannelResponseDto(
              success = true,
              channel = ChannelDto(
                channelId = "ch_test_1",
                name = request.name,
                username = request.username,
                handleUrl = "t.me/${request.username}",
                description = request.description,
                visibility = request.visibility,
                inviteEnabled = request.inviteEnabled,
                inviteLink = if (request.inviteEnabled) "t.me/+abc123secret" else "",
              ),
            ),
          )
        }
      }
    }

    val repo = TelefamRepository(
      appContext = context,
      dao = db.telefamDao(),
      identityStore = identityStore,
      networkMonitor = telefam.company.data.network.NetworkQualityMonitor(context),
      apiService = stubApi,
    )

    val takenCheck = repo.checkChannelUsername("@taken_handle")
    assertFalse(takenCheck.available)
    assertEquals("taken", takenCheck.reason)

    val okOutcome = repo.createChannel(
      clientOpId = "op_1",
      name = "Telefam Updates",
      rawUsername = "@My_Updates",
      description = "Official updates",
      visibility = "private",
      inviteEnabled = false,
      croppedSourceBitmap = null,
      cropCenterX = 0.5f,
      cropCenterY = 0.5f,
      cropZoomScale = 1.1f,
    )
    assertTrue(okOutcome is CreateChannelOutcome.Success)
    assertTrue(capturedRequest?.inviteEnabled == true)
    val summary = (okOutcome as CreateChannelOutcome.Success).summary
    assertEquals("t.me/my_updates", summary.handleUrl)
    assertEquals("t.me/+abc123secret", summary.inviteLink)

    conflictMode = true
    val conflictOutcome = repo.createChannel(
      clientOpId = "op_2",
      name = "Copy",
      rawUsername = "my_updates",
      description = "",
      visibility = "public",
      inviteEnabled = false,
      croppedSourceBitmap = null,
      cropCenterX = 0.5f,
      cropCenterY = 0.5f,
      cropZoomScale = 1.1f,
    )
    assertTrue(conflictOutcome is CreateChannelOutcome.Error)
    assertEquals("taken", (conflictOutcome as CreateChannelOutcome.Error).usernameReason)
  }
}
