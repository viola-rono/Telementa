package telefam.company.ui.screens

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.telefam.company.app.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import telefam.company.data.repository.ChannelUsernameCheckResult
import telefam.company.data.repository.CreateChannelOutcome
import telefam.company.data.repository.CreatedChannelSummary
import telefam.company.data.repository.normalizeChannelUsername
import telefam.company.data.repository.validateChannelUsernameFormat
import telefam.company.media.MediaUploadProcessor
import telefam.company.ui.components.TelefamPhotoCropperDialog
import telefam.company.ui.theme.LocalTelefamDarkTheme
import telefam.company.ui.theme.TelefamPureWhite
import java.util.UUID

private val ChannelCrimson = Color(0xFFE5092B)
private val ChannelSuccessGreen = Color(0xFF22C55E)

private enum class UsernameAvailabilityState {
  IDLE,
  CHECKING,
  AVAILABLE,
  INVALID,
  RESERVED,
  TAKEN,
  OFFLINE,
}

@Composable
fun TelefamCreateChannelScreen(
  onBack: () -> Unit,
  onCheckUsername: suspend (String) -> ChannelUsernameCheckResult,
  onCreateChannel: suspend (
    clientOpId: String,
    name: String,
    username: String,
    description: String,
    visibility: String,
    inviteEnabled: Boolean,
    croppedSourceBitmap: Bitmap?,
    cropCenterX: Float,
    cropCenterY: Float,
    cropZoomScale: Float,
  ) -> CreateChannelOutcome,
) {
  BackHandler(onBack = onBack)

  val context = LocalContext.current
  val clipboard = LocalClipboardManager.current
  val scope = rememberCoroutineScope()
  val isDark = LocalTelefamDarkTheme.current

  val canvasBg = if (isDark) Color(0xFF000000) else Color(0xFFF6F7F9)
  val cardBg = if (isDark) Color(0xFF141414) else TelefamPureWhite
  val cardBorder = if (isDark) Color(0xFF222226) else Color(0xFFE5E7EB)
  val primaryText = if (isDark) TelefamPureWhite else Color(0xFF111318)
  val secondaryText = if (isDark) Color(0xFF9EA4B0) else Color(0xFF5F6673)
  val backBtnBg = if (isDark) Color(0xFF1B1B1E) else Color(0xFFEAECEF)
  val placeholderText = if (isDark) Color(0xFF6B707A) else Color(0xFF9AA1AC)
  val radioIdleBorder = if (isDark) Color(0xFFD0D4DC) else Color(0xFF7B8290)

  var channelName by remember { mutableStateOf("") }
  var usernameInput by remember { mutableStateOf("") }
  var description by remember { mutableStateOf("") }
  var channelType by remember { mutableStateOf("public") }
  var inviteLinkEnabled by remember { mutableStateOf(false) }

  var rawPickedBitmap by remember { mutableStateOf<Bitmap?>(null) }
  var croppedSourceBitmap by remember { mutableStateOf<Bitmap?>(null) }
  var cropCenterX by remember { mutableFloatStateOf(0.5f) }
  var cropCenterY by remember { mutableFloatStateOf(0.5f) }
  var cropZoomScale by remember { mutableFloatStateOf(1.1f) }
  var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }

  var usernameState by remember { mutableStateOf(UsernameAvailabilityState.IDLE) }
  var isSubmitting by remember { mutableStateOf(false) }
  var formError by remember { mutableStateOf<String?>(null) }
  var clientOpId by remember { mutableStateOf("ch_${UUID.randomUUID()}") }
  var createdSummary by remember { mutableStateOf<CreatedChannelSummary?>(null) }

  val photoPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickVisualMedia(),
  ) { uri ->
    if (uri != null) {
      MediaUploadProcessor.loadSafePreviewBitmap(context, uri)?.let { bmp ->
        rawPickedBitmap = bmp
      }
    }
  }

  rawPickedBitmap?.let { raw ->
    TelefamPhotoCropperDialog(
      bitmap = raw,
      onCancel = { rawPickedBitmap = null },
      onConfirmCrop = { cx, cy, scale ->
        cropCenterX = cx
        cropCenterY = cy
        cropZoomScale = scale
        croppedSourceBitmap = raw
        previewBitmap = cropSquarePreviewBitmap(raw, cx, cy, scale)
        rawPickedBitmap = null
      },
    )
  }

  val normalizedUsername = normalizeChannelUsername(usernameInput)
  LaunchedEffect(normalizedUsername) {
    if (normalizedUsername.isEmpty()) {
      usernameState = UsernameAvailabilityState.IDLE
      return@LaunchedEffect
    }
    val localErr = validateChannelUsernameFormat(normalizedUsername)
    if (localErr == "reserved") {
      usernameState = UsernameAvailabilityState.RESERVED
      return@LaunchedEffect
    }
    if (localErr != null) {
      usernameState = UsernameAvailabilityState.INVALID
      return@LaunchedEffect
    }
    usernameState = UsernameAvailabilityState.CHECKING
    delay(350L)
    val res = onCheckUsername(normalizedUsername)
    if (res.username == normalizeChannelUsername(usernameInput)) {
      usernameState = when {
        res.available -> UsernameAvailabilityState.AVAILABLE
        res.reason == "reserved" -> UsernameAvailabilityState.RESERVED
        res.reason == "taken" -> UsernameAvailabilityState.TAKEN
        res.reason == "invalid_format" -> UsernameAvailabilityState.INVALID
        else -> UsernameAvailabilityState.OFFLINE
      }
    }
  }

  val canSubmit = !isSubmitting &&
    channelName.trim().isNotEmpty() &&
    usernameState == UsernameAvailabilityState.AVAILABLE

  val privateInviteLocked = channelType == "private"

  Box(
    modifier = Modifier
      .fillMaxSize()
      .background(canvasBg)
      .testTag("create_channel_screen"),
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        .navigationBarsPadding()
        .imePadding(),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      // Top Bar
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .widthIn(max = 600.dp)
          .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        IconButton(
          onClick = onBack,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .size(48.dp)
            .clip(CircleShape)
            .background(backBtnBg)
            .testTag("create_channel_back"),
        ) {
          LucideBackArrow(color = primaryText, size = 22.dp)
        }
        Box(
          modifier = Modifier.weight(1f),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = stringResource(R.string.channel_create_title),
            color = primaryText,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
          )
        }
        Spacer(modifier = Modifier.width(48.dp))
      }

      // Scrollable Form
      Column(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth()
          .widthIn(max = 600.dp)
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        // Circular Avatar + Upload Photo pill
        Box(
          modifier = Modifier
            .size(126.dp)
            .clip(CircleShape)
            .background(if (isDark) Color(0xFF0A0A0B) else TelefamPureWhite)
            .border(2.5.dp, ChannelCrimson, CircleShape)
            .clickable {
              photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            .testTag("create_channel_avatar_picker"),
          contentAlignment = Alignment.Center,
        ) {
          val bmp = previewBitmap
          if (bmp != null) {
            Image(
              bitmap = bmp.asImageBitmap(),
              contentDescription = stringResource(R.string.cd_channel_photo),
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
          } else {
            LucideCameraPlusIcon(color = primaryText, size = 48.dp)
          }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Button(
            onClick = {
              photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
              containerColor = ChannelCrimson,
              contentColor = TelefamPureWhite,
            ),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp),
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .testTag("create_channel_upload_photo_btn"),
          ) {
            Text(
              text = stringResource(
                if (previewBitmap == null) R.string.channel_upload_photo else R.string.channel_change_photo,
              ),
              fontSize = 14.sp,
              fontWeight = FontWeight.SemiBold,
            )
          }
          if (previewBitmap != null) {
            TextButton(
              onClick = {
                previewBitmap = null
                croppedSourceBitmap = null
              },
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("create_channel_remove_photo_btn"),
            ) {
              Text(
                text = stringResource(R.string.channel_remove_photo),
                color = secondaryText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
              )
            }
          }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Card 1: Channel Name
        ChannelFormCard(bg = cardBg, border = cardBorder) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            LucideTagIcon(color = ChannelCrimson, size = 26.dp)
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = stringResource(R.string.channel_name_label),
                color = primaryText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
              )
              Spacer(modifier = Modifier.height(6.dp))
              BasicTextField(
                value = channelName,
                onValueChange = { if (it.length <= 80) channelName = it },
                singleLine = true,
                textStyle = TextStyle(color = primaryText, fontSize = 17.sp, fontWeight = FontWeight.Normal),
                cursorBrush = SolidColor(ChannelCrimson),
                keyboardOptions = KeyboardOptions(
                  capitalization = KeyboardCapitalization.Words,
                  imeAction = ImeAction.Next,
                ),
                decorationBox = { inner ->
                  Box(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                    if (channelName.isEmpty()) {
                      Text(
                        text = stringResource(R.string.channel_name_placeholder),
                        color = placeholderText,
                        fontSize = 17.sp,
                      )
                    }
                    inner()
                  }
                },
                modifier = Modifier.fillMaxWidth().testTag("create_channel_name_input"),
              )
              Box(modifier = Modifier.fillMaxWidth().height(1.5.dp).background(ChannelCrimson))
            }
          }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Card 2: Username
        ChannelFormCard(bg = cardBg, border = cardBorder) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            LucideAtIcon(color = ChannelCrimson, size = 26.dp)
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = stringResource(R.string.channel_username_label),
                color = primaryText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
              )
              Spacer(modifier = Modifier.height(6.dp))
              Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                BasicTextField(
                  value = usernameInput,
                  onValueChange = { raw ->
                    val filtered = raw.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }.take(32)
                    usernameInput = filtered
                    formError = null
                  },
                  singleLine = true,
                  textStyle = TextStyle(color = primaryText, fontSize = 17.sp, fontWeight = FontWeight.Normal),
                  cursorBrush = SolidColor(ChannelCrimson),
                  keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                  decorationBox = { inner ->
                    Box(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                      if (usernameInput.isEmpty()) {
                        Text(
                          text = stringResource(R.string.channel_username_placeholder),
                          color = placeholderText,
                          fontSize = 17.sp,
                        )
                      }
                      inner()
                    }
                  },
                  modifier = Modifier.weight(1f).testTag("create_channel_username_input"),
                )
                Spacer(modifier = Modifier.width(8.dp))
                when (usernameState) {
                  UsernameAvailabilityState.CHECKING -> {
                    CircularProgressIndicator(
                      strokeWidth = 2.dp,
                      color = ChannelCrimson,
                      modifier = Modifier.size(20.dp),
                    )
                  }
                  UsernameAvailabilityState.AVAILABLE -> {
                    Box(
                      modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(ChannelSuccessGreen)
                        .testTag("create_channel_username_ok"),
                      contentAlignment = Alignment.Center,
                    ) {
                      LucideCheckIcon(color = TelefamPureWhite, size = 14.dp)
                    }
                  }
                  UsernameAvailabilityState.INVALID,
                  UsernameAvailabilityState.RESERVED,
                  UsernameAvailabilityState.TAKEN,
                  -> {
                    Box(
                      modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(ChannelCrimson),
                      contentAlignment = Alignment.Center,
                    ) {
                      LucideCloseIcon(color = TelefamPureWhite, size = 13.dp)
                    }
                  }
                  else -> Spacer(modifier = Modifier.width(22.dp))
                }
              }
              Box(modifier = Modifier.fillMaxWidth().height(1.5.dp).background(ChannelCrimson))
              Spacer(modifier = Modifier.height(6.dp))
              val helperText = when (usernameState) {
                UsernameAvailabilityState.INVALID -> stringResource(R.string.channel_username_invalid)
                UsernameAvailabilityState.RESERVED -> stringResource(R.string.channel_username_reserved)
                UsernameAvailabilityState.TAKEN -> stringResource(R.string.channel_username_taken)
                else -> "t.me/${normalizedUsername.ifEmpty { "username" }}"
              }
              val helperColor = when (usernameState) {
                UsernameAvailabilityState.INVALID,
                UsernameAvailabilityState.RESERVED,
                UsernameAvailabilityState.TAKEN,
                -> ChannelCrimson
                else -> secondaryText
              }
              Text(
                text = helperText,
                color = helperColor,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Card 3: Channel Description
        ChannelFormCard(bg = cardBg, border = cardBorder) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            Box(modifier = Modifier.padding(top = 2.dp)) {
              LucideAlignLeftIcon(color = ChannelCrimson, size = 26.dp)
            }
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = stringResource(R.string.channel_description_label),
                color = primaryText,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
              )
              Spacer(modifier = Modifier.height(8.dp))
              BasicTextField(
                value = description,
                onValueChange = { if (it.length <= 255) description = it },
                minLines = 2,
                maxLines = 5,
                textStyle = TextStyle(color = primaryText, fontSize = 16.sp, lineHeight = 22.sp),
                cursorBrush = SolidColor(ChannelCrimson),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                decorationBox = { inner ->
                  Box(modifier = Modifier.fillMaxWidth()) {
                    if (description.isEmpty()) {
                      Text(
                        text = stringResource(R.string.channel_description_placeholder),
                        color = placeholderText,
                        fontSize = 16.sp,
                      )
                    }
                    inner()
                  }
                },
                modifier = Modifier.fillMaxWidth().testTag("create_channel_description_input"),
              )
              Spacer(modifier = Modifier.height(6.dp))
              Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                Text(
                  text = "${description.length}/255",
                  color = secondaryText,
                  fontSize = 13.sp,
                  fontWeight = FontWeight.Medium,
                )
              }
            }
          }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Card 4: Channel Type
        ChannelFormCard(bg = cardBg, border = cardBorder) {
          Column(modifier = Modifier.fillMaxWidth()) {
            Text(
              text = stringResource(R.string.channel_type_title),
              color = primaryText,
              fontSize = 17.sp,
              fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(12.dp))
            ChannelRadioRow(
              title = stringResource(R.string.channel_type_public),
              subtitle = stringResource(R.string.channel_type_public_desc),
              selected = channelType == "public",
              primaryText = primaryText,
              secondaryText = secondaryText,
              idleBorder = radioIdleBorder,
              tag = "create_channel_type_public",
              onClick = { channelType = "public" },
            )
            Spacer(modifier = Modifier.height(12.dp))
            ChannelRadioRow(
              title = stringResource(R.string.channel_type_private),
              subtitle = stringResource(R.string.channel_type_private_desc),
              selected = channelType == "private",
              primaryText = primaryText,
              secondaryText = secondaryText,
              idleBorder = radioIdleBorder,
              tag = "create_channel_type_private",
              onClick = {
                channelType = "private"
                inviteLinkEnabled = true
              },
            )
          }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Card 5: Invite Link Toggle
        ChannelFormCard(bg = cardBg, border = cardBorder) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
          ) {
            LucideLinkIcon(color = ChannelCrimson, size = 24.dp)
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = stringResource(R.string.channel_invite_link_title),
                color = primaryText,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
              )
              Spacer(modifier = Modifier.height(2.dp))
              Text(
                text = stringResource(R.string.channel_invite_link_desc),
                color = secondaryText,
                fontSize = 13.sp,
                maxLines = 2,
              )
            }
            Switch(
              checked = inviteLinkEnabled || privateInviteLocked,
              enabled = !privateInviteLocked,
              onCheckedChange = { if (!privateInviteLocked) inviteLinkEnabled = it },
              colors = SwitchDefaults.colors(
                checkedThumbColor = TelefamPureWhite,
                checkedTrackColor = ChannelCrimson,
                disabledCheckedThumbColor = TelefamPureWhite.copy(alpha = 0.9f),
                disabledCheckedTrackColor = ChannelCrimson.copy(alpha = 0.65f),
                uncheckedThumbColor = TelefamPureWhite,
                uncheckedTrackColor = if (isDark) Color(0xFF34343A) else Color(0xFFD0D5DD),
                uncheckedBorderColor = Color.Transparent,
              ),
              modifier = Modifier.testTag("create_channel_invite_switch"),
            )
          }
        }

        if (!formError.isNullOrBlank()) {
          Spacer(modifier = Modifier.height(12.dp))
          Text(
            text = formError.orEmpty(),
            color = ChannelCrimson,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
          )
        }

        Spacer(modifier = Modifier.height(20.dp))
      }

      // Bottom full-width crimson CTA
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .widthIn(max = 600.dp)
          .padding(horizontal = 16.dp, vertical = 14.dp),
      ) {
        Button(
          onClick = {
            if (!canSubmit) return@Button
            isSubmitting = true
            formError = null
            scope.launch {
              when (
                val outcome = onCreateChannel(
                  clientOpId,
                  channelName,
                  usernameInput,
                  description,
                  channelType,
                  inviteLinkEnabled || privateInviteLocked,
                  croppedSourceBitmap,
                  cropCenterX,
                  cropCenterY,
                  cropZoomScale,
                )
              ) {
                is CreateChannelOutcome.Success -> {
                  isSubmitting = false
                  createdSummary = outcome.summary
                  clientOpId = "ch_${UUID.randomUUID()}"
                }
                is CreateChannelOutcome.Error -> {
                  isSubmitting = false
                  formError = outcome.message
                  if (outcome.usernameReason == "taken") {
                    usernameState = UsernameAvailabilityState.TAKEN
                  } else if (outcome.usernameReason == "reserved") {
                    usernameState = UsernameAvailabilityState.RESERVED
                  }
                }
              }
            }
          },
          enabled = canSubmit,
          shape = RoundedCornerShape(18.dp),
          colors = ButtonDefaults.buttonColors(
            containerColor = ChannelCrimson,
            contentColor = TelefamPureWhite,
            disabledContainerColor = ChannelCrimson.copy(alpha = 0.42f),
            disabledContentColor = TelefamPureWhite.copy(alpha = 0.72f),
          ),
          modifier = Modifier
            .fillMaxWidth()
            .height(54.dp)
            .testTag("create_channel_submit_btn"),
        ) {
          if (isSubmitting) {
            CircularProgressIndicator(
              strokeWidth = 2.2.dp,
              color = TelefamPureWhite,
              modifier = Modifier.size(22.dp),
            )
          } else {
            Text(
              text = stringResource(R.string.channel_create_title),
              fontSize = 17.sp,
              fontWeight = FontWeight.SemiBold,
            )
          }
        }
      }
    }
  }

  // Channel Created Summary Modal (no redirect yet)
  createdSummary?.let { summary ->
    Dialog(
      onDismissRequest = {
        createdSummary = null
        onBack()
      },
      properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
      AnimatedVisibility(
        visible = true,
        enter = fadeIn() + scaleIn(initialScale = 0.94f),
      ) {
        Surface(
          shape = RoundedCornerShape(22.dp),
          color = cardBg,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .widthIn(max = 420.dp)
            .border(1.dp, cardBorder, RoundedCornerShape(22.dp))
            .testTag("channel_created_summary_modal"),
        ) {
          Column(
            modifier = Modifier.padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Box(
              modifier = Modifier
                .size(74.dp)
                .clip(CircleShape)
                .border(2.dp, ChannelSuccessGreen, CircleShape)
                .background(ChannelSuccessGreen.copy(alpha = 0.14f)),
              contentAlignment = Alignment.Center,
            ) {
              val bmp = previewBitmap
              if (bmp != null) {
                Image(
                  bitmap = bmp.asImageBitmap(),
                  contentDescription = stringResource(R.string.cd_channel_photo),
                  contentScale = ContentScale.Crop,
                  modifier = Modifier.fillMaxSize().clip(CircleShape),
                )
              } else {
                LucideCheckIcon(color = ChannelSuccessGreen, size = 34.dp)
              }
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text(
              text = stringResource(R.string.channel_created_title),
              color = primaryText,
              fontSize = 19.sp,
              fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
              text = summary.name,
              color = primaryText,
              fontSize = 16.sp,
              fontWeight = FontWeight.SemiBold,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Surface(
              shape = CircleShape,
              color = ChannelCrimson.copy(alpha = 0.14f),
            ) {
              Text(
                text = if (summary.visibility == "private") {
                  stringResource(R.string.channel_type_private)
                } else {
                  stringResource(R.string.channel_type_public)
                },
                color = ChannelCrimson,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
              )
            }
            Spacer(modifier = Modifier.height(14.dp))
            SummaryLinkRow(
              label = summary.handleUrl,
              cardBorder = cardBorder,
              primaryText = primaryText,
              onCopy = {
                clipboard.setText(AnnotatedString("https://${summary.handleUrl}"))
                Toast.makeText(context, context.getString(R.string.channel_copied), Toast.LENGTH_SHORT).show()
              },
            )
            if (summary.inviteLink.isNotBlank()) {
              Spacer(modifier = Modifier.height(8.dp))
              SummaryLinkRow(
                label = summary.inviteLink,
                cardBorder = cardBorder,
                primaryText = primaryText,
                onCopy = {
                  clipboard.setText(AnnotatedString("https://${summary.inviteLink}"))
                  Toast.makeText(context, context.getString(R.string.channel_copied), Toast.LENGTH_SHORT).show()
                },
              )
            }
            Spacer(modifier = Modifier.height(18.dp))
            Button(
              onClick = {
                createdSummary = null
                onBack()
              },
              shape = RoundedCornerShape(14.dp),
              colors = ButtonDefaults.buttonColors(
                containerColor = ChannelCrimson,
                contentColor = TelefamPureWhite,
              ),
              modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("channel_summary_done_btn"),
            ) {
              Text(
                text = stringResource(R.string.channel_done),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ChannelFormCard(
  bg: Color,
  border: Color,
  content: @Composable () -> Unit,
) {
  Surface(
    shape = RoundedCornerShape(16.dp),
    color = bg,
    modifier = Modifier
      .fillMaxWidth()
      .border(1.dp, border, RoundedCornerShape(16.dp)),
  ) {
    Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
      content()
    }
  }
}

@Composable
private fun ChannelRadioRow(
  title: String,
  subtitle: String,
  selected: Boolean,
  primaryText: Color,
  secondaryText: Color,
  idleBorder: Color,
  tag: String,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .clickable(onClick = onClick)
      .minimumInteractiveComponentSize()
      .padding(vertical = 4.dp)
      .testTag(tag),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Box(
      modifier = Modifier
        .size(24.dp)
        .clip(CircleShape)
        .border(2.2.dp, if (selected) ChannelCrimson else idleBorder, CircleShape),
      contentAlignment = Alignment.Center,
    ) {
      if (selected) {
        Box(
          modifier = Modifier
            .size(12.dp)
            .clip(CircleShape)
            .background(ChannelCrimson),
        )
      }
    }
    Column(modifier = Modifier.weight(1f)) {
      Text(text = title, color = primaryText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
      Spacer(modifier = Modifier.height(2.dp))
      Text(text = subtitle, color = secondaryText, fontSize = 13.sp, maxLines = 2)
    }
  }
}

@Composable
private fun SummaryLinkRow(
  label: String,
  cardBorder: Color,
  primaryText: Color,
  onCopy: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .border(1.dp, cardBorder, RoundedCornerShape(12.dp))
      .padding(horizontal = 12.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      color = primaryText,
      fontSize = 13.sp,
      fontWeight = FontWeight.Medium,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    TextButton(
      onClick = onCopy,
      modifier = Modifier.minimumInteractiveComponentSize(),
    ) {
      Text(
        text = stringResource(R.string.channel_copy_link),
        color = ChannelCrimson,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
      )
    }
  }
}

private fun cropSquarePreviewBitmap(
  source: Bitmap,
  normalizedCenterX: Float,
  normalizedCenterY: Float,
  zoomScale: Float,
): Bitmap {
  val side = (minOf(source.width, source.height) / zoomScale.coerceIn(1f, 4f)).toInt().coerceAtLeast(1)
  val cx = (normalizedCenterX.coerceIn(0f, 1f) * source.width).toInt()
  val cy = (normalizedCenterY.coerceIn(0f, 1f) * source.height).toInt()
  val left = (cx - side / 2).coerceIn(0, (source.width - side).coerceAtLeast(0))
  val top = (cy - side / 2).coerceIn(0, (source.height - side).coerceAtLeast(0))
  return runCatching { Bitmap.createBitmap(source, left, top, side, side) }.getOrDefault(source)
}

@Composable
private fun LucideBackArrow(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.minDimension
    val stroke = Stroke(width = s * 0.1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawLine(color, Offset(s * 0.78f, s * 0.5f), Offset(s * 0.22f, s * 0.5f), strokeWidth = stroke.width, cap = StrokeCap.Round)
    val head = Path().apply {
      moveTo(s * 0.46f, s * 0.26f)
      lineTo(s * 0.22f, s * 0.5f)
      lineTo(s * 0.46f, s * 0.74f)
    }
    drawPath(head, color, style = stroke)
  }
}

@Composable
private fun LucideCameraPlusIcon(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val w = this.size.width
    val h = this.size.height
    val bodyPath = Path().apply {
      moveTo(w * 0.14f, h * 0.30f)
      lineTo(w * 0.31f, h * 0.30f)
      lineTo(w * 0.38f, h * 0.18f)
      lineTo(w * 0.62f, h * 0.18f)
      lineTo(w * 0.69f, h * 0.30f)
      lineTo(w * 0.86f, h * 0.30f)
      lineTo(w * 0.86f, h * 0.76f)
      lineTo(w * 0.14f, h * 0.76f)
      close()
    }
    drawPath(bodyPath, color, style = Stroke(width = w * 0.06f, join = StrokeJoin.Round))
    drawCircle(color, radius = w * 0.14f, center = Offset(w * 0.5f, h * 0.53f), style = Stroke(width = w * 0.06f))
    // Plus badge
    drawCircle(Color(0xFF141414), radius = w * 0.14f, center = Offset(w * 0.80f, h * 0.78f))
    val sw = w * 0.065f
    drawLine(color, Offset(w * 0.80f, h * 0.69f), Offset(w * 0.80f, h * 0.87f), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(w * 0.71f, h * 0.78f), Offset(w * 0.89f, h * 0.78f), strokeWidth = sw, cap = StrokeCap.Round)
  }
}

@Composable
private fun LucideTagIcon(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.minDimension
    val path = Path().apply {
      moveTo(s * 0.16f, s * 0.16f)
      lineTo(s * 0.50f, s * 0.16f)
      lineTo(s * 0.86f, s * 0.52f)
      lineTo(s * 0.52f, s * 0.86f)
      lineTo(s * 0.16f, s * 0.50f)
      close()
    }
    drawPath(path, color, style = Stroke(width = s * 0.095f, join = StrokeJoin.Round))
    drawCircle(color, radius = s * 0.055f, center = Offset(s * 0.34f, s * 0.34f))
  }
}

@Composable
private fun LucideAtIcon(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.minDimension
    val sw = s * 0.095f
    drawCircle(color, radius = s * 0.17f, center = Offset(s * 0.5f, s * 0.5f), style = Stroke(width = sw))
    drawArc(
      color = color,
      startAngle = 40f,
      sweepAngle = 290f,
      useCenter = false,
      topLeft = Offset(s * 0.14f, s * 0.14f),
      size = Size(s * 0.72f, s * 0.72f),
      style = Stroke(width = sw, cap = StrokeCap.Round),
    )
    drawLine(color, Offset(s * 0.67f, s * 0.34f), Offset(s * 0.67f, s * 0.62f), strokeWidth = sw, cap = StrokeCap.Round)
  }
}

@Composable
private fun LucideAlignLeftIcon(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.minDimension
    val sw = s * 0.105f
    drawLine(color, Offset(s * 0.12f, s * 0.24f), Offset(s * 0.88f, s * 0.24f), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(s * 0.12f, s * 0.50f), Offset(s * 0.88f, s * 0.50f), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(s * 0.12f, s * 0.76f), Offset(s * 0.58f, s * 0.76f), strokeWidth = sw, cap = StrokeCap.Round)
  }
}

@Composable
private fun LucideLinkIcon(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.minDimension
    val sw = s * 0.10f
    drawRoundRect(
      color = color,
      topLeft = Offset(s * 0.10f, s * 0.38f),
      size = Size(s * 0.44f, s * 0.24f),
      cornerRadius = CornerRadius(s * 0.12f, s * 0.12f),
      style = Stroke(width = sw),
    )
    drawRoundRect(
      color = color,
      topLeft = Offset(s * 0.46f, s * 0.38f),
      size = Size(s * 0.44f, s * 0.24f),
      cornerRadius = CornerRadius(s * 0.12f, s * 0.12f),
      style = Stroke(width = sw),
    )
  }
}

@Composable
private fun LucideCheckIcon(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.minDimension
    val p = Path().apply {
      moveTo(s * 0.20f, s * 0.52f)
      lineTo(s * 0.42f, s * 0.74f)
      lineTo(s * 0.82f, s * 0.30f)
    }
    drawPath(p, color, style = Stroke(width = s * 0.14f, cap = StrokeCap.Round, join = StrokeJoin.Round))
  }
}

@Composable
private fun LucideCloseIcon(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.minDimension
    val sw = s * 0.14f
    drawLine(color, Offset(s * 0.26f, s * 0.26f), Offset(s * 0.74f, s * 0.74f), strokeWidth = sw, cap = StrokeCap.Round)
    drawLine(color, Offset(s * 0.74f, s * 0.26f), Offset(s * 0.26f, s * 0.74f), strokeWidth = sw, cap = StrokeCap.Round)
  }
}
