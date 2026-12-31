package telefam.company.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun DesktopVerifyE2eeScreen(
  peerName: String,
  state: DesktopE2eeVerificationResult,
  accentColor: Color,
  onClose: () -> Unit,
  onRetry: () -> Unit,
  onToast: (String) -> Unit,
) {
  val clipboard = LocalClipboardManager.current
  var manualInput by remember { mutableStateOf("") }
  var matchStatus by remember { mutableStateOf<Boolean?>(null) }

  Surface(
    color = MaterialTheme.colorScheme.background,
    modifier = Modifier.fillMaxSize(),
  ) {
    Column(modifier = Modifier.fillMaxSize()) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Surface(
          onClick = onClose,
          shape = CircleShape,
          color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
          modifier = Modifier.size(40.dp),
        ) {
          Box(contentAlignment = Alignment.Center) {
            DesktopChatVectorIcon(DesktopChatSvg.BACK, MaterialTheme.colorScheme.onSurface, 18.dp)
          }
        }
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Verify E2EE",
            fontWeight = FontWeight.Bold,
            fontSize = 17.sp,
            color = MaterialTheme.colorScheme.onBackground,
          )
          if (peerName.isNotBlank()) {
            Text(
              text = peerName,
              fontSize = 12.5.sp,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }

      Box(
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth(),
        contentAlignment = Alignment.Center,
      ) {
        when (state) {
          DesktopE2eeVerificationResult.Loading -> {
            Column(
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              CircularProgressIndicator(color = accentColor, strokeWidth = 2.5.dp)
              Text(
                text = "Loading safety number...",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.5.sp,
              )
            }
          }

          DesktopE2eeVerificationResult.NotStarted -> {
            Surface(
              shape = RoundedCornerShape(20.dp),
              color = MaterialTheme.colorScheme.surface,
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
              modifier = Modifier.widthIn(max = 380.dp).padding(24.dp),
            ) {
              Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                DesktopChatVectorIcon(DesktopChatSvg.SHIELD_LOCK, accentColor, 34.dp)
                Text(
                  text = "Start a conversation first",
                  fontWeight = FontWeight.Bold,
                  fontSize = 16.sp,
                  textAlign = TextAlign.Center,
                )
                Button(
                  onClick = onClose,
                  colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                ) {
                  Text("Back to chat", color = Color.White)
                }
              }
            }
          }

          is DesktopE2eeVerificationResult.Error -> {
            Surface(
              shape = RoundedCornerShape(20.dp),
              color = MaterialTheme.colorScheme.surface,
              border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
              modifier = Modifier.widthIn(max = 380.dp).padding(24.dp),
            ) {
              Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
              ) {
                DesktopChatVectorIcon(DesktopChatSvg.SHIELD_LOCK, DesktopCrimson, 32.dp)
                Text(
                  text = state.message,
                  color = MaterialTheme.colorScheme.onSurface,
                  fontSize = 13.5.sp,
                  textAlign = TextAlign.Center,
                )
                Button(
                  onClick = onRetry,
                  colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                ) {
                  Text("Retry", color = Color.White)
                }
              }
            }
          }

          is DesktopE2eeVerificationResult.Ready -> {
            val fp = state.fingerprint
            Column(
              modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
              Surface(
                shape = CircleShape,
                color = accentColor.copy(alpha = 0.14f),
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  DesktopChatVectorIcon(DesktopChatSvg.SHIELD_LOCK, accentColor, 15.dp)
                  Text(
                    text = fp.protocolLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = accentColor,
                  )
                }
              }

              Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Column(
                  modifier = Modifier.padding(18.dp),
                  verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  fp.groups.chunked(4).forEach { rowGroups ->
                    Row(
                      modifier = Modifier.fillMaxWidth(),
                      horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                      rowGroups.forEach { group ->
                        Text(
                          text = group,
                          fontFamily = FontFamily.Monospace,
                          fontWeight = FontWeight.Bold,
                          fontSize = 16.sp,
                          color = MaterialTheme.colorScheme.onSurface,
                        )
                      }
                    }
                  }
                }
              }

              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                OutlinedButton(
                  onClick = {
                    clipboard.setText(AnnotatedString(fp.fullDigits))
                    onToast("Safety number copied")
                  },
                  modifier = Modifier.weight(1f),
                ) {
                  Text("Copy numbers")
                }
                OutlinedButton(
                  onClick = {
                    clipboard.setText(AnnotatedString(fp.qrPayload))
                    onToast("Verification code copied")
                  },
                  modifier = Modifier.weight(1f),
                ) {
                  Text("Copy code")
                }
              }

              Spacer(modifier = Modifier.height(4.dp))
              OutlinedTextField(
                value = manualInput,
                onValueChange = {
                  manualInput = it
                  matchStatus = null
                },
                label = { Text("Paste safety number or code") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
              )
              Button(
                onClick = { matchStatus = fp.matchesInput(manualInput) },
                enabled = manualInput.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Text("Check match", color = Color.White)
              }

              val status = matchStatus
              if (status != null) {
                Surface(
                  shape = RoundedCornerShape(12.dp),
                  color = if (status) Color(0xFF16A34A).copy(alpha = 0.14f) else DesktopCrimson.copy(alpha = 0.14f),
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  Text(
                    text = if (status) "Verified match" else "Codes do not match",
                    color = if (status) Color(0xFF15803D) else DesktopCrimson,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(12.dp),
                  )
                }
              }
            }
          }
        }
      }
    }
  }
}
