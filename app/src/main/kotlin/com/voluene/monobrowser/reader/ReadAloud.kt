package com.voluene.monobrowser.reader

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

/** Where read-aloud is: [block] is the article block being spoken (-1 = none). */
data class ReadAloudState(
    val speaking: Boolean = false,
    val block: Int = -1,
    val rate: Float = 1f,
    val available: Boolean = true,
    /** The article being read (null = nothing loaded); title / site feed the media notification and Now Bar. */
    val articleUrl: String? = null,
    val title: String = "",
    val site: String = "",
    /** Read to the end. */
    val finished: Boolean = false,
    /**
     * Read from a private tab: [title] and [site] stay empty (nothing of the page reaches the media notification, lock
     * screen, Now Bar or watch), and it does not play while private tabs are locked.
     */
    val private: Boolean = false,
    /** Tab that started this read-aloud (null = saved offline article, or nothing loaded). */
    val tabId: Long? = null,
)

/**
 * Reader view's "read aloud": the system TextToSpeech engine speaks the article block by block (offline voices
 * where installed), in the page's language when the engine has it. The current block is published so the
 * reader can highlight it and scroll along. One instance per process (MonoApp): reading goes on after the
 * reader closes, controlled from the media notification, the lock screen, Samsung's Now Bar or a watch
 * (ReadAloudService publishes it as a media session).
 */
class ReadAloud(context: Context) {
    private val app = context.applicationContext
    private var current: ReaderArticle? = null
    private var currentPrivate = false
    private var currentTabId: Long? = null

    /** Private tabs are locked (set by TabManager): a private article does not play meanwhile (lock screen, Now Bar included). */
    @Volatile var privateLocked = false

    private val _state = MutableStateFlow(ReadAloudState())
    val state: StateFlow<ReadAloudState> = _state.asStateFlow()

    private var ready = false
    private var pendingStart: (() -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())

    /** Counts every start and stop: an engine callback of an earlier reading, still on its way, changes nothing. */
    private var session = 0

    // --- Sharing the speaker with calls and other players ---

    private val audio = app.getSystemService(AudioManager::class.java)
    private var focused = false
    /** Paused by a call or a short sound of another app: goes on when that is over. */
    private var resumeOnFocus = false

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(SPEECH_AUDIO)
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener({ change ->
            when (change) {
                AudioManager.AUDIOFOCUS_GAIN -> if (resumeOnFocus) resume()
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> if (_state.value.speaking) {
                    silence()
                    resumeOnFocus = true
                }
                AudioManager.AUDIOFOCUS_LOSS -> pause()
            }
        }, main)
        .build()

