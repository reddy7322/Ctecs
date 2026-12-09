package com.example.ui.admin

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CtecsTheme

/**
 * Passcode-only Admin Login screen.
 *
 * Strict requirements enforced:
 * - Single passcode input + compact Login button only.
 * - Zero username, email, phone, admin registration, initial passcode setup, or recovery UI.
 * - Passcode buffer is cleared immediately upon submission and on screen exit.
 */
@Composable
fun AdminLoginScreen(
  uiState: AdminDashboardUiState,
  onLogin: (String) -> Unit,
  onClearError: () -> Unit,
  onBack: () -> Unit,
) {
  val c = CtecsTheme.colors
  var passcode by remember { mutableStateOf("") }
  var showPasscode by remember { mutableStateOf(false) }

  DisposableEffect(Unit) {
    onDispose {
      passcode = ""
    }
  }

  fun submit() {
    if (uiState.isLoggingIn) return
    val value = passcode
    passcode = ""
    onLogin(value)
  }

  Column(
    modifier = Modifier
      .fillMaxSize()
      .background(c.background)
      .statusBarsPadding()
      .navigationBarsPadding()
      .imePadding()
      .testTag("admin_login_screen"),
  ) {
    // Minimal header
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      IconButton(
        onClick = onBack,
        modifier = Modifier.testTag("admin_login_back"),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
          contentDescription = "Back",
          tint = c.textPrimary,
          modifier = Modifier.size(20.dp),
        )
      }
      Text(
        text = "Admin",
        color = c.textPrimary,
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
      )
    }

    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(horizontal = 20.dp),
      contentAlignment = Alignment.Center,
    ) {
      Surface(
        modifier = Modifier
          .fillMaxWidth()
          .widthIn(max = 380.dp),
        shape = RoundedCornerShape(14.dp),
        color = c.surface,
        border = BorderStroke(1.dp, c.subtleSeparator),
      ) {
        Column(
          modifier = Modifier.padding(18.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = Icons.Outlined.AdminPanelSettings,
              contentDescription = null,
              tint = c.accent,
              modifier = Modifier.size(20.dp),
            )
            Text(
              text = "Admin Access",
              color = c.textPrimary,
              fontSize = 16.sp,
              fontWeight = FontWeight.SemiBold,
            )
          }

          OutlinedTextField(
            value = passcode,
            onValueChange = {
              passcode = it.take(128)
              if (uiState.loginError != null) onClearError()
            },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("admin_passcode_input"),
            label = { Text("Passcode", fontSize = 12.sp) },
            singleLine = true,
            enabled = !uiState.isLoggingIn,
            leadingIcon = {
              Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = null,
                tint = c.textSecondary,
                modifier = Modifier.size(16.dp),
              )
            },
            trailingIcon = {
              IconButton(onClick = { showPasscode = !showPasscode }) {
                Icon(
                  imageVector = if (showPasscode) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                  contentDescription = if (showPasscode) "Hide passcode" else "Show passcode",
                  tint = c.textSecondary,
                  modifier = Modifier.size(16.dp),
                )
              }
            },
            visualTransformation = if (showPasscode) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
              keyboardType = KeyboardType.Password,
              imeAction = ImeAction.Done,
              autoCorrectEnabled = false,
            ),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            shape = RoundedCornerShape(10.dp),
            colors = OutlinedTextFieldDefaults.colors(
              focusedBorderColor = c.accent,
              unfocusedBorderColor = c.subtleSeparator,
              focusedTextColor = c.textPrimary,
              unfocusedTextColor = c.textPrimary,
              focusedLabelColor = c.accent,
              unfocusedLabelColor = c.textSecondary,
              cursorColor = c.accent,
            ),
          )

          AnimatedVisibility(
            visible = !uiState.loginError.isNullOrBlank(),
            enter = fadeIn(),
            exit = fadeOut(),
          ) {
            Text(
              text = uiState.loginError.orEmpty(),
              color = c.error,
              fontSize = 12.sp,
              lineHeight = 16.sp,
              modifier = Modifier.testTag("admin_login_error"),
            )
          }

          if (!uiState.isBackendConfigured) {
            Text(
              text = "Backend keys not linked in this local build.",
              color = c.textMuted,
              fontSize = 11.sp,
              modifier = Modifier.testTag("admin_backend_unconfigured_note"),
            )
          }

          Button(
            onClick = { submit() },
            enabled = !uiState.isLoggingIn && passcode.isNotBlank(),
            modifier = Modifier
              .fillMaxWidth()
              .height(42.dp)
              .testTag("admin_login_button"),
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(
              containerColor = c.accent,
              contentColor = c.onAccent,
              disabledContainerColor = c.accent.copy(alpha = 0.35f),
              disabledContentColor = c.onAccent.copy(alpha = 0.7f),
            ),
          ) {
            if (uiState.isLoggingIn) {
              CircularProgressIndicator(
                color = c.onAccent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp),
              )
            } else {
              Text(
                text = "Login",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
        }
      }
    }
    Spacer(modifier = Modifier.height(8.dp))
  }
}
