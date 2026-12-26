package io.github.al0new0lf.carscanner.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.carscanner.ui.ConsoleLine
import io.github.al0new0lf.carscanner.ui.asString

private val QUICK_COMMANDS = listOf("ATRV", "ATDP", "ATI", "0100", "0101", "0902")

/**
 * Developer console: send raw AT / OBD commands and see the adapter's raw reply. [onSend] returns false
 * for a command that changes the car, which it only sends once the user has confirmed it.
 */
@Composable
fun ConsoleScreen(
    lines: List<ConsoleLine>,
    busy: Boolean,
    onSend: (command: String, confirmed: Boolean) -> Boolean,
    modifier: Modifier = Modifier,
) {
    var input by rememberSaveable { mutableStateOf("") }
    var confirming by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) listState.animateScrollToItem(lines.lastIndex)
    }

    fun send(confirmed: Boolean = false) {
        if (input.isBlank()) return
        confirming = !onSend(input, confirmed)
        // Otherwise it stays in the field, to correct it after cancelling.
        if (!confirming) input = ""
    }

    // Commands and replies read left to right in every language; hints and buttons follow the user's.
    val userDirection = LocalLayoutDirection.current

    Column(modifier.imePadding()) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (lines.isEmpty()) {
                    item {
                        CompositionLocalProvider(LocalLayoutDirection provides userDirection) {
                            Text(
                                stringResource(R.string.console_hint),
                                modifier = Modifier.fillMaxWidth(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                items(lines) { line ->
                    Text(
                        line.text.asString(),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodyMedium,
                        color = when (line.kind) {
                            ConsoleLine.Kind.Sent -> MaterialTheme.colorScheme.primary
                            ConsoleLine.Kind.Reply -> MaterialTheme.colorScheme.onSurface
                            ConsoleLine.Kind.Error -> MaterialTheme.colorScheme.error
                        },
                    )
                }
            }

            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QUICK_COMMANDS.forEach { command ->
                    AssistChip(onClick = { onSend(command, false) }, enabled = !busy, label = { Text(command) })
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = {
                        CompositionLocalProvider(LocalLayoutDirection provides userDirection) {
                            Text(stringResource(R.string.console_input_hint))
                        }
                    },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Send,
                    ),
                    keyboardActions = KeyboardActions(onSend = { send() }),
                )
            }
            Button(onClick = { send() }, enabled = !busy && input.isNotBlank()) {
                Text(stringResource(R.string.console_send))
            }
        }
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.console_confirm_title)) },
            text = { Text(stringResource(R.string.console_confirm_text, ltr(input.trim().uppercase()))) },
            confirmButton = {
                TextButton(onClick = { send(confirmed = true) }) { Text(stringResource(R.string.console_send)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.console_cancel)) }
            },
        )
    }
}
