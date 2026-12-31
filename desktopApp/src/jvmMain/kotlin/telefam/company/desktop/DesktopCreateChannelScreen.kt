package telefam.company.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

data class DesktopChannelUsernameCheck(
  val username: String,
  val available: Boolean,
  val reason: String = "",
)

data class DesktopCreatedChannel(
  val channelId: String,
  val name: String,
  val username: String,
  val handleUrl: String,
  val description: String,
  val visibility: String,
  val inviteEnabled: Boolean,
  val inviteLink: String,
  val memberCount: Int,
)

private val DesktopChannelUsernameRegex = Regex("^[a-z][a-z0-9_]{4,31}$")
private val DesktopReservedChannelUsernames = setOf(
  "admin", "administrator", "support", "telefam", "official", "security",
  "settings", "notifications", "explore", "discover", "channels", "channel",
  "chats", "login", "signup", "profile", "stars", "billing", "payments",
  "system", "helpdesk", "moderator", "verified", "privacy", "terms",
)

fun normalizeDesktopChannelUsername(raw: String): String =
  raw.trim().removePrefix("@").lowercase()

fun validateDesktopChannelUsername(normalized: String): String? {
  if (!DesktopChannelUsernameRegex.matches(normalized) || normalized.contains("__") || normalized.endsWith("_")) {
    return "invalid_format"
  }
  if (DesktopReservedChannelUsernames.contains(normalized)) return "reserved"
  return null
}

private val DesktopChannelCrimson = Color(0xFFE5092B)
private val DesktopChannelGreen = Color(0xFF22C55E)

private enum class DesktopUsernameStatus {
  IDLE, CHECKING, AVAILABLE, INVALID, RESERVED, TAKEN, OFFLINE
}

