package com.openclaw.assistant.ui.diag

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.openclaw.assistant.BuildConfig
import com.openclaw.assistant.R
import com.openclaw.assistant.backend.AgentClientFactory
import com.openclaw.assistant.backend.BackendRepository
import com.openclaw.assistant.bridge.MobileBridgeConfig
import com.openclaw.assistant.bridge.accessibility.AgentVoiceAccessibilityService
import com.openclaw.assistant.data.SettingsRepository
import com.openclaw.assistant.speech.AndroidTTSProvider
import com.openclaw.assistant.speech.SpeechRecognizerManager
import com.openclaw.assistant.speech.SpeechResult
import com.openclaw.assistant.speech.VoiceLanguage
import com.openclaw.assistant.speech.diagnostics.DiagnosticStatus
import com.openclaw.assistant.speech.diagnostics.VoiceDiagnostics
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Self-check / diagnostic screen styled in the Obsidian AI dark palette.
 * Combines backend/bridge health checks with local VoiceDiagnostics and an
 * isolated Offline Voice Test (Local Loopback) sandbox.
 */
class SelfCheckActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { SelfCheckScreen() } }
    }
}

private object DiagColors {
    val Background = Color(0xFF0B0E14)
    val Card = Color(0xFF131824)
    val CardElevated = Color(0xFF161C2B)
    val Border = Color(0xFF232C42)
    val PrimaryText = Color(0xFFE8EDF7)
    val SecondaryText = Color(0xFF93A0B8)
    val Emerald = Color(0xFF34D399)
    val Amber = Color(0xFFF59E0B)
    val Red = Color(0xFFEF4444)
    val AccentBlue = Color(0xFF60A5FA)
}

