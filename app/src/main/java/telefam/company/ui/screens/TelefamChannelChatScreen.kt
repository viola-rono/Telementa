package telefam.company.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.telefam.company.app.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import telefam.company.chat.ChannelChatUiState
import telefam.company.chat.ChannelMessageModel
import telefam.company.chat.formatChannelViewCount
import telefam.company.core.ChatPrivacySettingsState
import telefam.company.core.TelefamChatPrivacyCatalog
import telefam.company.core.TelefamContactsRules
import telefam.company.data.network.GiflyMediaItemDto
import telefam.company.ui.theme.LocalTelefamDarkTheme
import telefam.company.ui.theme.TelefamPureWhite

private val ChannelComposerBlue = Color(0xFF5D8BF4)

/**
 * Broadcast channel conversation screen matching the reference design:
 * - Floating frosted header pill (avatar + name + subscriber count, NO calls, NO E2EE)
 * - Personal viewer chat theme wallpaper (never forced across members)
 * - Bottom-anchored messages with frosted date + "Channel created" pills
 * - Slim-capsule messages with default double-tick and inline eye view count for all members
 * - Join pill for non-subscribers -> full Broadcast composer for joined members
 * - Composer: current user avatar, GIF picker, Broadcast input, mute bell, Coming soon paperclip, mic/send + view-once voice
 * - Device-to-server encryption only (no E2EE)
 */
