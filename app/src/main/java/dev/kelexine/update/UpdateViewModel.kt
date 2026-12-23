// Author: kelexine <https://github.com/kelexine>
// Purpose: Update check, download, and install state, kept separate from the speech ViewModel.

package dev.kelexine.update

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.kelexine.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

sealed interface UpdateState {
  data object Idle : UpdateState
  data object Checking : UpdateState
  data object UpToDate : UpdateState
  data class Available(val release: ReleaseInfo) : UpdateState
  data class Downloading(val release: ReleaseInfo, val progress: Float) : UpdateState
  data class Ready(val release: ReleaseInfo, val apk: File) : UpdateState
  data class Failed(val message: String) : UpdateState
}

class UpdateViewModel(application: Application) : AndroidViewModel(application) {
  private val context = application.applicationContext
  private val preferences = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
  private val repository = UpdateRepository(File(context.cacheDir, "updates"))
  private var job: Job? = null
  private var launchJob: Job? = null
  private var launchCheckRequested = false

  private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
  val state: StateFlow<UpdateState> = _state.asStateFlow()

  private val _autoCheck = MutableStateFlow(preferences.getBoolean(KEY_AUTO, true))
  val autoCheck: StateFlow<Boolean> = _autoCheck.asStateFlow()

  val installedVersion: String = BuildConfig.VERSION_NAME

  fun setAutoCheck(enabled: Boolean) {
    preferences.edit().putBoolean(KEY_AUTO, enabled).apply()
    _autoCheck.value = enabled
    if (!enabled) launchJob?.cancel()
  }

  /**
   * One quiet check per app opening, made as soon as there is a validated connection.
   * Debug builds are signed differently, so they are skipped.
   */
  fun checkOnLaunch() {
    if (launchCheckRequested) return
    launchCheckRequested = true
    if (BuildConfig.DEBUG || !_autoCheck.value) return
    launchJob = viewModelScope.launch {
      runOnceWhenOnline(internetAvailability(context)) {
        // Never replace a result or download the user already started.
        if (_state.value == UpdateState.Idle) check(userInitiated = false)
      }
    }
  }

  fun check(userInitiated: Boolean = true) {
    if (job?.isActive == true) return
    if (userInitiated) launchJob?.cancel()
    job = viewModelScope.launch {
      if (userInitiated) _state.value = UpdateState.Checking
      try {
        val release = repository.latestRelease()
        _state.value = when {
          release != null && UpdateLogic.isNewer(release.tag, installedVersion) ->
            UpdateState.Available(release)
          userInitiated -> UpdateState.UpToDate
          else -> UpdateState.Idle
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _state.value =
          if (userInitiated) UpdateState.Failed(e.message ?: "Update check failed") else UpdateState.Idle
      }
    }
  }

  fun download(release: ReleaseInfo) {
    if (job?.isActive == true) return
    _state.value = UpdateState.Downloading(release, 0f)
    job = viewModelScope.launch {
      try {
        val apk = repository.download(release) { _state.value = UpdateState.Downloading(release, it) }
        val archive = context.packageManager.getPackageArchiveInfo(apk.path, 0)
        if (archive?.packageName != context.packageName) {
          throw IllegalStateException("Downloaded file is not Phonon Pocket")
        }
        _state.value = UpdateState.Ready(release, apk)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _state.value = UpdateState.Failed(e.message ?: "Update download failed")
      }
    }
  }

  /** Opens the system installer, or the permission screen first. Android verifies the signing key. */
  fun install(apk: File) {
    val intent = if (!context.packageManager.canRequestPackageInstalls()) {
      Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
    } else {
      val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", apk)
      Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
      .onFailure { _state.value = UpdateState.Failed("Could not open the installer") }
  }

  fun dismiss() {
    job?.cancel()
    _state.value = UpdateState.Idle
  }

  private companion object {
    const val KEY_AUTO = "auto_check"
  }
}
