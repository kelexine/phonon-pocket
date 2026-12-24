// Author: kelexine <https://github.com/kelexine>
// Purpose: Main MVVM ViewModel orchestrating push-to-talk voice chat, barge-in, TTS studio, models, and benchmarks.

package dev.kelexine.viewmodel

import android.app.Application
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.kelexine.benchmark.BenchmarkEnvironment
import dev.kelexine.benchmark.BenchmarkHistoryStore
import dev.kelexine.benchmark.BenchmarkMatrixState
import dev.kelexine.benchmark.BenchmarkMatrixTarget
import dev.kelexine.benchmark.BenchmarkRecord
import dev.kelexine.benchmark.WarmEngineSnapshot
import dev.kelexine.benchmark.captureBenchmarkEnvironment
import dev.kelexine.benchmark.detectBenchmarkRunMode
import dev.kelexine.benchmark.installedTtsModels
import dev.kelexine.benchmark.isSuccessfulBenchmarkRun
import dev.kelexine.benchmark.restoreWarmEngines
import dev.kelexine.benchmark.runBenchmarkMatrix
import dev.kelexine.benchmark.snapshotWarmEngines
import dev.kelexine.data.AppSettings
import dev.kelexine.data.AppSettingsStore
import dev.kelexine.audio.AudioBackendKind
import dev.kelexine.audio.AudioInterruptionReason
import dev.kelexine.audio.AudioRouteType
import dev.kelexine.audio.AudioSessionManager
import dev.kelexine.audio.PhononAudioPlayer
import dev.kelexine.audio.PushToTalkRecorder
import dev.kelexine.audio.computeAudioRms
import dev.kelexine.llm.ChatMessage
import dev.kelexine.llm.ConversationHistoryManager
import dev.kelexine.llm.LlmEndpointConfig
import dev.kelexine.llm.LlmEndpointValidator
import dev.kelexine.llm.LlmProvider
import dev.kelexine.llm.LlmProviderType
import dev.kelexine.llm.LlmStreamEvent
import dev.kelexine.llm.OpenAiCompatibleProvider
import dev.kelexine.models.ModelBundleId
import dev.kelexine.models.ModelBundleSpec
import dev.kelexine.models.ModelCatalog
import dev.kelexine.models.ModelIntegrityValidator
import dev.kelexine.models.ModelManager
import dev.kelexine.models.ModelSelectionPolicy
import dev.kelexine.models.ModelStatus
import dev.kelexine.models.StorageQuotaReport
import dev.kelexine.nativebridge.BenchmarkMetrics
import dev.kelexine.nativebridge.EngineLoadState
import dev.kelexine.nativebridge.NativeAudioChunkCallback
import dev.kelexine.nativebridge.PhononEngineManager
import dev.kelexine.nativebridge.SpeechRuntime
import dev.kelexine.nativebridge.TtsSession
import dev.kelexine.nativebridge.VoiceProfile
import dev.kelexine.ttsservice.TtsServicePreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Live state of the push-to-talk voice pipeline. */
enum class VoiceTurnPhase {
  IDLE,
  RECORDING,
  TRANSCRIBING,
  THINKING,
  SPEAKING,
}

/** One displayed chat turn in the Voice Chat transcript. */
data class ChatBubble(
  val id: String = UUID.randomUUID().toString(),
  val isUser: Boolean,
  val text: String,
  val reasoning: String = "",
  val isStreaming: Boolean = false,
  val isError: Boolean = false,
  val timestampMs: Long = System.currentTimeMillis(),
)

/** Unified UI state for Phonon Pocket. */
data class PhononUiState(
  val settings: AppSettings = AppSettings(),
  val voices: List<VoiceProfile> = emptyList(),
  val ttsEngineState: EngineLoadState = EngineLoadState.Unloaded,
  val sttEngineState: EngineLoadState = EngineLoadState.Unloaded,
  val activeTtsModelId: ModelBundleId = ModelBundleId.PHONON_TTS_4_5M_Q8,
  val modelStatuses: Map<ModelBundleId, ModelStatus> = emptyMap(),
  val storageQuota: StorageQuotaReport = StorageQuotaReport(0L, 0L, true),
  val micPermissionGranted: Boolean = false,
  val micPermissionPermanentlyDenied: Boolean = false,
  val audioRoute: AudioRouteType = AudioRouteType.SPEAKER,
  val audioBackend: AudioBackendKind = AudioBackendKind.OBOE_NATIVE,
  val turnPhase: VoiceTurnPhase = VoiceTurnPhase.IDLE,
  val liveRms: Float = 0f,
  val messages: List<ChatBubble> = emptyList(),
  val statusBanner: String? = null,
  val isPreviewSpeaking: Boolean = false,
  val isBenchmarkRunning: Boolean = false,
  val benchmarkMetrics: BenchmarkMetrics? = null,
  val benchmarkHistory: List<BenchmarkRecord> = emptyList(),
  val benchmarkHistoryError: String? = null,
  val benchmarkMatrix: BenchmarkMatrixState = BenchmarkMatrixState(),
  val isNativeAvailable: Boolean = true,
  val nativeLoadError: String? = null,
) {
  /** Metadata for the currently active TTS checkpoint. */
  val activeTtsModel: ModelBundleSpec
    get() = ModelCatalog.findById(activeTtsModelId)

  /** True when the active TTS checkpoint supports selecting one of its built-in voices. */
  val supportsBuiltinVoices: Boolean
    get() = ModelCatalog.supportsBuiltinVoices(activeTtsModelId)

  /** Voice actually sent to synthesis for the active TTS model. */
  val effectiveVoice: String
    get() = ModelCatalog.effectiveVoiceFor(activeTtsModelId, settings.selectedVoice)

  /** UI label describing the active synthesis voice. */
  val effectiveVoiceLabel: String
    get() = if (supportsBuiltinVoices) settings.selectedVoice else "Model default"
}

