package de.yorrick.appvorleser

import android.app.Notification
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Bekommt jede neue Benachrichtigung vom System und liest die ausgewählten Apps vor. */
class VorleserService : NotificationListenerService() {

    private lateinit var prefs: Prefs
    private var speaker: Speaker? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Ein einzelner Hintergrund-Thread, damit KI-Ansagen in der richtigen Reihenfolge kommen */
    private var aiExecutor: ExecutorService? = null

    /** Schon vorgelesene Inhalte (gegen doppelte Ansagen bei Updates derselben Nachricht) */
    private val recentContent = LinkedHashMap<String, Long>()
    /** Zuletzt vorgelesene Benachrichtigungs-Keys */
    private val recentKeys = LinkedHashMap<String, Long>()

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        aiExecutor = Executors.newSingleThreadExecutor()
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        speaker()
    }

    override fun onListenerDisconnected() {
        speaker?.shutdown()
        speaker = null
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        aiExecutor?.shutdownNow()
        aiExecutor = null
        speaker?.shutdown()
        speaker = null
        super.onDestroy()
    }

    /** Liefert den Speaker und erzeugt ihn neu, wenn in der App eine andere Sprach-Engine gewählt wurde. */
    private fun speaker(): Speaker {
        val current = speaker
        if (current != null && current.enginePackage == prefs.engine) return current
        current?.shutdown()
        return Speaker(this).also { speaker = it }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!prefs.enabled) return
        if (sbn.packageName == packageName) return
        if (sbn.packageName !in prefs.packages) return

        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (sbn.isOngoing) return
        val category = n.category
        if (category != null && category in SKIPPED_CATEGORIES) return

        if (prefs.onlyWhenSoundOn && !isSoundOn()) return
        if (isInCall()) return

        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()
        if (title.isNullOrBlank() && text.isNullOrBlank()) return

        val now = System.currentTimeMillis()
        prune(recentContent, now, CONTENT_WINDOW_MS)
        prune(recentKeys, now, KEY_WINDOW_MS)

        // Stilles Update einer Nachricht, die schon angesagt wurde
        val alertOnce = n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0
        if (alertOnce && recentKeys.containsKey(sbn.key)) return

        val signature = "${sbn.packageName}|$title|$text"
        if (recentContent.containsKey(signature)) return

        recentContent[signature] = now
        recentKeys[sbn.key] = now

        val appName = appLabel(sbn.packageName)
        val readContent = prefs.readContent
        val fallback = Ansage.build(
            appName, title, text, readContent,
            hideTitle = Ansage.hideTitleFor(sbn.packageName, readContent),
        )

        val key = prefs.geminiKey
        val executor = aiExecutor
        if (prefs.aiEnabled && key.isNotBlank() && executor != null) {
            executor.execute {
                val sentence = try {
                    val result = KiDeutung.deute(key, appName, sbn.packageName, title, text, readContent)
                    Ansage.fromKi(sbn.packageName, result.art, result.ansage, readContent)
                } catch (e: Exception) {
                    fallback
                }
                mainHandler.post { speaker().speak(sentence) }
            }
        } else {
            speaker().speak(fallback)
        }
    }

    private fun isSoundOn(): Boolean {
        val am = getSystemService(AudioManager::class.java)
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return false
        return when (currentInterruptionFilter) {
            INTERRUPTION_FILTER_PRIORITY, INTERRUPTION_FILTER_NONE, INTERRUPTION_FILTER_ALARMS -> false
            else -> true
        }
    }

    private fun isInCall(): Boolean {
        val mode = getSystemService(AudioManager::class.java).mode
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
    }

    private fun appLabel(pkg: String): String = try {
        val info = packageManager.getApplicationInfo(pkg, 0)
        packageManager.getApplicationLabel(info).toString()
    } catch (e: Exception) {
        pkg.substringAfterLast('.')
    }

    private fun prune(map: LinkedHashMap<String, Long>, now: Long, windowMs: Long) {
        val it = map.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value > windowMs) it.remove()
        }
    }

    companion object {
        private const val CONTENT_WINDOW_MS = 60_000L
        private const val KEY_WINDOW_MS = 5 * 60_000L

        private val SKIPPED_CATEGORIES = setOf(
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_CALL,
        )
    }
}
