// Author: kelexine <https://github.com/kelexine>
// Purpose: Update dialog and the Lab & Config card.

package dev.kelexine.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Runs the launch check and shows a dialog while there is an update to act on. */
@Composable
fun UpdateDialogHost(viewModel: UpdateViewModel) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  LaunchedEffect(Unit) { viewModel.checkOnLaunch() }

  when (val current = state) {
    is UpdateState.Available -> UpdateDialog(
      title = "Update ${current.release.tag} available",
      body = "You have ${viewModel.installedVersion}. Download size: " +
        "${current.release.apkSizeBytes / (1024 * 1024)} MB.",
      confirm = "Download",
      onConfirm = { viewModel.download(current.release) },
      onDismiss = viewModel::dismiss,
    )
    is UpdateState.Downloading -> AlertDialog(
      onDismissRequest = {},
      title = { Text("Downloading ${current.release.tag}") },
      text = { LinearProgressIndicator(progress = { current.progress }, modifier = Modifier.fillMaxWidth()) },
      confirmButton = {},
      dismissButton = { TextButton(onClick = viewModel::dismiss) { Text("Cancel") } },
    )
    is UpdateState.Ready -> UpdateDialog(
      title = "Ready to install",
      body = "The download passed its checksum. If Android asks you to allow installs, " +
        "allow it, return here and tap Install again.",
      confirm = "Install",
      onConfirm = { viewModel.install(current.apk) },
      onDismiss = viewModel::dismiss,
    )
    else -> Unit
  }
}

@Composable
private fun UpdateDialog(
  title: String,
  body: String,
  confirm: String,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(body) },
    confirmButton = { Button(onClick = onConfirm) { Text(confirm) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Later") } },
  )
}

@Composable
fun UpdateSettingsCard(viewModel: UpdateViewModel) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val autoCheck by viewModel.autoCheck.collectAsStateWithLifecycle()

  Card(modifier = Modifier.fillMaxWidth().testTag("app_update_card")) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text("App updates", style = MaterialTheme.typography.titleMedium)
      Text("Installed: ${viewModel.installedVersion}", style = MaterialTheme.typography.bodySmall)
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("Check when app opens (contacts GitHub)")
        Switch(checked = autoCheck, onCheckedChange = viewModel::setAutoCheck)
      }
      Button(onClick = { viewModel.check() }, enabled = state !is UpdateState.Checking) {
        Text(if (state is UpdateState.Checking) "Checking…" else "Check for updates")
      }
      when (val current = state) {
        UpdateState.UpToDate -> Text("You have the latest version.")
        is UpdateState.Failed -> Text(current.message, color = MaterialTheme.colorScheme.error)
        else -> Unit
      }
    }
  }
}