    /** Headphones were unplugged: do not go on through the speaker. */
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = pause()
    }

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (!ready) _state.update { it.copy(available = false, speaking = false) }
        pendingStart?.takeIf { ready }?.invoke()
        pendingStart = null
    }

    init {
        // Speech gives way to calls and other players; it is paused rather than turned down (nobody follows whispered text).
        tts.setAudioAttributes(SPEECH_AUDIO)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            // Called on the engine's threads: everything here changes on the main thread only.
            private fun onMain(utteranceId: String, change: (SpeechUtterance) -> Unit) {
                val utterance = SpeechUtterance.parse(utteranceId) ?: return
                main.post { if (utterance.session == session) change(utterance) }
            }

            override fun onStart(utteranceId: String) = onMain(utteranceId) { u ->
                _state.update { it.copy(speaking = true, block = u.block) }
            }

            override fun onDone(utteranceId: String) = onMain(utteranceId) { u ->
                if (u.last) {
                    releaseAudio()
                    _state.update { it.copy(speaking = false, block = -1, finished = true) }
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String) = onMain(utteranceId) {
                releaseAudio()
                _state.update { it.copy(speaking = false) }
            }
        })
    }

    /** False when another app keeps the speaker (a call). */
    private fun takeAudio(): Boolean {
        if (focused) return true
        if (audio != null && audio.requestAudioFocus(focusRequest) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        focused = true
        ContextCompat.registerReceiver(app, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        return true
    }

    private fun releaseAudio() {
        resumeOnFocus = false
        if (!focused) return
        focused = false
        audio?.abandonAudioFocusRequest(focusRequest)
        runCatching { app.unregisterReceiver(noisy) }
    }

    /** Stops the voice and forgets what the engine still has to report; the audio focus stays. */
    private fun silence() {
        session++
        pendingStart = null
        tts.stop()
        _state.update { it.copy(speaking = false) }
    }

    /**
     * Speaks [article] from block [from] on (and shows the media controls). [private]: it comes from a private tab (see
     * [ReadAloudState.private]); TabManager.readAloud starts every article, so a private one is always marked.
     * [tabId]: live tab this reading belongs to (null for offline saved articles); closing that tab stops playback.
     */
    fun play(article: ReaderArticle, from: Int, private: Boolean, tabId: Long? = null) {
        if (private && privateLocked) return
        current = article
        currentPrivate = private
        currentTabId = tabId
        resumeOnFocus = false
        _state.update {
            it.copy(
                articleUrl = article.url, title = if (private) "" else article.title, site = if (private) "" else article.site,
                finished = false, private = private, tabId = tabId,
            )
        }
        runCatching {
            ContextCompat.startForegroundService(app, Intent(app, com.voluene.monobrowser.ReadAloudService::class.java))
        }
        val start = start@{
            tts.language = pickLocale(article.language)
            tts.setSpeechRate(_state.value.rate)
            val todo = Speech.chunks(article, maxInputLength()).filter { it.first >= from }
            tts.stop()
            session++
            if (todo.isEmpty() || !takeAudio()) {
                _state.update { it.copy(speaking = false, block = todo.firstOrNull()?.first ?: -1) }
                return@start
            }
            todo.forEachIndexed { i, (block, text) ->
                val id = SpeechUtterance(session, block, i, last = i == todo.lastIndex).id
                tts.speak(text, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, id)
            }
            _state.update { it.copy(speaking = true, block = todo.first().first) }
        }
        if (ready) start() else pendingStart = start
    }

    /** Stops speaking; [resumeFrom] tells play where to continue. */
    fun pause() {
        silence()
        releaseAudio()
    }

    val resumeFrom: Int get() = _state.value.block.coerceAtLeast(0)

    /** Continues the loaded article where it paused. */
    fun resume() {
        current?.let { play(it, resumeFrom, currentPrivate, currentTabId) }
    }

    /** Next / previous paragraph (headings and list items count; code is skipped). */
    fun skip(forward: Boolean) {
        val article = current ?: return
        val blocks = Speech.chunks(article, Int.MAX_VALUE).map { it.first }.distinct()
        val at = _state.value.block.coerceAtLeast(0)
        val target = if (forward) blocks.firstOrNull { it > at } else blocks.lastOrNull { it < at }
        if (target != null) play(article, target, currentPrivate, currentTabId)
        else if (!forward) play(article, 0, currentPrivate, currentTabId)
    }

    /** Stops reading if the loaded article belongs to [tabId] (closing that tab ends its read-aloud). */
    fun stopIfTab(tabId: Long): Boolean {
        if (!Speech.belongsToTab(currentTabId, tabId)) return false
        stop()
        return true
    }

    /** Stops and forgets the article (the media controls go away). */
    fun stop() {
        session++
        pendingStart = null
        current = null
        currentPrivate = false
        currentTabId = null
        runCatching { tts.stop() }
        releaseAudio()
        _state.update { ReadAloudState(rate = it.rate, available = it.available) }
    }

    /** 0.8x -> 1x -> 1.25x -> 1.5x -> 0.8x; applies from the next block on (the engine reads rates per call). */
    fun cycleRate() {
        val next = Speech.nextRate(_state.value.rate)
        _state.update { it.copy(rate = next) }
        val article = current
        if (_state.value.speaking && article != null) play(article, resumeFrom, currentPrivate, currentTabId)
    }

    fun shutdown() {
        pendingStart = null
        current = null
        currentPrivate = false
        currentTabId = null
        session++
        releaseAudio()
        runCatching { tts.stop(); tts.shutdown() }
    }

    private fun pickLocale(language: String): Locale {
        val wanted = language.takeIf { it.isNotBlank() }?.replace('_', '-')?.let(Locale::forLanguageTag)
        if (wanted != null && tts.isLanguageAvailable(wanted) >= TextToSpeech.LANG_AVAILABLE) return wanted
        return Locale.getDefault()
    }

    private fun maxInputLength(): Int = runCatching { TextToSpeech.getMaxSpeechInputLength() }.getOrDefault(4000)

    private companion object {
        val SPEECH_AUDIO: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    }
}

/** What the engine reports back: [index] is the piece of the reading [session], [block] the article block it belongs to. */
internal data class SpeechUtterance(val session: Int, val block: Int, val index: Int, val last: Boolean) {
    val id: String get() = "$session:$block:$index:$last"

    companion object {
        fun parse(id: String): SpeechUtterance? {
            val parts = id.split(':')
            if (parts.size != 4) return null
            return SpeechUtterance(parts[0].toIntOrNull() ?: return null, parts[1].toIntOrNull() ?: return null, parts[2].toIntOrNull() ?: return null, parts[3].toBoolean())
        }
    }
}

/** Pure parts of read-aloud (unit-tested). */
object Speech {
    val RATES = listOf(0.8f, 1f, 1.25f, 1.5f)

    fun nextRate(current: Float): Float = RATES.firstOrNull { it > current + 0.01f } ?: RATES.first()

    /** Whether read-aloud linked to [playingTabId] must stop when [closedTabId] closes (offline articles stay null). */
    fun belongsToTab(playingTabId: Long?, closedTabId: Long): Boolean = playingTabId != null && playingTabId == closedTabId

    /**
     * The article as (block index, text) pieces no longer than [max] characters, split at sentence ends (or spaces)
     * when a block is too long. The title is spoken first (block index -1 is not used: it belongs to block 0's turn).
     */
    fun chunks(article: ReaderArticle, max: Int): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        if (article.title.isNotBlank()) out.add(0 to article.title)
        article.blocks.forEachIndexed { index, block ->
            if (block.kind == BlockKind.CODE) return@forEachIndexed // code is not read out
            split(block.text, max).forEach { out.add(index to it) }
        }
        return out
    }

    fun split(text: String, max: Int): List<String> {
        if (text.length <= max) return listOf(text)
        val out = ArrayList<String>()
        var rest = text.trim()
        while (rest.length > max) {
            val window = rest.substring(0, max)
            val cut = listOf(". ", "! ", "? ", "; ", ", ", " ").firstNotNullOfOrNull { sep ->
                window.lastIndexOf(sep).takeIf { it > max / 3 }?.let { it + sep.length }
            } ?: max
            out.add(rest.substring(0, cut).trim())
            rest = rest.substring(cut).trim()
        }
        if (rest.isNotEmpty()) out.add(rest)
        return out
    }
}