@Composable
fun TelefamChannelChatScreen(
  state: ChannelChatUiState,
  chatPrivacy: ChatPrivacySettingsState,
  currentUserId: String,
  currentUserFullName: String,
  currentUserAvatarUrl: String,
  onBack: () -> Unit,
  onRefresh: () -> Unit,
  onLoadOlder: () -> Unit,
  onJoin: () -> Unit,
  onToggleMute: () -> Unit,
  onComposerTextChanged: (String) -> Unit,
  onSendText: () -> Unit,
  onOpenGiflyPicker: () -> Unit,
  onCloseGiflyPicker: () -> Unit,
  onSelectGiflyTab: (String) -> Unit,
  onGiflyQueryChanged: (String) -> Unit,
  onLoadMoreGifly: () -> Unit,
  onPreviewGiflyItem: (GiflyMediaItemDto?) -> Unit,
  onSendPreviewGifly: () -> Unit,
  onStartVoiceRecording: () -> Unit,
  onStopVoiceRecording: () -> Unit,
  onDiscardVoiceRecording: () -> Unit,
  onToggleVoicePlayback: (String, String) -> Unit,
  onToggleVoicePreviewViewOnce: (Boolean) -> Unit,
  onSelectVoicePreviewTtl: (Int) -> Unit,
  onSendVoiceNote: () -> Unit,
  onRecordVisibleViews: (List<String>) -> Unit,
  onShowSkeletonChanged: (Boolean) -> Unit,
  onDismissToast: () -> Unit,
  onComingSoonAttach: () -> Unit,
) {
  val context = LocalContext.current
  val isDark = LocalTelefamDarkTheme.current
  val scope = rememberCoroutineScope()

  // Personal viewer chat theme wallpaper — never forces theme onto other channel members
  val activeTheme = TelefamChatPrivacyCatalog.themeById(chatPrivacy.chatThemeId)
  val activeBubble = TelefamChatPrivacyCatalog.bubbleColorById(chatPrivacy.bubbleColorId)
  val scrollPalette = remember(activeTheme.themeId, activeBubble.colorId, isDark) {
    resolveThemeScrollPalette(activeTheme, activeBubble, isDark)
  }
  val accentColor = if (activeTheme.themeId == "none") ChannelComposerBlue else scrollPalette.last()

  val pillSurface = if (isDark) Color(0xA620242D) else Color(0xD9F7F8FC)
  val composerSurface = if (isDark) Color(0xCC1B1F27) else Color(0xE6FFFFFF)
  val glassBorder = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.07f)
  val pillContent = if (isDark) TelefamPureWhite else Color(0xFF14151A)
  val pillSecondary = if (isDark) Color(0xFFAEB5C2) else Color(0xFF5D6472)

  val micPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
  ) { granted ->
    if (granted) {
      onStartVoiceRecording()
    } else {
      Toast.makeText(context, "Microphone permission is required", Toast.LENGTH_SHORT).show()
    }
  }

  LaunchedEffect(state.channelId) {
    if (state.channelId.isNotBlank()) onRefresh()
  }

  // Delayed skeleton shimmer ONLY when cache is empty and network takes > 220ms
  LaunchedEffect(state.isLoadingInitial, state.messages.isEmpty()) {
    if (state.isLoadingInitial && state.messages.isEmpty()) {
      delay(220L)
      if (state.isLoadingInitial && state.messages.isEmpty()) {
        onShowSkeletonChanged(true)
      }
    } else if (state.showSkeleton) {
      onShowSkeletonChanged(false)
    }
  }

  LaunchedEffect(state.toastMessage) {
    val msg = state.toastMessage
    if (!msg.isNullOrBlank()) {
      Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
      onDismissToast()
    }
  }

  BackHandler {
    when {
      state.giflyPreviewItem != null -> onPreviewGiflyItem(null)
      state.giflyPickerOpen -> onCloseGiflyPicker()
      else -> onBack()
    }
  }

  val listState = rememberLazyListState()
  val reportedViewIds = remember(state.channelId) { mutableSetOf<String>() }

  LaunchedEffect(state.messages.size) {
    if (state.messages.isNotEmpty()) {
      listState.animateScrollToItem(state.messages.lastIndex)
    }
  }

  // Lazy load older messages when scrolling to the top
  val shouldLoadOlder by remember(state.hasMore, state.isLoadingMore, state.messages.size) {
    derivedStateOf {
      state.hasMore && !state.isLoadingMore && state.messages.isNotEmpty() &&
        listState.firstVisibleItemIndex <= 2
    }
  }
  LaunchedEffect(shouldLoadOlder) {
    if (shouldLoadOlder) onLoadOlder()
  }

  // Batch deduplicated view reports for visible messages
  val visibleIdsKey by remember(state.messages) {
    derivedStateOf {
      listState.layoutInfo.visibleItemsInfo
        .mapNotNull { info -> state.messages.getOrNull(info.index)?.messageId }
        .filter { it.isNotBlank() && !it.startsWith("local_") && it !in reportedViewIds }
        .joinToString(",")
    }
  }
  LaunchedEffect(visibleIdsKey) {
    if (visibleIdsKey.isNotBlank()) {
      val batch = visibleIdsKey.split(",").filter { it.isNotBlank() && it !in reportedViewIds }
      if (batch.isNotEmpty()) {
        reportedViewIds.addAll(batch)
        delay(250L)
        onRecordVisibleViews(batch)
      }
    }
  }

  val showScrollToBottom by remember(state.messages.size) {
    derivedStateOf {
      val layout = listState.layoutInfo
      if (state.messages.isEmpty() || layout.totalItemsCount == 0) {
        false
      } else {
        val lastVisible = layout.visibleItemsInfo.lastOrNull()
        lastVisible == null || lastVisible.index < layout.totalItemsCount - 1 ||
          (lastVisible.offset + lastVisible.size) > (layout.viewportEndOffset + 24)
      }
    }
  }

  val subscriberLabel = if (state.detail.memberCount == 1) {
    stringResource(R.string.channel_chat_subscriber_singular, state.detail.memberCount)
  } else {
    stringResource(R.string.channel_chat_subscriber_plural, state.detail.memberCount)
  }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .testTag("channel_chat_screen"),
  ) {
    // Viewer's own personal chat theme wallpaper
    ChatWallpaperCanvas(
      theme = activeTheme,
      isDark = isDark,
      modifier = Modifier.fillMaxSize(),
    )

    Column(
      modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        .navigationBarsPadding()
        .imePadding(),
    ) {
      // Top floating frosted pills — Back + Channel Pill (NO calls, NO E2EE)
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        val backDesc = stringResource(R.string.cd_channel_back)
        Box(
          modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(pillSurface)
            .border(0.8.dp, glassBorder, CircleShape)
            .clickable(onClick = onBack)
            .semantics { contentDescription = backDesc }
            .testTag("channel_chat_back_button"),
          contentAlignment = Alignment.Center,
        ) {
          ChannelLucideBackArrow(color = pillContent, size = 20.dp)
        }

        Row(
          modifier = Modifier
            .weight(1f)
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(pillSurface)
            .border(0.8.dp, glassBorder, RoundedCornerShape(24.dp))
            .padding(start = 6.dp, end = 16.dp)
            .testTag("channel_chat_header_pill"),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Box(
            modifier = Modifier
              .size(36.dp)
              .clip(CircleShape)
              .background(Color(0xFFD97B66)),
            contentAlignment = Alignment.Center,
          ) {
            if (state.detail.avatarUrl.isNotBlank()) {
              AsyncImage(
                model = state.detail.avatarUrl,
                contentDescription = state.detail.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
              )
            } else {
              Text(
                text = TelefamContactsRules.initialsFor(state.detail.name, state.detail.username),
                color = TelefamPureWhite,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
              )
            }
          }

          Spacer(modifier = Modifier.width(10.dp))

          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = state.detail.name.ifBlank { state.detail.username.ifBlank { "Channel" } },
              fontSize = 15.5.sp,
              fontWeight = FontWeight.Bold,
              color = pillContent,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = subscriberLabel,
              fontSize = 12.sp,
              color = pillSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.testTag("channel_chat_subscriber_count"),
            )
          }
        }
      }

      // Message Stream (bottom-anchored)
      Box(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth(),
      ) {
        if (state.showSkeleton && state.messages.isEmpty()) {
          ChannelChatSkeletonShimmer(isDark = isDark)
        } else {
          LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.Bottom,
            contentPadding = PaddingValues(top = 8.dp, bottom = 10.dp),
            modifier = Modifier
              .fillMaxSize()
              .testTag("channel_chat_messages_list"),
          ) {
            if (state.isLoadingMore) {
              item(key = "loading_older") {
                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                  contentAlignment = Alignment.Center,
                ) {
                  CircularProgressIndicator(
                    color = accentColor,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(20.dp),
                  )
                }
              }
            }

            if (state.messages.isEmpty() && !state.isLoadingInitial) {
              item(key = "default_created_pill") {
                ChatDateSeparatorPill(
                  label = formatChatDatePillLabel(
                    state.detail.createdAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
                  ),
                  isDark = isDark,
                )
                ChannelSystemPill(
                  label = stringResource(R.string.channel_chat_created),
                  isDark = isDark,
                )
              }
            } else {
              itemsIndexed(
                items = state.messages,
                key = { _, it -> it.clientOpId.ifBlank { it.messageId } },
              ) { index, msg ->
                val showDateHeader = index == 0 ||
                  !sameLocalCalendarDay(state.messages[index - 1].createdAtMs, msg.createdAtMs)
                if (showDateHeader) {
                  ChatDateSeparatorPill(
                    label = formatChatDatePillLabel(msg.createdAtMs),
                    isDark = isDark,
                  )
                }
                if (msg.messageType == "system") {
                  ChannelSystemPill(
                    label = msg.bodyText.ifBlank { stringResource(R.string.channel_chat_created) },
                    isDark = isDark,
                  )
                } else {
                  val normY by remember(index, state.messages.size) {
                    derivedStateOf {
                      val layout = listState.layoutInfo
                      val info = layout.visibleItemsInfo.firstOrNull { it.index == index }
                      val vh = (layout.viewportEndOffset - layout.viewportStartOffset).coerceAtLeast(1)
                      if (info != null) {
                        val center = info.offset + info.size * 0.5f - layout.viewportStartOffset
                        (center / vh.toFloat()).coerceIn(0f, 1f)
                      } else {
                        (index.toFloat() / state.messages.lastIndex.coerceAtLeast(1)).coerceIn(0f, 1f)
                      }
                    }
                  }
                  val (bubbleStart, bubbleEnd) = interpolateScrollBubbleGradient(scrollPalette, normY)
                  val isOwn = msg.senderUserId == currentUserId
                  val isPlaying = state.voicePlayback.activeMessageId == msg.messageId && state.voicePlayback.isPlaying
                  ChannelBroadcastBubble(
                    msg = msg,
                    isOwn = isOwn,
                    outgoingStart = bubbleStart,
                    outgoingEnd = bubbleEnd,
                    isDark = isDark,
                    isVoicePlaying = isPlaying,
                    onToggleVoicePlay = {
                      if (msg.mediaUrl.isNotBlank()) onToggleVoicePlayback(msg.messageId, msg.mediaUrl)
                    },
                  )
                }
              }
            }
          }
        }

        // Scroll to bottom floating pill
        androidx.compose.animation.AnimatedVisibility(
          visible = showScrollToBottom,
          enter = fadeIn() + scaleIn(),
          exit = fadeOut() + scaleOut(),
          modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 12.dp, bottom = 10.dp),
        ) {
          val scrollDesc = stringResource(R.string.cd_channel_scroll_bottom)
          Box(
            modifier = Modifier
              .size(48.dp)
              .clip(CircleShape)
              .background(pillSurface)
              .border(0.8.dp, glassBorder, CircleShape)
              .clickable {
                scope.launch {
                  if (state.messages.isNotEmpty()) {
                    listState.animateScrollToItem(state.messages.lastIndex)
                  }
                }
              }
              .semantics { contentDescription = scrollDesc }
              .testTag("channel_scroll_bottom_button"),
            contentAlignment = Alignment.Center,
          ) {
            ChannelLucideChevronDown(color = pillContent, size = 20.dp)
          }
        }
      }

      // Bottom Bar: Join Button (non-subscriber) -> Broadcast Composer (joined member)
      if (!state.detail.isJoined) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .background(composerSurface)
            .border(0.6.dp, glassBorder, RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
          Button(
            onClick = onJoin,
            enabled = !state.isJoining,
            shape = RoundedCornerShape(24.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = accentColor,
              contentColor = TelefamPureWhite,
            ),
            modifier = Modifier
              .fillMaxWidth()
              .height(48.dp)
              .testTag("channel_join_button"),
          ) {
            if (state.isJoining) {
              CircularProgressIndicator(
                color = TelefamPureWhite,
                strokeWidth = 2.dp,
                modifier = Modifier.size(18.dp),
              )
              Spacer(modifier = Modifier.width(8.dp))
              Text(stringResource(R.string.channel_chat_joining), fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            } else {
              Text(stringResource(R.string.channel_chat_join), fontWeight = FontWeight.Bold, fontSize = 15.5.sp)
            }
          }
        }
      } else {
        val rec = state.voiceRecording
        if (rec.isRecording || rec.recordedFilePath.isNotBlank()) {
          VoiceRecorderAndPreviewBar(
            recording = rec,
            playback = state.voicePlayback,
            viewOnce = state.voicePreviewViewOnce,
            ttlSec = state.voicePreviewTtlSec,
            accentColor = accentColor,
            isDark = isDark,
            onStopRecording = onStopVoiceRecording,
            onDiscard = onDiscardVoiceRecording,
            onTogglePreviewPlay = { onToggleVoicePlayback("channel_preview_voice", rec.recordedFilePath) },
            onToggleViewOnce = onToggleVoicePreviewViewOnce,
            onSelectTtlSec = onSelectVoicePreviewTtl,
            onSendVoiceNote = onSendVoiceNote,
          )
        } else {
          val hasText = state.composerText.isNotBlank()
          val comingSoonLabel = stringResource(R.string.channel_chat_coming_soon)
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .background(composerSurface)
              .border(0.6.dp, glassBorder)
              .padding(start = 10.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            // Current user avatar on left of composer
            val avatarDesc = stringResource(R.string.cd_channel_user_avatar)
            Box(
              modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(Color(0xFF4B5563))
                .semantics { contentDescription = avatarDesc }
                .testTag("channel_composer_avatar"),
              contentAlignment = Alignment.Center,
            ) {
              if (currentUserAvatarUrl.isNotBlank()) {
                AsyncImage(
                  model = currentUserAvatarUrl,
                  contentDescription = avatarDesc,
                  contentScale = ContentScale.Crop,
                  modifier = Modifier.fillMaxSize(),
                )
              } else {
                Text(
                  text = TelefamContactsRules.initialsFor(currentUserFullName, ""),
                  color = TelefamPureWhite,
                  fontSize = 12.sp,
                  fontWeight = FontWeight.Bold,
                )
              }
            }

            // GIF pill button (existing Gifly picker)
            Box(
              modifier = Modifier
                .padding(start = 2.dp)
                .size(48.dp)
                .clip(CircleShape)
                .clickable {
                  if (state.giflyPickerOpen) onCloseGiflyPicker() else onOpenGiflyPicker()
                }
                .testTag("channel_gif_button"),
              contentAlignment = Alignment.Center,
            ) {
              Box(
                modifier = Modifier
                  .border(
                    width = 1.6.dp,
                    color = if (state.giflyPickerOpen) accentColor else pillSecondary,
                    shape = RoundedCornerShape(6.dp),
                  )
                  .padding(horizontal = 4.dp, vertical = 1.dp),
              ) {
                Text(
                  text = stringResource(R.string.channel_chat_gif),
                  fontSize = 10.5.sp,
                  fontWeight = FontWeight.Bold,
                  color = if (state.giflyPickerOpen) accentColor else pillSecondary,
                )
              }
            }

            // Broadcast text field
            Box(
              modifier = Modifier
                .weight(1f)
                .padding(horizontal = 2.dp),
              contentAlignment = Alignment.CenterStart,
            ) {
              if (state.composerText.isEmpty()) {
                Text(
                  text = stringResource(R.string.channel_chat_broadcast_placeholder),
                  fontSize = 16.sp,
                  color = pillSecondary,
                )
              }
              BasicTextField(
                value = state.composerText,
                onValueChange = onComposerTextChanged,
                maxLines = 4,
                textStyle = TextStyle(fontSize = 16.sp, color = pillContent),
                cursorBrush = SolidColor(accentColor),
                modifier = Modifier
                  .fillMaxWidth()
                  .testTag("channel_broadcast_input"),
              )
            }

            // Mute/Unmute notifications bell icon (48dp touch target)
            val muteDesc = if (state.detail.isMuted) {
              stringResource(R.string.cd_channel_unmute)
            } else {
              stringResource(R.string.cd_channel_mute)
            }
            IconButton(
              onClick = onToggleMute,
              modifier = Modifier
                .size(48.dp)
                .testTag("channel_mute_button"),
            ) {
              if (state.detail.isMuted) {
                ChannelLucideBellOff(
                  color = accentColor,
                  size = 21.dp,
                  description = muteDesc,
                )
              } else {
                ChannelLucideBell(
                  color = pillSecondary,
                  size = 21.dp,
                  description = muteDesc,
                )
              }
            }

            // Paperclip attachment (Coming soon)
            if (!hasText) {
              val attachDesc = stringResource(R.string.cd_channel_attach)
              IconButton(
                onClick = {
                  onComingSoonAttach()
                  Toast.makeText(context, comingSoonLabel, Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier
                  .size(48.dp)
                  .testTag("channel_attach_button"),
              ) {
                ChannelLucidePaperclip(
                  color = pillSecondary,
                  size = 21.dp,
                  description = attachDesc,
                )
              }
            }

            // Circular Mic / Send button (48dp touch target)
            Box(
              modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(if (activeTheme.themeId == "none") ChannelComposerBlue else accentColor)
                .clickable {
                  if (hasText) {
                    onSendText()
                  } else {
                    val granted = ContextCompat.checkSelfPermission(
                      context,
                      Manifest.permission.RECORD_AUDIO,
                    ) == PackageManager.PERMISSION_GRANTED
                    if (granted) {
                      onStartVoiceRecording()
                    } else {
                      micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                  }
                }
                .testTag(if (hasText) "channel_send_button" else "channel_mic_button"),
              contentAlignment = Alignment.Center,
            ) {
              if (hasText) {
                ChannelLucideSend(color = TelefamPureWhite, size = 20.dp)
              } else {
                ChannelLucideMic(color = TelefamPureWhite, size = 21.dp)
              }
            }
          }
        }

        AnimatedVisibility(
          visible = state.giflyPickerOpen,
          enter = expandVertically() + fadeIn(),
          exit = shrinkVertically() + fadeOut(),
        ) {
          GiflyStickerPickerPanel(
            activeTab = state.giflyActiveTab,
            query = state.giflyQuery,
            items = state.giflyItems,
            hasNext = state.giflyHasNext,
            isLoading = state.giflyIsLoading,
            isLoadingMore = state.giflyIsLoadingMore,
            previewItem = state.giflyPreviewItem,
            accentColor = accentColor,
            isDark = isDark,
            onSelectTab = onSelectGiflyTab,
            onQueryChanged = onGiflyQueryChanged,
            onLoadNextPage = onLoadMoreGifly,
            onPreviewItem = onPreviewGiflyItem,
            onSendPreviewItem = onSendPreviewGifly,
            onClose = onCloseGiflyPicker,
          )
        }
      }
    }
  }
}

