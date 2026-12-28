// The chat half of AdbGate: one dialog for the ADB actions that change a device. The gate blocks
// the tool for up to two minutes waiting for this answer; closing the dialog without a word is a
// denial, because the tool is waiting and a vanished dialog would only turn into a silent timeout.

package com.pusios.pots.ui.chat.composables

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import com.pusios.pots.adb.AdbConfirmRequest
import org.jetbrains.compose.resources.stringResource
import pots.composeapp.generated.resources.Res
import pots.composeapp.generated.resources.adb_confirm_allow
import pots.composeapp.generated.resources.adb_confirm_deny
import pots.composeapp.generated.resources.adb_confirm_title
import pots.composeapp.generated.resources.adb_confirm_tool

@Composable
fun AdbConfirmDialog(
    request: AdbConfirmRequest,
    onRespond: (requestId: String, allowed: Boolean) -> Unit,
) {
    val deny: () -> Unit = { onRespond(request.id, false) }
    AlertDialog(
        onDismissRequest = deny,
        title = { Text(stringResource(Res.string.adb_confirm_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(Res.string.adb_confirm_tool, request.tool),
                    style = MaterialTheme.typography.labelLarge,
                )
                SelectionContainer {
                    Text(
                        text = request.summary,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onRespond(request.id, true) },
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(Res.string.adb_confirm_allow))
            }
        },
        dismissButton = {
            TextButton(
                onClick = deny,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(stringResource(Res.string.adb_confirm_deny))
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}
