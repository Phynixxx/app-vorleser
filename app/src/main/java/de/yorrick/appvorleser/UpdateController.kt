package de.yorrick.appvorleser

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/**
 * Hält den Update-Zustand für den ganzen Prozess. Ein laufender Download überlebt damit,
 * dass die Activity neu erstellt wird, und die Oberfläche zeigt ihn danach weiter an.
 */
object UpdateController {

    enum class Phase { IDLE, CHECKING, AVAILABLE, DOWNLOADING, READY, ERROR }

    data class State(
        val phase: Phase = Phase.IDLE,
        val release: Updater.Release? = null,
        /** 0..1 beim Laden, null = Größe unbekannt oder noch am Verbinden */
        val progress: Float? = null,
        val apk: File? = null,
        val message: String? = null,
        /** Nutzer ist in den Einstellungen für „Unbekannte Apps“, danach soll der Download starten */
        val resumeAfterPermission: Boolean = false,
        /** Der Installer wurde für diesen Download schon automatisch geöffnet (oder soll es nicht mehr) */
        val autoInstallDone: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Setzt den Zustand atomar, wenn die Phase passt. Gibt den vorherigen Zustand zurück, sonst null. */
    private fun transition(allowed: Set<Phase>, to: (State) -> State): State? {
        while (true) {
            val current = _state.value
            if (current.phase !in allowed) return null
            if (_state.compareAndSet(current, to(current))) return current
        }
    }

    fun check(manual: Boolean) {
        val prev = transition(setOf(Phase.IDLE, Phase.AVAILABLE, Phase.ERROR, Phase.READY)) {
            it.copy(phase = Phase.CHECKING, message = if (manual) "Suche nach Updates …" else it.message)
        } ?: return
        scope.launch {
            try {
                val latest = Updater.latest()
                val current = _state.value
                val sameVersion = current.release == null || current.release.versionCode == latest?.versionCode
                _state.value = when {
                    latest == null -> State(message = if (manual) "Auf GitHub gibt es noch keine Version." else null)
                    latest.versionCode > BuildConfig.VERSION_CODE ->
                        if (prev.phase == Phase.READY && prev.release?.versionCode == latest.versionCode &&
                            prev.apk?.exists() == true
                        ) {
                            prev.copy(
                                message = if (manual) {
                                    "Version ${latest.name} ist geladen. Tippe auf „Installieren“."
                                } else {
                                    prev.message
                                },
                            )
                        } else {
                            State(
                                Phase.AVAILABLE,
                                release = latest,
                                message = "Version ${latest.name} ist verfügbar.",
                                resumeAfterPermission = current.resumeAfterPermission && sameVersion,
                            )
                        }
                    else -> State(message = if (manual) "Du hast die neueste Version." else null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = prev.copy(
                    message = if (manual) "Update-Prüfung fehlgeschlagen: ${e.message}" else prev.message,
                )
            }
        }
    }

    /** Startet den Download. Ein zweiter Aufruf während des Ladens tut nichts. */
    fun start(context: Context) {
        val app = context.applicationContext
        val release = _state.value.release ?: return
        transition(setOf(Phase.AVAILABLE, Phase.ERROR, Phase.READY)) {
            it.copy(
                phase = Phase.DOWNLOADING,
                autoInstallDone = false,
                progress = null,
                apk = null,
                message = null,
                resumeAfterPermission = false,
            )
        } ?: return
        scope.launch {
            try {
                var lastPercent = -1
                val apk = Updater.download(app, release) { done, total ->
                    val fraction = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
                    val percent = if (fraction != null) (fraction * 100).toInt() else -1
                    if (percent != lastPercent) {
                        lastPercent = percent
                        _state.update { it.copy(progress = fraction) }
                    }
                }
                _state.update {
                    it.copy(
                        phase = Phase.READY,
                        apk = apk,
                        progress = 1f,
                        message = "Download fertig. Bitte die Installation bestätigen.",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update {
                    it.copy(phase = Phase.ERROR, progress = null, message = "Download fehlgeschlagen: ${e.message}")
                }
            }
        }
    }

    /** Merkt vor, dass nach der Erlaubnis in den Android-Einstellungen weitergemacht wird. */
    fun expectPermission() {
        _state.update {
            it.copy(
                resumeAfterPermission = true,
                message = "Erlaube App-Vorleser einmal, Apps zu installieren. Danach geht es automatisch weiter.",
            )
        }
    }

    fun permissionDenied() {
        _state.update {
            it.copy(resumeAfterPermission = false, message = "Ohne diese Erlaubnis kann die App sich nicht aktualisieren.")
        }
    }

    /** Gibt true zurück, wenn der Installer für diesen Download jetzt automatisch geöffnet werden darf (einmalig). */
    fun claimAutoInstall(): Boolean {
        while (true) {
            val current = _state.value
            if (current.phase != Phase.READY || current.autoInstallDone) return false
            if (_state.compareAndSet(current, current.copy(autoInstallDone = true))) return true
        }
    }
}
