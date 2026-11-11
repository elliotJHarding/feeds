package com.harding.feeds.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harding.feeds.ui.TIME_FORMAT
import java.time.LocalTime

/**
 * Bedtime and wake time: the window that makes a nap night sleep. A nap that starts inside it
 * takes the night colour on the timeline, and its total shows apart from the day's naps.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NightWindowScreen(vm: NightWindowViewModel, onBack: () -> Unit) {
    val window by vm.window.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<NightEnd?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Night") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "A nap that starts between bedtime and wake time counts as night sleep. " +
                    "Both phones use the same times.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TimeRow("Bedtime", window.bedtime, enabled = !vm.saving) { editing = NightEnd.BEDTIME }
            TimeRow("Wake time", window.wake, enabled = !vm.saving) { editing = NightEnd.WAKE }
            vm.error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }

    editing?.let { end ->
        TimeDialog(
            title = end.label,
            initial = if (end == NightEnd.BEDTIME) window.bedtime else window.wake,
            onDismiss = { editing = null },
            onConfirm = { time ->
                editing = null
                if (end == NightEnd.BEDTIME) vm.setBedtime(time) else vm.setWake(time)
            },
        )
    }
}

private enum class NightEnd(val label: String) { BEDTIME("Bedtime"), WAKE("Wake time") }

@Composable
private fun TimeRow(label: String, time: LocalTime, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(time.format(TIME_FORMAT), style = MaterialTheme.typography.titleLarge)
        }
    }
}

/** Material 3 1.3 has the picker but no picker dialog, so an alert dialog carries it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(
    title: String,
    initial: LocalTime,
    onDismiss: () -> Unit,
    onConfirm: (LocalTime) -> Unit,
) {
    val state = rememberTimePickerState(initial.hour, initial.minute, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { TimePicker(state) },
        confirmButton = {
            TextButton(onClick = { onConfirm(LocalTime.of(state.hour, state.minute)) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