@Composable
fun DesktopCreateChannelScreen(
  apiClient: DesktopApiClient,
  onBack: () -> Unit,
  onToast: (String) -> Unit,
) {
  val scope = rememberCoroutineScope()
  val clipboard = LocalClipboardManager.current
  val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

  val canvasBg = if (isDark) Color(0xFF000000) else Color(0xFFF6F7F9)
  val cardBg = if (isDark) Color(0xFF141414) else Color.White
  val cardBorder = if (isDark) Color(0xFF222226) else Color(0xFFE5E7EB)
  val primaryText = if (isDark) Color.White else Color(0xFF111318)
  val secondaryText = if (isDark) Color(0xFF9EA4B0) else Color(0xFF5F6673)
  val backBtnBg = if (isDark) Color(0xFF1B1B1E) else Color(0xFFEAECEF)
  val placeholderText = if (isDark) Color(0xFF6B707A) else Color(0xFF9AA1AC)
  val radioIdleBorder = if (isDark) Color(0xFFD0D4DC) else Color(0xFF7B8290)

  var channelName by remember { mutableStateOf("") }
  var usernameInput by remember { mutableStateOf("") }
  var description by remember { mutableStateOf("") }
  var channelType by remember { mutableStateOf("public") }
  var inviteLinkEnabled by remember { mutableStateOf(false) }

  var pendingRawFile by remember { mutableStateOf<File?>(null) }
  var croppedBytes by remember { mutableStateOf<ByteArray?>(null) }
  var cropCenterX by remember { mutableFloatStateOf(0.5f) }
  var cropCenterY by remember { mutableFloatStateOf(0.5f) }
  var cropScale by remember { mutableFloatStateOf(1.1f) }
  var previewBitmap by remember { mutableStateOf<ImageBitmap?>(null) }

  var usernameStatus by remember { mutableStateOf(DesktopUsernameStatus.IDLE) }
  var isSubmitting by remember { mutableStateOf(false) }
  var errorText by remember { mutableStateOf<String?>(null) }
  var clientOpId by remember { mutableStateOf("ch_${UUID.randomUUID()}") }
  var createdSummary by remember { mutableStateOf<DesktopCreatedChannel?>(null) }

  val normalizedUsername = normalizeDesktopChannelUsername(usernameInput)
  LaunchedEffect(normalizedUsername) {
    if (normalizedUsername.isEmpty()) {
      usernameStatus = DesktopUsernameStatus.IDLE
      return@LaunchedEffect
    }
    when (validateDesktopChannelUsername(normalizedUsername)) {
      "reserved" -> {
        usernameStatus = DesktopUsernameStatus.RESERVED
        return@LaunchedEffect
      }
      "invalid_format" -> {
        usernameStatus = DesktopUsernameStatus.INVALID
        return@LaunchedEffect
      }
    }
    usernameStatus = DesktopUsernameStatus.CHECKING
    delay(350L)
    val res = withContext(Dispatchers.IO) { apiClient.checkChannelUsername(normalizedUsername) }
    if (res.username == normalizeDesktopChannelUsername(usernameInput)) {
      usernameStatus = when {
        res.available -> DesktopUsernameStatus.AVAILABLE
        res.reason == "reserved" -> DesktopUsernameStatus.RESERVED
        res.reason == "taken" -> DesktopUsernameStatus.TAKEN
        res.reason == "invalid_format" -> DesktopUsernameStatus.INVALID
        else -> DesktopUsernameStatus.OFFLINE
      }
    }
  }

  val privateInviteLocked = channelType == "private"
  val canSubmit = !isSubmitting &&
    channelName.trim().isNotEmpty() &&
    usernameStatus == DesktopUsernameStatus.AVAILABLE

  fun openImageChooser() {
    val chooser = JFileChooser().apply {
      dialogTitle = "Select Channel Photo"
      fileFilter = FileNameExtensionFilter("Images", "jpg", "jpeg", "png", "webp")
    }
    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
      pendingRawFile = chooser.selectedFile
    }
  }

  pendingRawFile?.let { file ->
    DesktopAvatarCropDialog(
      imageFile = file,
      onCancel = { pendingRawFile = null },
      onConfirm = { bytes, bmp, cx, cy, scale ->
        croppedBytes = bytes
        previewBitmap = bmp
        cropCenterX = cx
        cropCenterY = cy
        cropScale = scale
        pendingRawFile = null
      },
    )
  }

  Box(modifier = Modifier.fillMaxSize().background(canvasBg)) {
    Column(
      modifier = Modifier.fillMaxSize(),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      // Header
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .widthIn(max = 580.dp)
          .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(
          onClick = onBack,
          modifier = Modifier.size(44.dp).clip(CircleShape).background(backBtnBg),
        ) {
          DesktopChBackIcon(primaryText, 20.dp)
        }
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
          Text(
            text = "Create Channel",
            color = primaryText,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
          )
        }
        Spacer(modifier = Modifier.width(44.dp))
      }

      Column(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth()
          .widthIn(max = 580.dp)
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 18.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        // Avatar circle + Upload Photo pill
        Box(
          modifier = Modifier
            .size(124.dp)
            .clip(CircleShape)
            .background(if (isDark) Color(0xFF0A0A0B) else Color.White)
            .border(2.5.dp, DesktopChannelCrimson, CircleShape)
            .clickable { openImageChooser() },
          contentAlignment = Alignment.Center,
        ) {
          val bmp = previewBitmap
          if (bmp != null) {
            Image(
              bitmap = bmp,
              contentDescription = "Channel photo",
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
          } else {
            DesktopChCameraPlusIcon(primaryText, 46.dp)
          }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Button(
            onClick = { openImageChooser() },
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
              containerColor = DesktopChannelCrimson,
              contentColor = Color.White,
            ),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp),
          ) {
            Text(
              text = if (previewBitmap == null) "Upload Photo" else "Change Photo",
              fontSize = 14.sp,
              fontWeight = FontWeight.SemiBold,
            )
          }
          if (previewBitmap != null) {
            TextButton(onClick = { previewBitmap = null; croppedBytes = null }) {
              Text("Remove Photo", color = secondaryText, fontSize = 13.sp)
            }
          }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Channel Name
        DesktopChannelCard(cardBg, cardBorder) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            DesktopChTagIcon(DesktopChannelCrimson, 24.dp)
            Column(modifier = Modifier.weight(1f)) {
              Text("Channel Name", color = primaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
              Spacer(modifier = Modifier.height(6.dp))
              BasicTextField(
                value = channelName,
                onValueChange = { if (it.length <= 80) channelName = it },
                singleLine = true,
                textStyle = TextStyle(color = primaryText, fontSize = 16.sp),
                cursorBrush = SolidColor(DesktopChannelCrimson),
                decorationBox = { inner ->
                  Box(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                    if (channelName.isEmpty()) Text("Telefam Updates", color = placeholderText, fontSize = 16.sp)
                    inner()
                  }
                },
                modifier = Modifier.fillMaxWidth(),
              )
              Box(modifier = Modifier.fillMaxWidth().height(1.5.dp).background(DesktopChannelCrimson))
            }
          }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Username
        DesktopChannelCard(cardBg, cardBorder) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            DesktopChAtIcon(DesktopChannelCrimson, 24.dp)
            Column(modifier = Modifier.weight(1f)) {
              Text("Username", color = primaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
              Spacer(modifier = Modifier.height(6.dp))
              Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                  value = usernameInput,
                  onValueChange = { raw ->
                    usernameInput = raw.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }.take(32)
                    errorText = null
                  },
                  singleLine = true,
                  textStyle = TextStyle(color = primaryText, fontSize = 16.sp),
                  cursorBrush = SolidColor(DesktopChannelCrimson),
                  decorationBox = { inner ->
                    Box(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                      if (usernameInput.isEmpty()) Text("telefam_updates", color = placeholderText, fontSize = 16.sp)
                      inner()
                    }
                  },
                  modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                when (usernameStatus) {
                  DesktopUsernameStatus.CHECKING -> CircularProgressIndicator(strokeWidth = 2.dp, color = DesktopChannelCrimson, modifier = Modifier.size(18.dp))
                  DesktopUsernameStatus.AVAILABLE -> Box(
                    modifier = Modifier.size(22.dp).clip(CircleShape).background(DesktopChannelGreen),
                    contentAlignment = Alignment.Center,
                  ) { DesktopChCheckIcon(Color.White, 13.dp) }
                  DesktopUsernameStatus.INVALID, DesktopUsernameStatus.RESERVED, DesktopUsernameStatus.TAKEN -> Box(
                    modifier = Modifier.size(22.dp).clip(CircleShape).background(DesktopChannelCrimson),
                    contentAlignment = Alignment.Center,
                  ) { DesktopChCloseIcon(Color.White, 12.dp) }
                  else -> Spacer(modifier = Modifier.width(22.dp))
                }
              }
              Box(modifier = Modifier.fillMaxWidth().height(1.5.dp).background(DesktopChannelCrimson))
              Spacer(modifier = Modifier.height(6.dp))
              val helper = when (usernameStatus) {
                DesktopUsernameStatus.INVALID -> "Use 5–32 lowercase letters, numbers, or underscores."
                DesktopUsernameStatus.RESERVED -> "This username is reserved."
                DesktopUsernameStatus.TAKEN -> "Username is already taken."
                else -> "t.me/${normalizedUsername.ifEmpty { "username" }}"
              }
              val helperColor = if (
                usernameStatus == DesktopUsernameStatus.INVALID ||
                usernameStatus == DesktopUsernameStatus.RESERVED ||
                usernameStatus == DesktopUsernameStatus.TAKEN
              ) DesktopChannelCrimson else secondaryText
              Text(helper, color = helperColor, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
          }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Channel Description
        DesktopChannelCard(cardBg, cardBorder) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            Box(modifier = Modifier.padding(top = 2.dp)) { DesktopChAlignLeftIcon(DesktopChannelCrimson, 24.dp) }
            Column(modifier = Modifier.weight(1f)) {
              Text("Channel Description", color = primaryText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
              Spacer(modifier = Modifier.height(8.dp))
              BasicTextField(
                value = description,
                onValueChange = { if (it.length <= 255) description = it },
                minLines = 2,
                maxLines = 5,
                textStyle = TextStyle(color = primaryText, fontSize = 15.sp, lineHeight = 21.sp),
                cursorBrush = SolidColor(DesktopChannelCrimson),
                decorationBox = { inner ->
                  Box(modifier = Modifier.fillMaxWidth()) {
                    if (description.isEmpty()) Text("Tell people about your channel…", color = placeholderText, fontSize = 15.sp)
                    inner()
                  }
                },
                modifier = Modifier.fillMaxWidth(),
              )
              Spacer(modifier = Modifier.height(6.dp))
              Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                Text("${description.length}/255", color = secondaryText, fontSize = 12.5.sp)
              }
            }
          }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Channel Type
        DesktopChannelCard(cardBg, cardBorder) {
          Column(modifier = Modifier.fillMaxWidth()) {
            Text("Channel Type", color = primaryText, fontSize = 16.5.sp, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(12.dp))
            DesktopChannelRadioRow(
              title = "Public Channel",
              subtitle = "Anyone can find and join your channel.",
              selected = channelType == "public",
              primaryText = primaryText,
              secondaryText = secondaryText,
              idleBorder = radioIdleBorder,
              onClick = { channelType = "public" },
            )
            Spacer(modifier = Modifier.height(12.dp))
            DesktopChannelRadioRow(
              title = "Private Channel",
              subtitle = "Only people with an invite link can join.",
              selected = channelType == "private",
              primaryText = primaryText,
              secondaryText = secondaryText,
              idleBorder = radioIdleBorder,
              onClick = {
                channelType = "private"
                inviteLinkEnabled = true
              },
            )
          }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Invite Link
        DesktopChannelCard(cardBg, cardBorder) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            DesktopChLinkIcon(DesktopChannelCrimson, 24.dp)
            Column(modifier = Modifier.weight(1f)) {
              Text("Invite Link", color = primaryText, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
              Spacer(modifier = Modifier.height(2.dp))
              Text("Create an invite link for your channel.", color = secondaryText, fontSize = 12.5.sp)
            }
            Switch(
              checked = inviteLinkEnabled || privateInviteLocked,
              enabled = !privateInviteLocked,
              onCheckedChange = { if (!privateInviteLocked) inviteLinkEnabled = it },
              colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = DesktopChannelCrimson,
                disabledCheckedThumbColor = Color.White.copy(alpha = 0.9f),
                disabledCheckedTrackColor = DesktopChannelCrimson.copy(alpha = 0.65f),
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = if (isDark) Color(0xFF34343A) else Color(0xFFD0D5DD),
                uncheckedBorderColor = Color.Transparent,
              ),
            )
          }
        }

        if (!errorText.isNullOrBlank()) {
          Spacer(modifier = Modifier.height(10.dp))
          Text(errorText.orEmpty(), color = DesktopChannelCrimson, fontSize = 13.sp, modifier = Modifier.fillMaxWidth())
        }

        Spacer(modifier = Modifier.height(18.dp))
      }

      // Bottom CTA
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .widthIn(max = 580.dp)
          .padding(horizontal = 18.dp, vertical = 14.dp),
      ) {
        Button(
          onClick = {
            if (!canSubmit) return@Button
            isSubmitting = true
            errorText = null
            scope.launch {
              var mediaId = ""
              val rawImg = croppedBytes
              if (rawImg != null) {
                val up = withContext(Dispatchers.IO) {
                  apiClient.uploadAvatar(rawImg, cropCenterX, cropCenterY, cropScale)
                }
                when (up) {
                  is DesktopApiOutcome.Ok -> mediaId = up.data.mediaId
                  is DesktopApiOutcome.Fail -> {
                    isSubmitting = false
                    errorText = "Photo upload failed. Try again or remove the photo."
                    return@launch
                  }
                }
              }
              val createRes = withContext(Dispatchers.IO) {
                apiClient.createChannel(
                  clientOpId = clientOpId,
                  name = channelName,
                  rawUsername = usernameInput,
                  description = description,
                  avatarMediaId = mediaId,
                  visibility = channelType,
                  inviteEnabled = inviteLinkEnabled || privateInviteLocked,
                )
              }
              isSubmitting = false
              when (createRes) {
                is DesktopApiOutcome.Ok -> {
                  createdSummary = createRes.data
                  clientOpId = "ch_${UUID.randomUUID()}"
                }
                is DesktopApiOutcome.Fail -> {
                  errorText = createRes.message
                  if (createRes.statusCode == 409) usernameStatus = DesktopUsernameStatus.TAKEN
                }
              }
            }
          },
          enabled = canSubmit,
          shape = RoundedCornerShape(18.dp),
          colors = ButtonDefaults.buttonColors(
            containerColor = DesktopChannelCrimson,
            contentColor = Color.White,
            disabledContainerColor = DesktopChannelCrimson.copy(alpha = 0.42f),
            disabledContentColor = Color.White.copy(alpha = 0.72f),
          ),
          modifier = Modifier.fillMaxWidth().height(52.dp),
        ) {
          if (isSubmitting) {
            CircularProgressIndicator(strokeWidth = 2.dp, color = Color.White, modifier = Modifier.size(20.dp))
          } else {
            Text("Create Channel", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
          }
        }
      }
    }
  }

  createdSummary?.let { summary ->
    Dialog(onDismissRequest = { createdSummary = null; onBack() }) {
      Surface(
        shape = RoundedCornerShape(22.dp),
        color = cardBg,
        modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth().border(1.dp, cardBorder, RoundedCornerShape(22.dp)),
      ) {
        Column(
          modifier = Modifier.padding(22.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Box(
            modifier = Modifier
              .size(72.dp)
              .clip(CircleShape)
              .border(2.dp, DesktopChannelGreen, CircleShape)
              .background(DesktopChannelGreen.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
          ) {
            val bmp = previewBitmap
            if (bmp != null) {
              Image(bmp, contentDescription = "Channel photo", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
              DesktopChCheckIcon(DesktopChannelGreen, 32.dp)
            }
          }
          Spacer(modifier = Modifier.height(14.dp))
          Text("Channel Created", color = primaryText, fontSize = 19.sp, fontWeight = FontWeight.Bold)
          Spacer(modifier = Modifier.height(4.dp))
          Text(summary.name, color = primaryText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
          Spacer(modifier = Modifier.height(6.dp))
          Surface(shape = CircleShape, color = DesktopChannelCrimson.copy(alpha = 0.14f)) {
            Text(
              text = if (summary.visibility == "private") "Private Channel" else "Public Channel",
              color = DesktopChannelCrimson,
              fontSize = 12.sp,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            )
          }
          Spacer(modifier = Modifier.height(14.dp))
          DesktopSummaryLinkRow(summary.handleUrl, cardBorder, primaryText) {
            clipboard.setText(AnnotatedString("https://${summary.handleUrl}"))
            onToast("Copied")
          }
          if (summary.inviteLink.isNotBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            DesktopSummaryLinkRow(summary.inviteLink, cardBorder, primaryText) {
              clipboard.setText(AnnotatedString("https://${summary.inviteLink}"))
              onToast("Copied")
            }
          }
          Spacer(modifier = Modifier.height(18.dp))
          Button(
            onClick = { createdSummary = null; onBack() },
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = DesktopChannelCrimson, contentColor = Color.White),
            modifier = Modifier.fillMaxWidth().height(46.dp),
          ) {
            Text("Done", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
          }
        }
      }
    }
  }
}

@Composable
private fun DesktopChannelCard(bg: Color, border: Color, content: @Composable () -> Unit) {
  Surface(
    shape = RoundedCornerShape(16.dp),
    color = bg,
    modifier = Modifier.fillMaxWidth().border(1.dp, border, RoundedCornerShape(16.dp)),
  ) {
    Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) { content() }
  }
}

@Composable
private fun DesktopChannelRadioRow(
  title: String,
  subtitle: String,
  selected: Boolean,
  primaryText: Color,
  secondaryText: Color,
  idleBorder: Color,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Box(
      modifier = Modifier.size(24.dp).clip(CircleShape).border(2.2.dp, if (selected) DesktopChannelCrimson else idleBorder, CircleShape),
      contentAlignment = Alignment.Center,
    ) {
      if (selected) Box(modifier = Modifier.size(12.dp).clip(CircleShape).background(DesktopChannelCrimson))
    }
    Column(modifier = Modifier.weight(1f)) {
      Text(title, color = primaryText, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
      Spacer(modifier = Modifier.height(2.dp))
      Text(subtitle, color = secondaryText, fontSize = 12.5.sp)
    }
  }
}

@Composable
private fun DesktopSummaryLinkRow(label: String, border: Color, primaryText: Color, onCopy: () -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, border, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(label, color = primaryText, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    TextButton(onClick = onCopy) {
      Text("Copy Link", color = DesktopChannelCrimson, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
  }
}

@Composable
private fun DesktopChBackIcon(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.minDimension
    val sw = s * 0.1f
    drawLine(color, Offset(s * 0.78f, s * 0.5f), Offset(s * 0.22f, s * 0.5f), strokeWidth = sw, cap = StrokeCap.Round)
    val p = Path().apply { moveTo(s * 0.46f, s * 0.26f); lineTo(s * 0.22f, s * 0.5f); lineTo(s * 0.46f, s * 0.74f) }
    drawPath(p, color, style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
  }
}

@Composable
private fun DesktopChCameraPlusIcon(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val w = this.size.width; val h = this.size.height
    val p = Path().apply {
      moveTo(w * 0.14f, h * 0.30f); lineTo(w * 0.31f, h * 0.30f); lineTo(w * 0.38f, h * 0.18f)
      lineTo(w * 0.62f, h * 0.18f); lineTo(w * 0.69f, h * 0.30f); lineTo(w * 0.86f, h * 0.30f)
      lineTo(w * 0.86f, h * 0.76f); lineTo(w * 0.14f, h * 0.76f); close()
    }
    drawPath(p, color, style = Stroke(width = w * 0.06f, join = StrokeJoin.Round))
    drawCircle(color, radius = w * 0.14f, center = Offset(w * 0.5f, h * 0.53f), style = Stroke(width = w * 0.06f))
    val sw = w * 0.065f
    drawLine(color, Offset(w * 0.80f, h * 0.69f), Offset(w * 0.80f, h * 0.87f), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(w * 0.71f, h * 0.78f), Offset(w * 0.89f, h * 0.78f), strokeWidth = sw, cap = StrokeCap.Round)
  }
}

@Composable
private fun DesktopChTagIcon(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.minDimension
    val p = Path().apply {
      moveTo(s * 0.16f, s * 0.16f); lineTo(s * 0.50f, s * 0.16f); lineTo(s * 0.86f, s * 0.52f)
      lineTo(s * 0.52f, s * 0.86f); lineTo(s * 0.16f, s * 0.50f); close()
    }
    drawPath(p, color, style = Stroke(width = s * 0.095f, join = StrokeJoin.Round))
    drawCircle(color, radius = s * 0.055f, center = Offset(s * 0.34f, s * 0.34f))
  }
}

@Composable
private fun DesktopChAtIcon(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.minDimension; val sw = s * 0.095f
    drawCircle(color, radius = s * 0.17f, center = Offset(s * 0.5f, s * 0.5f), style = Stroke(width = sw))
    drawArc(color, 40f, 290f, false, Offset(s * 0.14f, s * 0.14f), Size(s * 0.72f, s * 0.72f), style = Stroke(width = sw, cap = StrokeCap.Round))
    drawLine(color, Offset(s * 0.67f, s * 0.34f), Offset(s * 0.67f, s * 0.62f), strokeWidth = sw, cap = StrokeCap.Round)
  }
}

@Composable
private fun DesktopChAlignLeftIcon(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.minDimension; val sw = s * 0.105f
    drawLine(color, Offset(s * 0.12f, s * 0.24f), Offset(s * 0.88f, s * 0.24f), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(s * 0.12f, s * 0.50f), Offset(s * 0.88f, s * 0.50f), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(s * 0.12f, s * 0.76f), Offset(s * 0.58f, s * 0.76f), strokeWidth = sw, cap = StrokeCap.Round)
  }
}