@Composable
private fun ChannelSystemPill(
  label: String,
  isDark: Boolean,
) {
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = 4.dp)
      .testTag("channel_system_pill"),
    contentAlignment = Alignment.Center,
  ) {
    Box(
      modifier = Modifier
        .clip(RoundedCornerShape(14.dp))
        .background(if (isDark) Color(0x99262B36) else Color(0xCCFFFFFF))
        .padding(horizontal = 14.dp, vertical = 4.dp),
    ) {
      Text(
        text = label,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (isDark) TelefamPureWhite else Color(0xFF1E222B),
      )
    }
  }
}

@Composable
private fun ChannelBroadcastBubble(
  msg: ChannelMessageModel,
  isOwn: Boolean,
  outgoingStart: Color,
  outgoingEnd: Color,
  isDark: Boolean,
  isVoicePlaying: Boolean,
  onToggleVoicePlay: () -> Unit,
) {
  val shape = RoundedCornerShape(18.dp)
  val incomingBg = if (isDark) Color(0xCC1E242E) else Color(0xE6FFFFFF)
  val textColor = if (isOwn || isDark) TelefamPureWhite else Color(0xFF14151A)
  val metaColor = if (isOwn) {
    Color.White.copy(alpha = 0.82f)
  } else if (isDark) {
    Color(0xFFAEB5C2)
  } else {
    Color(0xFF5D6472)
  }
  val timeLabel = remember(msg.createdAtMs) {
    if (msg.createdAtMs <= 0L) "" else SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(msg.createdAtMs))
  }
  val viewsLabel = remember(msg.viewCount) { formatChannelViewCount(msg.viewCount) }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 10.dp, vertical = 3.dp),
    horizontalArrangement = if (isOwn) Arrangement.End else Arrangement.Start,
  ) {
    Box(
      modifier = Modifier
        .widthIn(max = 290.dp)
        .clip(shape)
        .then(
          if (isOwn) {
            Modifier.background(Brush.horizontalGradient(listOf(outgoingStart, outgoingEnd)))
          } else {
            Modifier.background(incomingBg)
          },
        )
        .padding(horizontal = 12.dp, vertical = 7.dp)
        .testTag("channel_message_bubble_${msg.messageId}"),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (msg.messageType) {
          "gif", "sticker", "clip" -> {
            if (msg.mediaUrl.isNotBlank()) {
              AsyncImage(
                model = msg.mediaUrl,
                contentDescription = msg.messageType,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                  .widthIn(min = 160.dp, max = 240.dp)
                  .height(160.dp)
                  .clip(RoundedCornerShape(12.dp)),
              )
            }
            if (msg.bodyText.isNotBlank()) {
              Text(text = msg.bodyText, fontSize = 14.5.sp, color = textColor)
            }
          }
          "voice", "voice_once" -> {
            val durSec = (msg.voiceDurationMs / 1000L).coerceAtLeast(0L)
            val durLabel = String.format(Locale.US, "%d:%02d", durSec / 60L, durSec % 60L)
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onToggleVoicePlay)
                .padding(vertical = 2.dp),
            ) {
              Box(
                modifier = Modifier
                  .size(34.dp)
                  .clip(CircleShape)
                  .background(Color.White.copy(alpha = if (isOwn) 0.22f else 0.14f)),
                contentAlignment = Alignment.Center,
              ) {
                ChannelLucidePlayPause(isPlaying = isVoicePlaying, color = textColor, size = 16.dp)
              }
              Text(text = durLabel, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = textColor)
              if (msg.messageType == "voice_once") {
                Box(
                  modifier = Modifier
                    .size(20.dp)
                    .border(1.4.dp, metaColor, CircleShape),
                  contentAlignment = Alignment.Center,
                ) {
                  Text("1", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = metaColor)
                }
              }
            }
          }
          else -> {
            Text(text = msg.bodyText, fontSize = 14.5.sp, color = textColor)
          }
        }

        // Metadata row: Eye view count (visible to ALL members) + time + default double-tick
        Row(
          modifier = Modifier.align(Alignment.End),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          ChannelLucideEye(color = metaColor, size = 12.dp)
          Text(
            text = viewsLabel,
            fontSize = 10.5.sp,
            color = metaColor,
            modifier = Modifier.testTag("channel_message_views_${msg.messageId}"),
          )
          if (timeLabel.isNotBlank()) {
            Spacer(modifier = Modifier.width(2.dp))
            Text(text = timeLabel, fontSize = 10.5.sp, color = metaColor)
          }
          if (isOwn) {
            if (msg.deliveryStatus == "queued") {
              ChannelLucideClock(color = metaColor, size = 11.dp)
            } else {
              // Default to double-tick immediately on broadcast send
              ChannelLucideDoubleCheck(color = metaColor, size = 13.dp)
            }
          }
        }
      }
    }
  }
}