class PhononViewModel(application: Application) : AndroidViewModel(application) {
  private val appContext = application.applicationContext
  private val settingsStore = AppSettingsStore(appContext)
  private val runtime: SpeechRuntime = PhononEngineManager
  private val llmProvider: LlmProvider = OpenAiCompatibleProvider()
  private val modelManager = ModelManager(TtsServicePreferences.modelsRootDir(appContext))
  private val audioPlayer = PhononAudioPlayer()
  private val pttRecorder = PushToTalkRecorder(sampleRateHz = 16_000, maxRecordingSeconds = 30)

  private val audioSession = AudioSessionManager(appContext) { reason ->
    handleAudioInterruption(reason)
  }

  private val conversationHistory = mutableListOf<ChatMessage>()
  private val historyLock = Any()
  private val benchmarkHistoryStore = BenchmarkHistoryStore(File(appContext.filesDir, "benchmark-history.json"))
  private var benchmarkMatrixJob: Job? = null
  private var nextTurnId = 0L
  private var currentTurnId = 0L
  private var activeTurnJob: Job? = null
  private var activePreviewJob: Job? = null
  private val ttsSessionLock = Any()
  private var activeTurnTtsSession: TtsSession? = null
  private var activePreviewTtsSession: TtsSession? = null
  private val downloadJobs = mutableMapOf<ModelBundleId, Job>()

  private val _uiState = MutableStateFlow(
    PhononUiState(
      activeTtsModelId = TtsServicePreferences.getActiveTtsModelId(appContext),
      voices = runtime.builtinVoices(),
      micPermissionGranted = hasMicPermission(),
      isNativeAvailable = runtime.isNativeAvailable,
      nativeLoadError = runtime.nativeLoadError,
    ),
  )
  val uiState: StateFlow<PhononUiState> = _uiState.asStateFlow()

  init {
    audioSession.startMonitoring()
    viewModelScope.launch { settingsStore.migrateLegacySecretsIfNeeded() }
    observeStreams()
    refreshModelsAndStorage()
    loadBenchmarkHistory()
  }

  private fun observeStreams() {
    viewModelScope.launch {
      settingsStore.settings.collect { loaded ->
        _uiState.update { it.copy(settings = loaded) }
        TtsServicePreferences.setDefaultVoice(appContext, loaded.selectedVoice)
      }
    }
    viewModelScope.launch {
      runtime.ttsState.collect { st ->
        _uiState.update { it.copy(ttsEngineState = st) }
      }
    }
    viewModelScope.launch {
      runtime.sttState.collect { st ->
        _uiState.update { it.copy(sttEngineState = st) }
      }
    }
    viewModelScope.launch {
      modelManager.statuses.collect { map ->
        _uiState.update { it.copy(modelStatuses = map) }
      }
    }
    viewModelScope.launch {
      audioSession.activeRoute.collect { route ->
        _uiState.update { it.copy(audioRoute = route) }
      }
    }
    viewModelScope.launch {
      pttRecorder.rmsLevel.collect { rms ->
        _uiState.update { it.copy(liveRms = rms) }
      }
    }
  }