@Composable
private fun DesktopChLinkIcon(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.minDimension; val sw = s * 0.10f
    drawRoundRect(color, Offset(s * 0.10f, s * 0.38f), Size(s * 0.44f, s * 0.24f), CornerRadius(s * 0.12f, s * 0.12f), style = Stroke(width = sw))
    drawRoundRect(color, Offset(s * 0.46f, s * 0.38f), Size(s * 0.44f, s * 0.24f), CornerRadius(s * 0.12f, s * 0.12f), style = Stroke(width = sw))
  }
}

@Composable
private fun DesktopChCheckIcon(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.minDimension
    val p = Path().apply { moveTo(s * 0.20f, s * 0.52f); lineTo(s * 0.42f, s * 0.74f); lineTo(s * 0.82f, s * 0.30f) }
    drawPath(p, color, style = Stroke(width = s * 0.14f, cap = StrokeCap.Round, join = StrokeJoin.Round))
  }
}

@Composable
private fun DesktopChCloseIcon(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.minDimension; val sw = s * 0.14f
    drawLine(color, Offset(s * 0.26f, s * 0.26f), Offset(s * 0.74f, s * 0.74f), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(s * 0.74f, s * 0.26f), Offset(s * 0.26f, s * 0.74f), strokeWidth = sw, cap = StrokeCap.Round)
  }
}