private data class CheckRow(
    val label: String,
    val ok: Boolean,
    val detail: String,
    val isWarning: Boolean = false,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelfCheckScreen() {
    val context = LocalContext.current
    val repo = remember { BackendRepository.getInstance(context) }
    val cfg = remember { MobileBridgeConfig.getInstance(context) }
    val settings = remember { SettingsRepository.getInstance(context) }
    val voiceDiagnostics = remember { VoiceDiagnostics(context) }

    var rows by remember { mutableStateOf(listOf<CheckRow>()) }
    var voiceRows by remember { mutableStateOf(listOf<CheckRow>()) }
    val scope = rememberCoroutineScope()

    // Local TTS instance for VoiceDiagnostics + Offline Voice Sandbox
    var diagTtsReady by remember { mutableStateOf(false) }
    val diagTts = remember {
        var instance: TextToSpeech? = null
        instance = TextToSpeech(context.applicationContext) { status ->
            diagTtsReady = (status == TextToSpeech.SUCCESS)
        }
        instance
    }

    val androidTtsProvider = remember { AndroidTTSProvider(context.applicationContext) }
    val speechManager = remember { SpeechRecognizerManager(context.applicationContext) }
    val sandboxController = remember {
        OfflineVoiceSandboxController(
            ttsSpeaker = object : LocalTtsSpeaker {
                override fun setLanguageHint(tag: String?) {
                    androidTtsProvider.setLanguageHint(tag)
                }

                override suspend fun speak(text: String): Boolean =
                    androidTtsProvider.speak(text)

                override fun stop() {
                    androidTtsProvider.stop()
                }

                override fun shutdown() {
                    androidTtsProvider.shutdown()
                }
            }
        )
    }

    // Offline Voice Sandbox UI state
    var selectedLanguage by remember { mutableStateOf(settings.speechLanguage) }
    var isSandboxRunning by remember { mutableStateOf(false) }
    var sandboxStatus by remember { mutableStateOf("Idle — tap below to test local STT → Language Detect → local TTS") }
    var sandboxPartial by remember { mutableStateOf("") }
    var sandboxTranscript by remember { mutableStateOf("") }
    var sandboxDetectedLang by remember { mutableStateOf("") }
    var sandboxError by remember { mutableStateOf<String?>(null) }
    var listeningJob by remember { mutableStateOf<Job?>(null) }

    fun stopSandbox() {
        listeningJob?.cancel()
        listeningJob = null
        runCatching { speechManager.destroy() }
        sandboxController.stopTest()
        isSandboxRunning = false
        sandboxPartial = ""
    }

    fun launchOfflineVoiceTest() {
        stopSandbox()
        sandboxError = null
        sandboxTranscript = ""
        sandboxDetectedLang = ""
        sandboxPartial = ""
        isSandboxRunning = true
        sandboxStatus = "Listening locally..."

        val token = sandboxController.startTest()
        val langParam = selectedLanguage.ifBlank { null }

        listeningJob = scope.launch {
            var completed = false
            var recognizerLangHint: String? = null
            try {
                speechManager.startListening(language = langParam).collect { result ->
                    if (!sandboxController.isTokenActive(token)) return@collect
                    when (result) {
                        is SpeechResult.Ready -> {
                            sandboxStatus = "Speak now (offline/on-device test)..."
                        }
                        is SpeechResult.PartialResult -> {
                            sandboxPartial = result.text
                        }
                        is SpeechResult.DetectedLanguage -> {
                            recognizerLangHint = result.languageTag
                        }
                        is SpeechResult.Result -> {
                            completed = true
                            sandboxPartial = ""
                            sandboxTranscript = result.text
                            val detected = VoiceLanguage.detect(result.text)
                            val effectiveTag = detected.bcp47
                                ?: recognizerLangHint
                                ?: langParam
                                ?: "default"
                            sandboxDetectedLang = "${detected.name} ($effectiveTag)"
                            sandboxStatus = "Speaking locally via AndroidTTSProvider..."

                            val loopResult = sandboxController.handleTranscriptAndSpeak(
                                token = token,
                                transcript = result.text,
                                recognizerLanguageHint = recognizerLangHint,
                                selectedLanguage = langParam,
                            )
                            if (loopResult != null && sandboxController.isTokenActive(token)) {
                                sandboxStatus = if (loopResult.spoken) {
                                    "Loopback complete (0 network calls)"
                                } else {
                                    "Captured text, but local TTS could not speak"
                                }
                            } else if (loopResult != null) {
                                sandboxStatus = if (loopResult.spoken) {
                                    "Loopback complete (0 network calls)"
                                } else {
                                    "Loopback finished"
                                }
                            }
                            isSandboxRunning = false
                        }
                        is SpeechResult.Error -> {
                            completed = true
                            sandboxError = result.message
                            sandboxStatus = "Stopped with speech error"
                            stopSandbox()
                        }
                        else -> Unit
                    }
                }
            } finally {
                if (!completed && isSandboxRunning) {
                    isSandboxRunning = false
                    if (sandboxError == null && sandboxTranscript.isBlank()) {
                        sandboxStatus = "Idle"
                    }
                }
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchOfflineVoiceTest()
        } else {
            sandboxError = "Microphone permission is required for Offline Voice Test."
            sandboxStatus = "Permission denied"
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            listeningJob?.cancel()
            runCatching { speechManager.destroy() }
            sandboxController.release()
            runCatching { diagTts.shutdown() }
        }
    }

    val backendsConfiguredLabel = stringResource(R.string.av_selfcheck_backends_configured)
    val backendsNone = stringResource(R.string.av_selfcheck_backends_none)
    val primaryBackendLabel = stringResource(R.string.av_home_primary_backend)
    val primaryReachableLabel = stringResource(R.string.av_selfcheck_primary_reachable)
    val notSet = stringResource(R.string.av_selfcheck_not_set)
    val bridgeEnabledLabel = stringResource(R.string.av_selfcheck_mobile_bridge_enabled)
    val bridgeTokenLabel = stringResource(R.string.av_selfcheck_bridge_token_present)
    val notificationAccessLabel = stringResource(R.string.av_selfcheck_notification_access)
    val accessibilityBridgeLabel = stringResource(R.string.av_selfcheck_accessibility_bridge)
    val buildDistributionLabel = stringResource(R.string.av_selfcheck_build_distribution)
    val off = stringResource(R.string.av_selfcheck_off)
    val storedEncrypted = stringResource(R.string.av_selfcheck_stored_encrypted)
    val generateBridgeSettings = stringResource(R.string.av_selfcheck_generate_bridge_settings)
    val granted = stringResource(R.string.av_selfcheck_granted)
    val openNotificationSettings = stringResource(R.string.av_selfcheck_open_notification_settings)
    val serviceRunning = stringResource(R.string.av_selfcheck_service_running)
    val openAccessibilitySettings = stringResource(R.string.av_selfcheck_open_accessibility_settings)
    val sideloadDistribution = stringResource(R.string.av_selfcheck_sideload_distribution)
    val playDistribution = stringResource(R.string.av_selfcheck_play_distribution)

    fun refreshVoiceDiagnostics() {
        val activeTts = if (diagTtsReady) diagTts else null
        val diag = voiceDiagnostics.performFullCheck(activeTts)
        val supportedLocales = listOf("ar-SA", "tr-TR", "en-US")

        val sttAvailable = SpeechRecognizer.isRecognitionAvailable(context)
        val voskPresent = runCatching {
            !context.assets.list("model").isNullOrEmpty()
        }.getOrDefault(false)

        val ttsLangStatus = if (activeTts != null) {
            supportedLocales.joinToString(" · ") { tag ->
                val res = activeTts.isLanguageAvailable(Locale.forLanguageTag(tag))
                val mark = if (res >= TextToSpeech.LANG_AVAILABLE) "✓" else "✗"
                "$tag:$mark"
            }
        } else {
            "Initializing TTS engine..."
        }

        val list = mutableListOf<CheckRow>()
        list += CheckRow(
            label = "SpeechRecognizer (STT)",
            ok = diag.sttStatus == DiagnosticStatus.READY && sttAvailable,
            detail = if (sttAvailable) {
                "${diag.sttEngine ?: "System Default"} · Languages: ${supportedLocales.joinToString(", ")}"
            } else {
                "Unavailable on this device"
            },
        )
        list += CheckRow(
            label = "TextToSpeech (TTS)",
            ok = diag.ttsStatus == DiagnosticStatus.READY,
            isWarning = diag.ttsStatus == DiagnosticStatus.WARNING,
            detail = "Engine: ${diag.ttsEngine ?: "Not ready"} · $ttsLangStatus",
        )
        list += CheckRow(
            label = "Vosk Offline Model (assets/model)",
            ok = voskPresent,
            detail = if (voskPresent) "Bundled and ready for wake-word detection" else "Missing assets/model directory",
        )
        voiceRows = list
    }

    suspend fun runChecks() {
        val list = mutableListOf<CheckRow>()
        val backends = repo.backends.value
        list += CheckRow(
            backendsConfiguredLabel,
            backends.isNotEmpty(),
            if (backends.isEmpty()) backendsNone else backends.joinToString(", ") { it.displayName },
        )
        val primary = backends.firstOrNull { it.isPrimary && it.enabled }
        list += CheckRow(
            primaryBackendLabel,
            primary != null,
            primary?.displayName ?: notSet,
        )
        primary?.let { p ->
            val r = withContext(Dispatchers.IO) { AgentClientFactory.create(p).testConnection() }
            list += CheckRow(
                primaryReachableLabel,
                r.ok,
                if (r.ok) "${r.message}${r.latencyMs?.let { " · ${it}ms" } ?: ""}" else r.message,
            )
        }

        list += CheckRow(
            bridgeEnabledLabel,
            cfg.enabled.value,
            if (cfg.enabled.value) context.getString(R.string.av_selfcheck_on_port, cfg.port.value) else off,
        )
        list += CheckRow(
            bridgeTokenLabel,
            cfg.tokenOrNull() != null,
            if (cfg.tokenOrNull() != null) storedEncrypted else generateBridgeSettings,
        )

        val notifAccess = NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        list += CheckRow(notificationAccessLabel, notifAccess, if (notifAccess) granted else openNotificationSettings)
        val a11y = AgentVoiceAccessibilityService.isRunning()
        list += CheckRow(accessibilityBridgeLabel, a11y, if (a11y) serviceRunning else openAccessibilitySettings)

        list += CheckRow(
            buildDistributionLabel,
            true,
            if (BuildConfig.IS_SIDELOAD) sideloadDistribution else playDistribution,
        )

        rows = list
        refreshVoiceDiagnostics()
    }

    LaunchedEffect(Unit) { runChecks() }
    LaunchedEffect(diagTtsReady) { refreshVoiceDiagnostics() }

    Scaffold(
        containerColor = DiagColors.Background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.av_selfcheck_title),
                        color = DiagColors.PrimaryText,
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = DiagColors.Background,
                    titleContentColor = DiagColors.PrimaryText,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                stringResource(R.string.av_selfcheck_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = DiagColors.SecondaryText,
            )
            Spacer(Modifier.height(14.dp))

            // Offline Voice Sandbox Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = DiagColors.CardElevated),
                border = BorderStroke(1.dp, DiagColors.Emerald.copy(alpha = 0.45f)),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        "Offline Voice Test (Local Loopback)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = DiagColors.PrimaryText,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        sandboxStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isSandboxRunning) DiagColors.Emerald else DiagColors.SecondaryText,
                    )
                    Spacer(Modifier.height(10.dp))

                    // Language selector (Auto / AR / TR / EN)
                    val languageOptions = listOf(
                        "" to "Auto",
                        "ar-SA" to "AR",
                        "tr-TR" to "TR",
                        "en-US" to "EN",
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        languageOptions.forEach { (tag, label) ->
                            val selected = selectedLanguage == tag
                            FilterChip(
                                selected = selected,
                                onClick = { if (!isSandboxRunning) selectedLanguage = tag },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    containerColor = DiagColors.Card,
                                    labelColor = DiagColors.SecondaryText,
                                    selectedContainerColor = DiagColors.Emerald.copy(alpha = 0.2f),
                                    selectedLabelColor = DiagColors.Emerald,
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = !isSandboxRunning,
                                    selected = selected,
                                    borderColor = DiagColors.Border,
                                    selectedBorderColor = DiagColors.Emerald,
                                ),
                            )
                        }
                    }

                    if (sandboxPartial.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Partial: $sandboxPartial",
                            style = MaterialTheme.typography.bodySmall,
                            color = DiagColors.AccentBlue,
                        )
                    }
                    if (sandboxTranscript.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Surface(
                            color = DiagColors.Card,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, DiagColors.Border),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    "Transcript: $sandboxTranscript",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = DiagColors.PrimaryText,
                                )
                                if (sandboxDetectedLang.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "Detected Language: $sandboxDetectedLang",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = DiagColors.Emerald,
                                    )
                                }
                            }
                        }
                    }
                    if (!sandboxError.isNullOrBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            sandboxError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = DiagColors.Red,
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                val hasMic = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO,
                                ) == PackageManager.PERMISSION_GRANTED
                                if (hasMic) {
                                    launchOfflineVoiceTest()
                                } else {
                                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            enabled = !isSandboxRunning,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DiagColors.Emerald,
                                contentColor = DiagColors.Background,
                            ),
                        ) {
                            Text("Test Voice Loop (Offline)")
                        }
                        if (isSandboxRunning) {
                            OutlinedButton(
                                onClick = {
                                    sandboxStatus = "Stopped"
                                    stopSandbox()
                                },
                                border = BorderStroke(1.dp, DiagColors.Red),
                            ) {
                                Text("Stop", color = DiagColors.Red)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "On-Device Voice Engines",
                style = MaterialTheme.typography.titleSmall,
                color = DiagColors.PrimaryText,
            )
            Spacer(Modifier.height(6.dp))
            voiceRows.forEach { row ->
                DiagnosticCheckCard(row)
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "System & Bridge Health",
                style = MaterialTheme.typography.titleSmall,
                color = DiagColors.PrimaryText,
            )
            Spacer(Modifier.height(6.dp))
            rows.forEach { row ->
                DiagnosticCheckCard(row)
            }

            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { scope.launch { runChecks() } },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DiagColors.CardElevated,
                        contentColor = DiagColors.PrimaryText,
                    ),
                ) {
                    Text(stringResource(R.string.av_selfcheck_rerun))
                }
            }
        }
    }
}

@Composable
private fun DiagnosticCheckCard(row: CheckRow) {
    val iconColor = when {
        row.ok -> DiagColors.Emerald
        row.isWarning -> DiagColors.Amber
        else -> DiagColors.Red
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = DiagColors.Card),
        border = BorderStroke(1.dp, DiagColors.Border),
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                when {
                    row.ok -> "✓"
                    row.isWarning -> "!"
                    else -> "✗"
                },
                color = iconColor,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Column(modifier = Modifier.padding(start = 12.dp)) {
                Text(
                    row.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = DiagColors.PrimaryText,
                )
                Text(
                    row.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = DiagColors.SecondaryText,
                )
            }
        }
    }
}