@Composable
private fun ChannelChatSkeletonShimmer(isDark: Boolean) {
  val transition = rememberInfiniteTransition(label = "ch_skel")
  val alpha by transition.animateFloat(
    initialValue = 0.25f,
    targetValue = 0.55f,
    animationSpec = infiniteRepeatable(tween(800, easing = LinearEasing), RepeatMode.Reverse),
    label = "ch_skel_alpha",
  )
  val baseColor = if (isDark) Color(0xFF2B313E).copy(alpha = alpha) else Color(0xFFD5DAE3).copy(alpha = alpha)
  Column(
    modifier = Modifier
      .fillMaxSize()
      .padding(horizontal = 14.dp, vertical = 12.dp)
      .testTag("channel_chat_skeleton"),
    verticalArrangement = Arrangement.Bottom,
  ) {
    repeat(3) { idx ->
      Box(
        modifier = Modifier
          .align(if (idx % 2 == 0) Alignment.Start else Alignment.End)
          .fillMaxWidth(if (idx == 1) 0.52f else 0.68f)
          .height(38.dp)
          .clip(RoundedCornerShape(18.dp))
          .background(baseColor),
      )
      Spacer(modifier = Modifier.height(8.dp))
    }
  }
}

// --- Crisp Lucide Canvas Icons (consistent 2dp stroke weight) ---