  private fun hasMicPermission(): Boolean =
    ContextCompat.checkSelfPermission(
      appContext,
      android.Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED

  fun onMicPermissionResult(granted: Boolean, permanentlyDenied: Boolean = false) {
    _uiState.update {
      it.copy(
        micPermissionGranted = granted,
        micPermissionPermanentlyDenied = !granted && permanentlyDenied,
        statusBanner = if (!granted) {
          "Microphone permission denied. You can still use typed chat or grant access in settings."
        } else {
          null
        },
      )
    }
  }

  fun dismissStatusBanner() {
    _uiState.update { it.copy(statusBanner = null) }
  }

  /** Called when the app moves to background so active mic capture releases hardware cleanly. */
  fun onAppBackgrounded() {
    if (_uiState.value.turnPhase == VoiceTurnPhase.RECORDING) {
      cancelActiveTurn("Recording paused when app moved to background.")
    }
    if (!_uiState.value.settings.keepEnginesHotInRam) {
      runtime.unloadStt()
      runtime.unloadTts()
    }
  }

  private fun handleAudioInterruption(reason: AudioInterruptionReason) {
    when (reason) {
      AudioInterruptionReason.FOCUS_LOST_PERMANENT ->
        cancelActiveTurn("Audio focus lost to another app.")
      AudioInterruptionReason.FOCUS_LOST_TRANSIENT_OR_CALL ->
        cancelActiveTurn("Paused for incoming call or audio interruption.")
      AudioInterruptionReason.BECOMING_NOISY ->
        cancelActiveTurn("Headphones disconnected — speech paused.")
      AudioInterruptionReason.BLUETOOTH_ROUTE_CHANGED -> {
        _uiState.update {
          it.copy(statusBanner = "Audio route switched to ${audioSession.activeRoute.value.label}.")
        }
      }
      AudioInterruptionReason.FOCUS_LOST_DUCK -> Unit
    }
  }

  private fun activeTtsId(): ModelBundleId = _uiState.value.activeTtsModelId

  fun selectActiveTtsModel(id: ModelBundleId) {
    if (!id.isTts || id == _uiState.value.activeTtsModelId) return
    cancelActiveTurn(null)
    cancelPreviewSpeech()
    runtime.unloadTts()
    TtsServicePreferences.setActiveTtsModelId(appContext, id)
    _uiState.update {
      it.copy(
        activeTtsModelId = id,
        statusBanner = "Active TTS model switched to ${ModelCatalog.findById(id).displayName}.",
      )
    }
    refreshModelsAndStorage()
    if (_uiState.value.settings.keepEnginesHotInRam &&
      runtime.isNativeAvailable &&
      _uiState.value.modelStatuses[id] is ModelStatus.Installed
    ) {
      preloadTts()
    }
  }

  fun refreshModelsAndStorage() {
    viewModelScope.launch {
      val map = modelManager.refreshAll()
      val quota = withContext(Dispatchers.IO) {
        ModelIntegrityValidator.checkStorage(
          TtsServicePreferences.modelsRootDir(appContext),
          ModelSelectionPolicy.pendingDownloadBytes(activeTtsId(), map),
        )
      }
      _uiState.update { it.copy(storageQuota = quota) }

      // Auto-warm installed engines if keepEnginesHotInRam is enabled (~1.7 s paid once).
      if (_uiState.value.settings.keepEnginesHotInRam && runtime.isNativeAvailable) {
        val ttsId = activeTtsId()
        if (map[ttsId] is ModelStatus.Installed &&
          runtime.ttsState.value !is EngineLoadState.Ready
        ) {
          preloadTts()
        }
        if (map[ModelBundleId.MOONSHINE_STT_TINY_Q8] is ModelStatus.Installed &&
          runtime.sttState.value !is EngineLoadState.Ready
        ) {
          preloadStt()
        }
      }
    }
  }

  // --- Engine Residency Controls ---

  fun preloadTts() {
    viewModelScope.launch {
      val ttsId = activeTtsId()
      val dir = modelManager.bundleDir(ttsId)
      val voice = ModelCatalog.effectiveVoiceFor(ttsId, _uiState.value.settings.selectedVoice)
      val res = runtime.ensureTtsLoaded(dir.absolutePath, "q8", voice)
      res.onFailure { err ->
        _uiState.update { it.copy(statusBanner = "TTS load failed: ${err.message}") }
      }
    }
  }

  fun preloadStt() {
    viewModelScope.launch {
      val dir = modelManager.bundleDir(ModelBundleId.MOONSHINE_STT_TINY_Q8)
      val res = runtime.ensureSttLoaded(dir.absolutePath, "q8")
      res.onFailure { err ->
        _uiState.update { it.copy(statusBanner = "STT load failed: ${err.message}") }
      }
    }
  }

  fun unloadEngines() {
    cancelActiveTurn(null)
    cancelPreviewSpeech()
    runtime.unloadStt()
    runtime.unloadTts()
    _uiState.update { it.copy(statusBanner = "Unloaded speech engines from RAM.") }
  }

  // --- Push-To-Talk & Barge-In Voice Chat ---

  /**
   * Primary Push-to-Talk / Barge-In action:
   * - IDLE -> starts live microphone recording.
   * - RECORDING -> stops recording and runs Moonshine STT -> OpenAI-compatible SSE -> streamed Oboe TTS.
   * - THINKING / SPEAKING -> instant barge-in: flushes Oboe buffer, cancels LLM & TTS, starts fresh recording!
   */
  fun onPushToTalkAction() {
    when (_uiState.value.turnPhase) {
      VoiceTurnPhase.IDLE -> startRecordingTurn()
      VoiceTurnPhase.RECORDING -> pttRecorder.requestStop()
      VoiceTurnPhase.THINKING, VoiceTurnPhase.SPEAKING -> {
        cancelActiveTurn("Interrupted — listening now.")
        startRecordingTurn()
      }
      VoiceTurnPhase.TRANSCRIBING -> {
        cancelActiveTurn("Cancelled transcription.")
      }
    }
  }

  private fun startRecordingTurn() {
    if (!hasMicPermission()) {
      onMicPermissionResult(granted = false)
      return
    }
    val sttStatus = _uiState.value.modelStatuses[ModelBundleId.MOONSHINE_STT_TINY_Q8]
    if (sttStatus !is ModelStatus.Installed) {
      _uiState.update {
        it.copy(statusBanner = "Download Moonshine STT in the Models tab before using voice input.")
      }
      return
    }

    cancelPreviewSpeech()
    audioSession.requestVoiceFocus()
    activeTurnJob?.cancel()
    activeTurnJob = viewModelScope.launch {
      val job = coroutineContext[Job]
      try {
        _uiState.update { it.copy(turnPhase = VoiceTurnPhase.RECORDING, statusBanner = null) }
        val pcm16k = pttRecorder.recordUntilStopped()
        _uiState.update { it.copy(audioBackend = pttRecorder.activeBackend) }

        if (pcm16k.size < 3_200 || computeAudioRms(pcm16k) < 0.002f) {
          _uiState.update {
            it.copy(
              turnPhase = VoiceTurnPhase.IDLE,
              statusBanner = "No speech detected in recording (audio too short or silent).",
            )
          }
          audioSession.abandonFocus()
          return@launch
        }

        _uiState.update { it.copy(turnPhase = VoiceTurnPhase.TRANSCRIBING) }
        val sttDir = modelManager.bundleDir(ModelBundleId.MOONSHINE_STT_TINY_Q8)
        runtime.ensureSttLoaded(sttDir.absolutePath, "q8").getOrThrow()
        val transcript = runtime.transcribePcm16k(pcm16k).getOrThrow()

        if (transcript.isBlank()) {
          _uiState.update {
            it.copy(
              turnPhase = VoiceTurnPhase.IDLE,
              statusBanner = "Speech could not be transcribed — try speaking closer to the mic.",
            )
          }
          audioSession.abandonFocus()
          return@launch
        }

        runLlmAndStreamSpeech(transcript)
      } catch (_: CancellationException) {
        if (activeTurnJob === job) {
          _uiState.update { it.copy(turnPhase = VoiceTurnPhase.IDLE, liveRms = 0f) }
        }
      } catch (e: Exception) {
        if (activeTurnJob === job) {
          _uiState.update {
            it.copy(
              turnPhase = VoiceTurnPhase.IDLE,
              liveRms = 0f,
              statusBanner = e.message ?: "Voice turn failed",
            )
          }
          audioSession.abandonFocus()
        }
      }
    }
  }

  /** Send a typed message through the same OpenAI-compatible SSE -> streamed Phonon TTS pipeline. */
  fun sendTypedMessage(rawText: String) {
    val text = rawText.trim()
    if (text.isEmpty()) return
    cancelActiveTurn(null)
    cancelPreviewSpeech()
    audioSession.requestVoiceFocus()
    activeTurnJob = viewModelScope.launch {
      val job = coroutineContext[Job]
      try {
        runLlmAndStreamSpeech(text)
      } catch (_: CancellationException) {
        if (activeTurnJob === job) {
          _uiState.update { it.copy(turnPhase = VoiceTurnPhase.IDLE) }
        }
      } catch (e: Exception) {
        if (activeTurnJob === job) {
          _uiState.update {
            it.copy(
              turnPhase = VoiceTurnPhase.IDLE,
              statusBanner = e.message ?: "Chat turn failed",
            )
          }
          audioSession.abandonFocus()
        }
      }
    }
  }

  private data class TurnStart(
    val turnId: Long,
    val history: List<ChatMessage>,
  )

  private fun beginTurn(systemPrompt: String, userText: String, maxHistoryMessages: Int): TurnStart =
    synchronized(historyLock) {
      val turnId = nextTurnId + 1
      nextTurnId = turnId
      currentTurnId = turnId
      if (conversationHistory.isEmpty() && systemPrompt.isNotBlank()) {
        conversationHistory.add(ChatMessage("system", systemPrompt))
      }
      conversationHistory.add(ChatMessage("user", userText))
      ConversationHistoryManager.trimHistory(conversationHistory, maxHistoryMessages)
      TurnStart(turnId, conversationHistory.toList())
    }

  private fun recordTurnOutcome(turnId: Long, reply: String?, failed: Boolean) {
    synchronized(historyLock) {
      if (currentTurnId != turnId) return
      ConversationHistoryManager.recordTurnOutcome(conversationHistory, reply, failed)
    }
  }

  private fun createTurnTtsSession(): TtsSession {
    val session = runtime.createTtsSession()
    synchronized(ttsSessionLock) { activeTurnTtsSession = session }
    return session
  }

  private fun releaseTurnTtsSession(session: TtsSession) {
    synchronized(ttsSessionLock) {
      if (activeTurnTtsSession == session) activeTurnTtsSession = null
    }
    runtime.closeTtsSession(session)
  }

  private fun cancelTurnTtsSession(): TtsSession? {
    val session = synchronized(ttsSessionLock) {
      activeTurnTtsSession.also { activeTurnTtsSession = null }
    }
    if (session != null) runtime.cancelTts(session)
    return session
  }

  private fun createPreviewTtsSession(): TtsSession {
    val session = runtime.createTtsSession()
    synchronized(ttsSessionLock) { activePreviewTtsSession = session }
    return session
  }

  private fun releasePreviewTtsSession(session: TtsSession) {
    synchronized(ttsSessionLock) {
      if (activePreviewTtsSession == session) activePreviewTtsSession = null
    }
    runtime.closeTtsSession(session)
  }

  private fun cancelPreviewTtsSession(): TtsSession? {
    val session = synchronized(ttsSessionLock) {
      activePreviewTtsSession.also { activePreviewTtsSession = null }
    }
    if (session != null) runtime.cancelTts(session)
    return session
  }

  private suspend fun runLlmAndStreamSpeech(userText: String) {
    val baseCfg = _uiState.value.settings.llmConfig
    val cfg = baseCfg.copy(apiKey = settingsStore.loadProviderApiKey(baseCfg.providerType))
    val selectedVoice = _uiState.value.settings.selectedVoice

    val turn = beginTurn(cfg.systemPrompt, userText, cfg.maxHistoryMessages)

    val assistantBubbleId = UUID.randomUUID().toString()
    _uiState.update { state ->
      state.copy(
        turnPhase = VoiceTurnPhase.THINKING,
        messages = state.messages +
          ChatBubble(isUser = true, text = userText) +
          ChatBubble(id = assistantBubbleId, isUser = false, text = "", isStreaming = true),
      )
    }

    val phraseQueue = Channel<String>(capacity = Channel.UNLIMITED)
    val visibleReply = StringBuilder()
    val reasoningReply = StringBuilder()
    val spokenBuffer = StringBuilder()
    var ttsSession: TtsSession? = null
    var ttsJob: Job? = null

    try {
      // Prepare TTS if installed so sentences stream out over Oboe as soon as phrases complete.
      val ttsId = activeTtsId()
      val effectiveVoice = ModelCatalog.effectiveVoiceFor(ttsId, selectedVoice)
      val ttsInstalled = _uiState.value.modelStatuses[ttsId] is ModelStatus.Installed
      val ttsReady = if (ttsInstalled) {
        val dir = modelManager.bundleDir(ttsId)
        runtime.ensureTtsLoaded(dir.absolutePath, "q8", effectiveVoice).isSuccess
      } else {
        false
      }

      if (ttsReady) {
        val session = createTurnTtsSession()
        ttsSession = session
        ttsJob = viewModelScope.launch(Dispatchers.Default) {
          try {
            val backend = audioPlayer.start(runtime.ttsSampleRate(), session)
            _uiState.update { it.copy(audioBackend = backend) }
            for (phrase in phraseQueue) {
              if (phrase.none { it.isLetterOrDigit() }) continue
              _uiState.update { it.copy(turnPhase = VoiceTurnPhase.SPEAKING) }
              val synth = runtime.synthesizeStream(
                session = session,
                text = phrase,
                voice = effectiveVoice,
                callback = NativeAudioChunkCallback { bytes, _ ->
                  audioPlayer.writePcm16Le(bytes, session)
                  true
                },
              )
              if (synth.isFailure) {
                val detail = synth.exceptionOrNull()?.message ?: "native synthesis failed"
                _uiState.update { it.copy(statusBanner = "TTS playback failed: $detail") }
                phraseQueue.cancel()
                break
              }
            }
            audioPlayer.drain(session)
          } catch (ce: CancellationException) {
            throw ce
          } catch (e: Exception) {
            _uiState.update {
              it.copy(statusBanner = "TTS playback failed: ${e.message ?: e.javaClass.simpleName}")
            }
          } finally {
            audioPlayer.stop(session)
            releaseTurnTtsSession(session)
          }
        }
      }

      llmProvider.streamChat(cfg, turn.history).collect { event ->
        when (event) {
          is LlmStreamEvent.TokenDelta -> {
            if (event.isReasoning) {
              reasoningReply.append(event.text)
            } else {
              visibleReply.append(event.text)
              spokenBuffer.append(event.text)
              flushReadyPhrases(spokenBuffer, phraseQueue, finishing = false)
            }
            updateBubble(
              id = assistantBubbleId,
              text = visibleReply.toString(),
              reasoning = reasoningReply.toString(),
              isStreaming = true,
            )
          }
          is LlmStreamEvent.Completed -> {
            flushReadyPhrases(spokenBuffer, phraseQueue, finishing = true)
          }
        }
      }
      phraseQueue.close()
      ttsJob?.join()
    } catch (ce: CancellationException) {
      phraseQueue.cancel()
      ttsSession?.let { runtime.cancelTts(it) }
      audioPlayer.flushImmediate(ttsSession)
      ttsJob?.cancel()
      ttsSession?.let { releaseTurnTtsSession(it) }
      updateBubble(
        id = assistantBubbleId,
        text = visibleReply.toString().ifBlank { "(Interrupted)" },
        reasoning = reasoningReply.toString(),
        isStreaming = false,
      )
      recordTurnOutcome(turn.turnId, visibleReply.toString(), failed = visibleReply.isBlank())
      throw ce
    } catch (e: Exception) {
      phraseQueue.cancel()
      ttsSession?.let { runtime.cancelTts(it) }
      audioPlayer.flushImmediate(ttsSession)
      ttsJob?.cancel()
      ttsSession?.let { releaseTurnTtsSession(it) }
      val errText = "LLM error: ${e.message ?: "Unable to reach ${cfg.baseUrl}"}"
      updateBubble(
        id = assistantBubbleId,
        text = errText,
        reasoning = reasoningReply.toString(),
        isStreaming = false,
        isError = true,
      )
      recordTurnOutcome(turn.turnId, null, failed = true)
      _uiState.update { it.copy(turnPhase = VoiceTurnPhase.IDLE, statusBanner = errText) }
      audioSession.abandonFocus()
      return
    }

    val finalReply = visibleReply.toString().trim()
    updateBubble(
      id = assistantBubbleId,
      text = finalReply.ifBlank { "(Empty response)" },
      reasoning = reasoningReply.toString(),
      isStreaming = false,
    )
    recordTurnOutcome(turn.turnId, finalReply, failed = false)
    _uiState.update { it.copy(turnPhase = VoiceTurnPhase.IDLE, liveRms = 0f) }
    audioSession.abandonFocus()
  }

  private fun flushReadyPhrases(buffer: StringBuilder, queue: Channel<String>, finishing: Boolean) {
    if (finishing) {
      val tail = buffer.toString().trim()
      buffer.clear()
      if (tail.isNotEmpty()) {
        runtime.chunkText(tail, 180).forEach { queue.trySend(it) }
      }
      return
    }
    val text = buffer.toString()
    val boundaryIdx = text.indexOfAny(charArrayOf('.', '!', '?', '\n'))
    if (boundaryIdx >= 0 && (boundaryIdx + 1 < text.length || text.length >= 64)) {
      val candidate = text.substring(0, boundaryIdx + 1)
      val nextChar = text.getOrNull(boundaryIdx + 1)
      if (nextChar == null || nextChar.isWhitespace()) {
        buffer.delete(0, boundaryIdx + 1)
        runtime.chunkText(candidate, 180).forEach { queue.trySend(it) }
      }
    } else if (text.length >= 180) {
      val space = text.lastIndexOf(' ', startIndex = 160).takeIf { it > 30 } ?: 160
      val slice = text.substring(0, space)
      buffer.delete(0, space)
      runtime.chunkText(slice, 180).forEach { queue.trySend(it) }
    }
  }

  private fun updateBubble(
    id: String,
    text: String,
    reasoning: String,
    isStreaming: Boolean,
    isError: Boolean = false,
  ) {
    _uiState.update { state ->
      state.copy(
        messages = state.messages.map { bubble ->
          if (bubble.id == id) {
            bubble.copy(text = text, reasoning = reasoning, isStreaming = isStreaming, isError = isError)
          } else {
            bubble
          }
        },
      )
    }
  }

  fun cancelActiveTurn(banner: String? = "Turn cancelled.") {
    pttRecorder.requestStop()
    val session = cancelTurnTtsSession()
    audioPlayer.flushImmediate(session)
    audioPlayer.stop(session)
    activeTurnJob?.cancel()
    activeTurnJob = null
    audioSession.abandonFocus()
    _uiState.update {
      it.copy(
        turnPhase = VoiceTurnPhase.IDLE,
        liveRms = 0f,
        statusBanner = banner ?: it.statusBanner,
      )
    }
  }

  fun clearConversation() {
    cancelActiveTurn(null)
    synchronized(historyLock) {
      currentTurnId = 0L
      conversationHistory.clear()
    }
    _uiState.update { it.copy(messages = emptyList(), statusBanner = null) }
  }

  // --- TTS Studio & Voice Preview ---

  fun selectVoice(voiceName: String) {
    if (!ModelCatalog.supportsBuiltinVoices(activeTtsId())) return
    val matched = _uiState.value.voices.firstOrNull { it.name.equals(voiceName, ignoreCase = true) } ?: return
    viewModelScope.launch {
      settingsStore.saveVoice(matched.name)
      TtsServicePreferences.setDefaultVoice(appContext, matched.name)
    }
  }

  fun speakPreview(text: String, voiceName: String = _uiState.value.effectiveVoice) {
    val clean = text.trim()
    if (clean.none { it.isLetterOrDigit() }) {
      _uiState.update { it.copy(statusBanner = "Enter speakable text with at least one letter or digit.") }
      return
    }
    val ttsId = activeTtsId()
    val effectiveVoice = ModelCatalog.effectiveVoiceFor(ttsId, voiceName)
    if (_uiState.value.modelStatuses[ttsId] !is ModelStatus.Installed) {
      _uiState.update { it.copy(statusBanner = "Download Phonon TTS weights in the Models tab first.") }
      return
    }
    cancelActiveTurn(null)
    cancelPreviewSpeech()
    audioSession.requestVoiceFocus()

    activePreviewJob = viewModelScope.launch(Dispatchers.Default) {
      _uiState.update { it.copy(isPreviewSpeaking = true, statusBanner = null) }
      val session = createPreviewTtsSession()
      try {
        val dir = modelManager.bundleDir(ttsId)
        runtime.ensureTtsLoaded(dir.absolutePath, "q8", effectiveVoice).getOrThrow()
        val backend = audioPlayer.start(runtime.ttsSampleRate(), session)
        _uiState.update { it.copy(audioBackend = backend) }
        runtime.synthesizeStream(
          session = session,
          text = clean,
          voice = effectiveVoice,
          callback = NativeAudioChunkCallback { bytes, _ ->
            audioPlayer.writePcm16Le(bytes, session)
            true
          },
        ).getOrThrow()
        audioPlayer.drain(session)
      } catch (_: CancellationException) {
        // User stopped preview cleanly.
      } catch (e: Exception) {
        _uiState.update { it.copy(statusBanner = "Preview failed: ${e.message}") }
      } finally {
        audioPlayer.stop(session)
        releasePreviewTtsSession(session)
        audioSession.abandonFocus()
        _uiState.update { it.copy(isPreviewSpeaking = false) }
      }
    }
  }

  fun cancelPreviewSpeech() {
    val session = cancelPreviewTtsSession()
    audioPlayer.flushImmediate(session)
    audioPlayer.stop(session)
    activePreviewJob?.cancel()
    activePreviewJob = null
    _uiState.update { it.copy(isPreviewSpeaking = false) }
  }

  fun rewritePronunciationPreview(text: String): String = runtime.rewriteForSpeech(text)

  // --- Model Manager ---

  fun startOrResumeDownload(id: ModelBundleId, forceRedownload: Boolean = false) {
    if (downloadJobs[id]?.isActive == true) return
    val spec = ModelCatalog.findById(id)
    val token = settingsStore.loadHfToken()
    downloadJobs[id] = viewModelScope.launch {
      val result = modelManager.downloadBundle(spec, hfToken = token, forceRedownload = forceRedownload)
      result.onSuccess {
        refreshModelsAndStorage()
      }
    }
  }

  fun pauseDownload(id: ModelBundleId) {
    downloadJobs[id]?.cancel()
    downloadJobs.remove(id)
  }

  fun deleteModel(id: ModelBundleId) {
    pauseDownload(id)
    val wasActiveTts = id == activeTtsId()
    if (wasActiveTts) {
      cancelActiveTurn(null)
      cancelPreviewSpeech()
      runtime.unloadTts()
    }
    if (id == ModelBundleId.MOONSHINE_STT_TINY_Q8) {
      cancelActiveTurn(null)
      runtime.unloadStt()
    }
    viewModelScope.launch {
      modelManager.deleteBundle(id)
      if (wasActiveTts) {
        selectActiveTtsModel(ModelSelectionPolicy.fallbackTtsModel(id, modelManager.statuses.value))
      }
      refreshModelsAndStorage()
    }
  }

  // --- Settings & Benchmarks ---

  fun saveHfToken(token: String) {
    viewModelScope.launch {
      settingsStore.saveHfToken(token)
      _uiState.update { it.copy(statusBanner = "Hugging Face token encrypted and saved.") }
    }
  }

  fun deleteHfToken() {
    viewModelScope.launch {
      settingsStore.deleteHfToken()
      _uiState.update { it.copy(statusBanner = "Hugging Face token deleted.") }
    }
  }

  fun saveProviderApiKey(provider: LlmProviderType, apiKey: String) {
    viewModelScope.launch {
      settingsStore.saveProviderApiKey(provider, apiKey)
      _uiState.update { it.copy(statusBanner = "${provider.displayName} API key encrypted and saved.") }
    }
  }

  fun deleteProviderApiKey(provider: LlmProviderType) {
    viewModelScope.launch {
      settingsStore.deleteProviderApiKey(provider)
      _uiState.update { it.copy(statusBanner = "${provider.displayName} API key deleted.") }
    }
  }

  fun saveLlmConfig(config: LlmEndpointConfig) {
    val urlToValidate = LlmEndpointValidator.resolvedUrl(config)
    val validation = LlmEndpointValidator.validate(config.providerType, urlToValidate)
    if (validation.isFailure) {
      _uiState.update {
        it.copy(statusBanner = validation.exceptionOrNull()?.message ?: "Invalid endpoint URL.")
      }
      return
    }
    viewModelScope.launch {
      settingsStore.saveLlmConfig(config.copy(baseUrl = validation.getOrThrow(), apiKey = ""))
      _uiState.update { it.copy(statusBanner = "Saved ${config.providerType.displayName} configuration.") }
    }
  }

  fun setKeepEnginesHot(keepHot: Boolean) {
    viewModelScope.launch { settingsStore.saveKeepEnginesHot(keepHot) }
  }

  fun reportBenchmarkHistoryFailure(message: String) {
    _uiState.update { it.copy(benchmarkHistoryError = message) }
  }

  private fun loadBenchmarkHistory() {
    viewModelScope.launch {
      benchmarkHistoryStore.load()
        .onSuccess { records ->
          _uiState.update { it.copy(benchmarkHistory = records, benchmarkHistoryError = null) }
        }
        .onFailure { error ->
          _uiState.update {
            it.copy(
              benchmarkHistoryError = "Could not load benchmark history: ${error.message ?: "unknown error"}",
            )
          }
        }
    }
  }

  fun runOnDeviceBenchmark(sampleText: String) {
    val current = _uiState.value
    if (current.isBenchmarkRunning || current.benchmarkMatrix.isRunning) return
    viewModelScope.launch {
      _uiState.update { it.copy(isBenchmarkRunning = true, benchmarkMetrics = null) }
      val ttsId = activeTtsId()
      val ttsDir = installedModelDirOrEmpty(ttsId)
      val sttDir = installedModelDirOrEmpty(ModelBundleId.MOONSHINE_STT_TINY_Q8)
      val voice = ModelCatalog.effectiveVoiceFor(ttsId, _uiState.value.settings.selectedVoice)
      val environment = captureBenchmarkEnvironment(
        runMode = detectBenchmarkRunMode(
          ttsInUse = ttsDir.isNotEmpty(),
          ttsWarm = runtime.ttsState.value is EngineLoadState.Ready,
          sttInUse = sttDir.isNotEmpty(),
          sttWarm = runtime.sttState.value is EngineLoadState.Ready,
        ),
      )
      val metrics = if (ttsDir.isEmpty() && sttDir.isEmpty()) {
        BenchmarkMetrics(error = "Download at least one model (Phonon TTS or Moonshine STT) in the Models tab to run real on-device benchmarks.")
      } else {
        runtime.runBenchmark(ttsDir, sttDir, voice, sampleText)
      }
      val historyUpdate = persistBenchmarkIfSuccessful(
        metrics = metrics,
        modelId = ttsId,
        voice = voice,
        sampleText = sampleText,
        environment = environment,
      )
      _uiState.update { state ->
        state.copy(
          isBenchmarkRunning = false,
          benchmarkMetrics = metrics,
          benchmarkHistory = historyUpdate.records ?: state.benchmarkHistory,
          benchmarkHistoryError = if (historyUpdate.errorTouched) {
            historyUpdate.error
          } else {
            state.benchmarkHistoryError
          },
        )
      }
    }
  }

  private suspend fun persistBenchmarkIfSuccessful(
    metrics: BenchmarkMetrics,
    modelId: ModelBundleId,
    voice: String,
    sampleText: String,
    environment: BenchmarkEnvironment,
  ): BenchmarkHistoryUpdate {
    if (!metrics.isSuccessfulBenchmarkRun()) return BenchmarkHistoryUpdate()
    val record = BenchmarkRecord(
      id = UUID.randomUUID().toString(),
      timestampMs = System.currentTimeMillis(),
      modelId = modelId,
      voice = voice,
      phrase = sampleText.trim(),
      metrics = metrics,
      environment = environment,
    )
    return benchmarkHistoryStore.append(record).fold(
      onSuccess = { saved ->
        BenchmarkHistoryUpdate(records = saved, error = null, errorTouched = true)
      },
      onFailure = { error ->
        BenchmarkHistoryUpdate(
          error = "Benchmark result was not saved: ${error.message ?: "unknown error"}",
          errorTouched = true,
        )
      },
    )
  }

  fun runTtsModelMatrix(sampleText: String) {
    val current = _uiState.value
    if (current.isBenchmarkRunning || current.benchmarkMatrix.isRunning) return
    val targets = installedTtsTargets(current)
    if (targets.size < 2) {
      _uiState.update {
        it.copy(
          benchmarkMatrix = it.benchmarkMatrix.copy(
            totalModels = targets.size,
            results = emptyList(),
            statusMessage = "Install at least two Phonon TTS checkpoints in Models to run an A/B matrix.",
          ),
        )
      }
      return
    }
    val sttDir = installedModelDirOrEmpty(ModelBundleId.MOONSHINE_STT_TINY_Q8)
    val warmSnapshot = captureWarmSnapshot(current, sttDir)
    _uiState.update {
      it.copy(
        benchmarkMatrix = BenchmarkMatrixState(
          isRunning = true,
          currentModelId = targets.first().modelId,
          totalModels = targets.size,
        ),
      )
    }
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      runMatrixJob(targets, sttDir, sampleText, warmSnapshot)
    }
    benchmarkMatrixJob = job
    job.start()
  }

