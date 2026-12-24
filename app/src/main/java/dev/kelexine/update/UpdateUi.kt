// Author: kelexine <https://github.com/kelexine>
// Purpose: Update dialog and the About-page update section with clickable version check.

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
import androidx.compose.material3.Surface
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
fun UpdateAboutSection(viewModel: UpdateViewModel) {
  val state by viewModel.state.collectAsStateWithLifecycle()
  val autoCheck by viewModel.autoCheck.collectAsStateWithLifecycle()

  Card(modifier = Modifier.fillMaxWidth().testTag("app_update_card")) {
    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text("App updates", style = MaterialTheme.typography.titleMedium)
      VersionCheckRow(
        installedVersion = viewModel.installedVersion,
        isChecking = state is UpdateState.Checking,
        onCheck = { viewModel.check() },
      )
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("Check when app opens (contacts GitHub)")
        Switch(checked = autoCheck, onCheckedChange = viewModel::setAutoCheck)
      }
      UpdateStatusMessage(state)
    }
  }
}

@Composable
private fun VersionCheckRow(
  installedVersion: String,
  isChecking: Boolean,
  onCheck: () -> Unit,
) {
  Surface(
    onClick = onCheck,
    enabled = !isChecking,
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surfaceVariant,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("about_version_button"),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "Version",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = installedVersion,
          style = MaterialTheme.typography.titleSmall,
        )
      }
      Text(
        text = if (isChecking) "Checking…" else "Tap to check",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
      )
    }
  }
}

@Composable
private fun UpdateStatusMessage(state: UpdateState) {
  when (state) {
    UpdateState.Checking -> Text("Checking for updates…")
    UpdateState.UpToDate -> Text("You have the latest version.")
    is UpdateState.Available -> Text(
      "Update ${state.release.tag} is available.",
      color = MaterialTheme.colorScheme.primary,
    )
    is UpdateState.Failed -> Text(state.message, color = MaterialTheme.colorScheme.error)
    else -> Unit
  }
}