@Composable
private fun ChannelLucideBackArrow(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.width / 24f
    val st = Stroke(width = 2.1f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawLine(color, Offset(19f * s, 12f * s), Offset(5f * s, 12f * s), strokeWidth = st.width, cap = StrokeCap.Round)
    val p = Path().apply {
      moveTo(12f * s, 19f * s)
      lineTo(5f * s, 12f * s)
      lineTo(12f * s, 5f * s)
    }
    drawPath(p, color, style = st)
  }
}

@Composable
private fun ChannelLucideEye(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.width / 24f
    val st = Stroke(width = 2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val p = Path().apply {
      moveTo(2f * s, 12f * s)
      cubicTo(5.5f * s, 6f * s, 18.5f * s, 6f * s, 22f * s, 12f * s)
      cubicTo(18.5f * s, 18f * s, 5.5f * s, 18f * s, 2f * s, 12f * s)
      close()
    }
    drawPath(p, color, style = st)
    drawCircle(color, radius = 2.8f * s, center = Offset(12f * s, 12f * s), style = st)
  }
}

@Composable
private fun ChannelLucideDoubleCheck(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.width / 24f
    val st = Stroke(width = 2.2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val p1 = Path().apply {
      moveTo(1.5f * s, 12.5f * s)
      lineTo(6.5f * s, 17.5f * s)
      lineTo(16.5f * s, 7f * s)
    }
    val p2 = Path().apply {
      moveTo(11f * s, 16.5f * s)
      lineTo(12.2f * s, 17.5f * s)
      lineTo(22.5f * s, 7f * s)
    }
    drawPath(p1, color, style = st)
    drawPath(p2, color, style = st)
  }
}