  fun cancelTtsModelMatrix() {
    val job = benchmarkMatrixJob ?: return
    if (!_uiState.value.benchmarkMatrix.isRunning) return
    _uiState.update {
      it.copy(benchmarkMatrix = it.benchmarkMatrix.copy(isCancelling = true))
    }
    job.cancel()
  }

  private suspend fun runMatrixJob(
    targets: List<BenchmarkMatrixTarget>,
    sttDir: String,
    sampleText: String,
    warmSnapshot: WarmEngineSnapshot,
  ) {
    var cancelled = false
    var runFailure: String? = null
    var restoreFailures = emptyList<String>()
    try {
      runBenchmarkMatrix(
        runtime = runtime,
        targets = targets,
        sttDir = sttDir,
        sampleText = sampleText,
        onModelStarted = { modelId, _, total ->
          _uiState.update { state ->
            state.copy(
              benchmarkMatrix = state.benchmarkMatrix.copy(
                currentModelId = modelId,
                totalModels = total,
              ),
            )
          }
        },
        onModelFinished = { result ->
          _uiState.update { state ->
            state.copy(
              benchmarkMatrix = state.benchmarkMatrix.copy(
                results = state.benchmarkMatrix.results + result,
              ),
            )
          }
        },
      )
    } catch (cancellation: CancellationException) {
      cancelled = true
      throw cancellation
    } catch (error: Throwable) {
      runFailure = error.message ?: "unknown error"
    } finally {
      restoreFailures = withContext(NonCancellable) {
        runCatching { restoreWarmEngines(runtime, warmSnapshot) }
          .getOrElse { error ->
            listOf("Warm-engine restore failed: ${error.message ?: "unknown error"}")
          }
      }
      val completed = _uiState.value.benchmarkMatrix.results.size
      val status = buildMatrixStatusMessage(
        cancelled = cancelled,
        runFailure = runFailure,
        restoreFailures = restoreFailures,
        completed = completed,
        total = targets.size,
      )
      _uiState.update { state ->
        state.copy(
          benchmarkMatrix = state.benchmarkMatrix.copy(
            isRunning = false,
            isCancelling = false,
            currentModelId = null,
            statusMessage = status,
          ),
        )
      }
      benchmarkMatrixJob = null
    }
  }

