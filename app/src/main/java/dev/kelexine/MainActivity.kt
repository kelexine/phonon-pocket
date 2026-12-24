// Author: kelexine <https://github.com/kelexine>
// Purpose: Edge-to-edge MainActivity with adaptive NavigationBar/NavigationRail, mic permission flow, and lifecycle audio release.

package dev.kelexine

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.kelexine.benchmark.shareBenchmarkHistory
import dev.kelexine.ui.screens.LabScreen
import dev.kelexine.ui.screens.ModelsScreen
import dev.kelexine.ui.screens.SettingsPage
import dev.kelexine.ui.screens.SettingsScreen
import dev.kelexine.ui.screens.TtsStudioScreen
import dev.kelexine.ui.screens.VoiceChatScreen
import dev.kelexine.ui.theme.PhononPocketTheme
import dev.kelexine.update.UpdateAboutSection
import dev.kelexine.update.UpdateDialogHost
import dev.kelexine.update.UpdateViewModel
import dev.kelexine.viewmodel.PhononViewModel

enum class PhononDestination(
  val route: String,
  val labelRes: Int,
  val icon: ImageVector,
  val testTag: String,
) {
  VOICE_CHAT("voice_chat", R.string.nav_voice_chat, Icons.Default.Mic, "nav_voice_chat"),
  TTS_STUDIO("tts_studio", R.string.nav_system_tts, Icons.Default.RecordVoiceOver, "nav_tts_studio"),
  MODELS("models", R.string.nav_models, Icons.Default.CloudDownload, "nav_models"),
  LAB("lab", R.string.nav_lab, Icons.Default.Speed, "nav_lab"),
  SETTINGS("settings", R.string.nav_settings, Icons.Default.Settings, "nav_settings"),
}

class MainActivity : ComponentActivity() {
  private val viewModel: PhononViewModel by viewModels()
  private val updateViewModel: UpdateViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      PhononPocketTheme(darkTheme = true) {
        PhononPocketApp(
          viewModel = viewModel,
          shouldShowMicRationale = {
            ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)
          },
          onOpenAndroidTtsSettings = { openSystemTtsSettings() },
          updateViewModel = updateViewModel,
        )
        UpdateDialogHost(updateViewModel)
      }
    }
  }

  private fun openSystemTtsSettings() {
    val ttsIntent = Intent("com.android.settings.TTS_SETTINGS")
    runCatching { startActivity(ttsIntent) }.onFailure {
      runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }
  }
}