@Composable
private fun ChannelLucideClock(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.width / 24f
    val st = Stroke(width = 2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawCircle(color, radius = 9.5f * s, center = Offset(12f * s, 12f * s), style = st)
    drawLine(color, Offset(12f * s, 7f * s), Offset(12f * s, 12f * s), strokeWidth = st.width, cap = StrokeCap.Round)
    drawLine(color, Offset(12f * s, 12f * s), Offset(15.5f * s, 14f * s), strokeWidth = st.width, cap = StrokeCap.Round)
  }
}

@Composable
private fun ChannelLucideBell(color: Color, size: Dp, description: String) {
  Canvas(
    modifier = Modifier
      .size(size)
      .semantics { contentDescription = description },
  ) {
    val s = this.size.width / 24f
    val st = Stroke(width = 1.9f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val p = Path().apply {
      moveTo(18f * s, 8f * s)
      cubicTo(18f * s, 4.7f * s, 15.3f * s, 2f * s, 12f * s, 2f * s)
      cubicTo(8.7f * s, 2f * s, 6f * s, 4.7f * s, 6f * s, 8f * s)
      cubicTo(6f * s, 15f * s, 3f * s, 17f * s, 3f * s, 17f * s)
      lineTo(21f * s, 17f * s)
      cubicTo(21f * s, 17f * s, 18f * s, 15f * s, 18f * s, 8f * s)
    }
    drawPath(p, color, style = st)
    val clapper = Path().apply {
      moveTo(13.7f * s, 21f * s)
      cubicTo(13.2f * s, 21.8f * s, 10.8f * s, 21.8f * s, 10.3f * s, 21f * s)
    }
    drawPath(clapper, color, style = st)
  }
}

@Composable
private fun ChannelLucideBellOff(color: Color, size: Dp, description: String) {
  Canvas(
    modifier = Modifier
      .size(size)
      .semantics { contentDescription = description },
  ) {
    val s = this.size.width / 24f
    val st = Stroke(width = 1.9f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val p = Path().apply {
      moveTo(8.7f * s, 3.2f * s)
      cubicTo(9.7f * s, 2.4f * s, 10.8f * s, 2f * s, 12f * s, 2f * s)
      cubicTo(15.3f * s, 2f * s, 18f * s, 4.7f * s, 18f * s, 8f * s)
      cubicTo(18f * s, 10.2f * s, 18.6f * s, 12.1f * s, 19.3f * s, 13.7f * s)
      moveTo(6.3f * s, 6.3f * s)
      cubicTo(6.1f * s, 6.9f * s, 6f * s, 7.4f * s, 6f * s, 8f * s)
      cubicTo(6f * s, 15f * s, 3f * s, 17f * s, 3f * s, 17f * s)
      lineTo(17f * s, 17f * s)
    }
    drawPath(p, color, style = st)
    drawLine(color, Offset(2f * s, 2f * s), Offset(22f * s, 22f * s), strokeWidth = st.width, cap = StrokeCap.Round)
  }
}

@Composable
private fun ChannelLucidePaperclip(color: Color, size: Dp, description: String) {
  Canvas(
    modifier = Modifier
      .size(size)
      .semantics { contentDescription = description },
  ) {
    val s = this.size.width / 24f
    val st = Stroke(width = 1.9f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val p = Path().apply {
      moveTo(21.44f * s, 11.05f * s)
      lineTo(12.25f * s, 20.24f * s)
      cubicTo(9.9f * s, 22.6f * s, 6.1f * s, 22.6f * s, 3.76f * s, 20.24f * s)
      cubicTo(1.41f * s, 17.9f * s, 1.41f * s, 14.1f * s, 3.76f * s, 11.76f * s)
      lineTo(12.95f * s, 2.57f * s)
      cubicTo(14.5f * s, 1.0f * s, 17.05f * s, 1.0f * s, 18.6f * s, 2.57f * s)
      cubicTo(20.17f * s, 4.13f * s, 20.17f * s, 6.66f * s, 18.6f * s, 8.23f * s)
      lineTo(9.41f * s, 17.41f * s)
      cubicTo(8.63f * s, 18.2f * s, 7.36f * s, 18.2f * s, 6.58f * s, 17.41f * s)
      cubicTo(5.8f * s, 16.63f * s, 5.8f * s, 15.36f * s, 6.58f * s, 14.58f * s)
      lineTo(15.07f * s, 6.1f * s)
    }
    drawPath(p, color, style = st)
  }
}

@Composable
private fun ChannelLucideMic(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.width / 24f
    val st = Stroke(width = 2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawRoundRect(
      color = color,
      topLeft = Offset(9f * s, 2f * s),
      size = Size(6f * s, 11f * s),
      cornerRadius = CornerRadius(3f * s, 3f * s),
      style = st,
    )
    val arc = Path().apply {
      moveTo(5f * s, 11f * s)
      cubicTo(5f * s, 15f * s, 8.1f * s, 18f * s, 12f * s, 18f * s)
      cubicTo(15.9f * s, 18f * s, 19f * s, 15f * s, 19f * s, 11f * s)
    }
    drawPath(arc, color, style = st)
    drawLine(color, Offset(12f * s, 18f * s), Offset(12f * s, 22f * s), strokeWidth = st.width, cap = StrokeCap.Round)
  }
}

@Composable
private fun ChannelLucideSend(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.width / 24f
    val st = Stroke(width = 2f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val p = Path().apply {
      moveTo(22f * s, 2f * s)
      lineTo(11f * s, 13f * s)
      moveTo(22f * s, 2f * s)
      lineTo(15f * s, 22f * s)
      lineTo(11f * s, 13f * s)
      lineTo(2f * s, 9f * s)
      close()
    }
    drawPath(p, color, style = st)
  }
}

@Composable
private fun ChannelLucideChevronDown(color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.width / 24f
    val st = Stroke(width = 2.1f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val p = Path().apply {
      moveTo(6f * s, 9f * s)
      lineTo(12f * s, 15f * s)
      lineTo(18f * s, 9f * s)
    }
    drawPath(p, color, style = st)
  }
}

@Composable
private fun ChannelLucidePlayPause(isPlaying: Boolean, color: Color, size: Dp) {
  Canvas(modifier = Modifier.size(size)) {
    val s = this.size.width / 24f
    if (isPlaying) {
      drawRoundRect(color, Offset(6f * s, 4f * s), Size(4f * s, 16f * s), CornerRadius(1f * s, 1f * s))
      drawRoundRect(color, Offset(14f * s, 4f * s), Size(4f * s, 16f * s), CornerRadius(1f * s, 1f * s))
    } else {
      val p = Path().apply {
        moveTo(6f * s, 4f * s)
        lineTo(20f * s, 12f * s)
        lineTo(6f * s, 20f * s)
        close()
      }
      drawPath(p, color)
    }
  }
}