  private fun captureWarmSnapshot(
    state: PhononUiState,
    sttDir: String,
  ): WarmEngineSnapshot {
    val activeId = state.activeTtsModelId
    val installedActiveDir = (state.modelStatuses[activeId] as? ModelStatus.Installed)
      ?.let { modelManager.bundleDir(activeId).absolutePath }
    val activeDir = installedActiveDir
      ?: (runtime.ttsState.value as? EngineLoadState.Ready)?.modelDir
    val activeVoice = ModelCatalog.effectiveVoiceFor(activeId, state.settings.selectedVoice)
    val warmSttDir = (runtime.sttState.value as? EngineLoadState.Ready)?.modelDir
      ?: sttDir.takeIf { it.isNotEmpty() }
    return snapshotWarmEngines(
      runtime = runtime,
      activeTtsDir = activeDir,
      activeTtsVoice = activeVoice,
      sttDir = warmSttDir,
    )
  }

  private fun installedTtsTargets(state: PhononUiState): List<BenchmarkMatrixTarget> =
    installedTtsModels(state.modelStatuses).map { spec ->
      BenchmarkMatrixTarget(
        modelId = spec.id,
        modelDir = modelManager.bundleDir(spec.id).absolutePath,
        voice = ModelCatalog.effectiveVoiceFor(spec.id, state.settings.selectedVoice),
      )
    }

  private fun installedModelDirOrEmpty(id: ModelBundleId): String =
    if (_uiState.value.modelStatuses[id] is ModelStatus.Installed) {
      modelManager.bundleDir(id).absolutePath
    } else {
      ""
    }

  private fun buildMatrixStatusMessage(
    cancelled: Boolean,
    runFailure: String?,
    restoreFailures: List<String>,
    completed: Int,
    total: Int,
  ): String {
    val base = when {
      cancelled -> "Cancelled after $completed of $total models."
      runFailure != null -> "Matrix stopped after $completed of $total models: $runFailure"
      else -> "Matrix completed $completed of $total models."
    }
    val restoreNote = if (restoreFailures.isEmpty()) {
      " Active warm engine state restored."
    } else {
      " ${restoreFailures.joinToString("; ")}."
    }
    return base + restoreNote
  }

  override fun onCleared() {
    super.onCleared()
    cancelActiveTurn(null)
    cancelPreviewSpeech()
    benchmarkMatrixJob?.cancel()
    audioSession.stopMonitoring()
  }
}

private data class BenchmarkHistoryUpdate(
  val records: List<BenchmarkRecord>? = null,
  val error: String? = null,
  val errorTouched: Boolean = false,
)