@Composable
fun PhononPocketApp(
  viewModel: PhononViewModel,
  shouldShowMicRationale: () -> Boolean,
  onOpenAndroidTtsSettings: () -> Unit,
  updateViewModel: UpdateViewModel,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  var currentDestination by rememberSaveable { mutableStateOf(PhononDestination.VOICE_CHAT) }
  var settingsPage by rememberSaveable { mutableStateOf(SettingsPage.HOME) }
  val lifecycleOwner = LocalLifecycleOwner.current
  val context = LocalContext.current

  val micPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
  ) { granted ->
    val permanentlyDenied = !granted && !shouldShowMicRationale()
    viewModel.onMicPermissionResult(granted = granted, permanentlyDenied = permanentlyDenied)
  }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_STOP) {
        viewModel.onAppBackgrounded()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
    }
  }

  // Back: Settings subpage -> Settings home -> Voice Chat; any other tab -> Voice Chat.
  BackHandler(
    enabled = currentDestination != PhononDestination.VOICE_CHAT ||
      (currentDestination == PhononDestination.SETTINGS && settingsPage != SettingsPage.HOME),
  ) {
    if (currentDestination == PhononDestination.SETTINGS && settingsPage != SettingsPage.HOME) {
      settingsPage = SettingsPage.HOME
    } else {
      currentDestination = PhononDestination.VOICE_CHAT
    }
  }

  val requestMicAction: () -> Unit = {
    if (uiState.micPermissionPermanentlyDenied) {
      val settingsIntent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        android.net.Uri.fromParts("package", context.packageName, null),
      )
      runCatching { context.startActivity(settingsIntent) }
    } else {
      micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }
  }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val useRail = maxWidth >= 600.dp

    Scaffold(
      contentWindowInsets = WindowInsets.safeDrawing,
      containerColor = MaterialTheme.colorScheme.background,
      bottomBar = {
        if (!useRail) {
          NavigationBar(
            containerColor = MaterialTheme.colorScheme.surface,
            modifier = Modifier.testTag("phonon_bottom_nav"),
          ) {
            PhononDestination.entries.forEach { dest ->
              val label = stringResource(dest.labelRes)
              NavigationBarItem(
                selected = currentDestination == dest,
                onClick = {
                  if (currentDestination != dest) settingsPage = SettingsPage.HOME
                  currentDestination = dest
                },
                icon = { Icon(dest.icon, contentDescription = label) },
                label = { Text(label) },
                modifier = Modifier.testTag(dest.testTag),
              )
            }
          }
        }
      },
    ) { innerPadding ->
      Row(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding),
      ) {
        if (useRail) {
          NavigationRail(
            containerColor = MaterialTheme.colorScheme.surface,
            modifier = Modifier
              .fillMaxHeight()
              .testTag("phonon_nav_rail"),
          ) {
            PhononDestination.entries.forEach { dest ->
              val label = stringResource(dest.labelRes)
              NavigationRailItem(
                selected = currentDestination == dest,
                onClick = {
                  if (currentDestination != dest) settingsPage = SettingsPage.HOME
                  currentDestination = dest
                },
                icon = { Icon(dest.icon, contentDescription = label) },
                label = { Text(label) },
                modifier = Modifier.testTag(dest.testTag),
              )
            }
          }
        }

        Box(
          modifier = Modifier.fillMaxSize(),
          contentAlignment = Alignment.TopCenter,
        ) {
          when (currentDestination) {
            PhononDestination.VOICE_CHAT -> VoiceChatScreen(
              state = uiState,
              onPushToTalk = {
                if (!uiState.micPermissionGranted) {
                  requestMicAction()
                } else {
                  viewModel.onPushToTalkAction()
                }
              },
              onCancelTurn = { viewModel.cancelActiveTurn() },
              onSendTyped = { viewModel.sendTypedMessage(it) },
              onClearChat = { viewModel.clearConversation() },
              onRequestMicPermission = requestMicAction,
              onNavigateToModels = { currentDestination = PhononDestination.MODELS },
              onDismissBanner = { viewModel.dismissStatusBanner() },
            )

            PhononDestination.TTS_STUDIO -> TtsStudioScreen(
              state = uiState,
              onSelectVoice = { viewModel.selectVoice(it) },
              onSpeakPreview = { text, voice -> viewModel.speakPreview(text, voice) },
              onCancelPreview = { viewModel.cancelPreviewSpeech() },
              onRewritePreview = { viewModel.rewritePronunciationPreview(it) },
              onOpenAndroidTtsSettings = onOpenAndroidTtsSettings,
              onPreloadTts = { viewModel.preloadTts() },
              onUnloadEngines = { viewModel.unloadEngines() },
              onToggleKeepHot = { viewModel.setKeepEnginesHot(it) },
              onDismissBanner = { viewModel.dismissStatusBanner() },
            )

            PhononDestination.MODELS -> ModelsScreen(
              state = uiState,
              onStartOrResume = { id, force -> viewModel.startOrResumeDownload(id, force) },
              onPauseDownload = { viewModel.pauseDownload(it) },
              onDeleteModel = { viewModel.deleteModel(it) },
              onRefreshModels = { viewModel.refreshModelsAndStorage() },
              onSaveHfToken = { viewModel.saveHfToken(it) },
              onDeleteHfToken = { viewModel.deleteHfToken() },
              onPreloadTts = { viewModel.preloadTts() },
              onPreloadStt = { viewModel.preloadStt() },
              onSelectTtsModel = { viewModel.selectActiveTtsModel(it) },
            )

            PhononDestination.LAB -> LabScreen(
              state = uiState,
              onRunBenchmark = { viewModel.runOnDeviceBenchmark(it) },
              onRunMatrix = { viewModel.runTtsModelMatrix(it) },
              onCancelMatrix = { viewModel.cancelTtsModelMatrix() },
              onShareHistory = {
                shareBenchmarkHistory(context, uiState.benchmarkHistory).onFailure { error ->
                  viewModel.reportBenchmarkHistoryFailure(
                    "Could not share benchmark history: ${error.message ?: "unknown error"}",
                  )
                }
              },
            )

            PhononDestination.SETTINGS -> SettingsScreen(
              state = uiState,
              page = settingsPage,
              onOpenPage = { settingsPage = it },
              onBack = { settingsPage = SettingsPage.HOME },
              onSaveLlmConfig = { viewModel.saveLlmConfig(it) },
              onSaveApiKey = { provider, key -> viewModel.saveProviderApiKey(provider, key) },
              onDeleteApiKey = { provider -> viewModel.deleteProviderApiKey(provider) },
              aboutUpdateSection = { UpdateAboutSection(updateViewModel) },
            )
          }
        }
      }
    }
  }
}
