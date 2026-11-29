// The one chat surface a non-native backend owns: a tool it may not run without the owner's word.
// The choices are the engine's own tokens, so an engine that adds one shows up here without a
// second vocabulary; only the four Hermes knows have copy of their own.

package com.pusios.pots.ui.chat.composables

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.pusios.pots.data.BackendApprovalRequest
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.backend_approval_allow_always
import pots.composeapp.generated.resources.backend_approval_allow_once
import pots.composeapp.generated.resources.backend_approval_allow_session
import pots.composeapp.generated.resources.backend_approval_deny
import pots.composeapp.generated.resources.backend_approval_title

@Composable
fun BackendApprovalDialog(
    request: BackendApprovalRequest,
    onRespond: (requestId: String, choice: String) -> Unit,
) {
    val allow = request.choices.filterNot { it == DENY }
    val deny = request.choices.firstOrNull { it == DENY }
    // Dismissing without a word is a denial: the run is blocked until this is answered, and a
    // dialog that just vanished would leave the user waiting on a turn nobody can finish. With no
    // deny choice in the set, closing does nothing — the owner has to pick one of the answers.
    val dismiss: () -> Unit = { deny?.let { onRespond(request.requestId, it) } }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(Res.string.backend_approval_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectionContainer {
                    Text(
                        text = request.command,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                if (request.description.isNotBlank()) {
                    Text(request.description, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                allow.forEach { choice ->
                    TextButton(
                        onClick = { onRespond(request.requestId, choice) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(choiceLabel(choice))
                    }
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = dismiss,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(Res.string.backend_approval_deny))
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** The four choices Hermes sends; anything else is shown as the engine named it. */
@Composable
private fun choiceLabel(choice: String): String = when (choice) {
    "once" -> stringResource(Res.string.backend_approval_allow_once)
    "session" -> stringResource(Res.string.backend_approval_allow_session)
    "always" -> stringResource(Res.string.backend_approval_allow_always)
    else -> choice
}

private const val DENY = "deny"
