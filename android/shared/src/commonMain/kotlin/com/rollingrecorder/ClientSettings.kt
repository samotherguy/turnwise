package com.rollingrecorder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Settings for an app that is only a client to the server (iOS): where the server is, power, and the server's own settings. */
@Composable
fun ClientSettingsScreen(
    api: Backend, prefs: Prefs, padding: PaddingValues, onServerChanged: (String) -> Unit,
    extra: (@Composable () -> Unit)? = null,
) {
    var address by remember { mutableStateOf(prefs.turnwiseUrl) }
    var saved by remember { mutableStateOf(prefs.turnwiseUrl) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { PageTitle("Settings") }
        item {
            Panel {
                SectionTitle("Server")
                OutlinedTextField(
                    address, { address = it.trim() }, label = { Text("Turnwise address") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Your Tailscale Serve address. This $thisDevice must be on the tailnet.", style = MaterialTheme.typography.bodySmall)
                if (address.trimEnd('/') != saved) TextButton(onClick = {
                    saved = address.trimEnd('/')
                    prefs.turnwiseUrl = saved
                    onServerChanged(saved)
                }) { Text("Use this address", color = Green) }
            }
        }
        extra?.let { item { it() } }
        item { PowerPanel(prefs) }
        item { ServerPanels(api, reload = saved.hashCode()) }
    }
}
