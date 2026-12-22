package com.voluene.monobrowser.browser

import com.voluene.monobrowser.util.StateFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.SecureRandom

@Serializable
data class IdentityRecord(val name: String, val site: String, val last: Long)

/** What `identities.json` holds: the profiles made for sites, with the identity they belong to and when they were last used. */
@Serializable
data class IdentityData(val profiles: List<IdentityRecord> = emptyList()) {
    /** [name] was used for [site] at [now]; an entry used less than [TOUCH_MIN_MS] ago is left alone (no write per page). */
    fun touched(name: String, site: String, now: Long): IdentityData {
        val old = profiles.firstOrNull { it.name == name }
        if (old != null && old.site == site && now - old.last < TOUCH_MIN_MS && now >= old.last) return this
        return copy(profiles = profiles.filter { it.name != name } + IdentityRecord(name, site, now))
    }

    fun without(names: Collection<String>): IdentityData =
        if (names.isEmpty()) this else copy(profiles = profiles.filter { it.name !in names })

    /** Profiles that exist in the WebView but are not remembered (the store was lost): adopted as used now, so they age out. */
    fun adopting(existing: Collection<String>, now: Long): IdentityData {
        val known = profiles.map { it.name }.toSet()
        val lost = existing.filter { it !in known && ProfileNames.isSiteProfile(it) }
        return if (lost.isEmpty()) this else copy(profiles = profiles + lost.map { IdentityRecord(it, "?", now) })
    }

    /** Entries whose profile is gone from the WebView are forgotten. */
    fun keeping(existing: Collection<String>): IdentityData {
        val present = existing.toSet()
        return if (profiles.all { it.name in present }) this else copy(profiles = profiles.filter { it.name in present })
    }

    val entries: List<IdentityEntry> get() = profiles.map { IdentityEntry(it.name, it.site, it.last) }

    companion object {
        const val TOUCH_MIN_MS = 10 * 60 * 1000L
        const val MAX_RECORDS = 500
    }
}

object IdentityCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }

    fun encode(data: IdentityData): String = json.encodeToString(IdentityData.serializer(), data)

    fun decode(text: String): IdentityData? = runCatching {
        val data = json.decodeFromString(IdentityData.serializer(), text)
        data.copy(profiles = data.profiles.filter { ProfileNames.isSiteProfile(it.name) }.distinctBy { it.name }.take(IdentityData.MAX_RECORDS))
    }.getOrNull()
}

/** The profiles the app made for sites (`files/identities.json`), mirrored to disk like the other small stores. */
internal class IdentityStore(file: File?, scope: CoroutineScope, writeScope: CoroutineScope? = null) {
    private val state = StateFile(file, IdentityData(), IdentityCodec::decode, IdentityCodec::encode, scope, loadInBackground = true, writeScope = writeScope)

    val data: IdentityData get() = state.value

    fun update(transform: (IdentityData) -> IdentityData) = state.update(transform)
}

/**
 * The per-install secret behind the fingerprint seeds (`files/fingerprint.key`, 32 random bytes, made on first use).
 * Kept in the app's private storage and never sent anywhere; losing it only changes what the noise looks like.
 */
object FingerprintSecret {
    private const val SIZE = 32

    fun load(file: File): ByteArray {
        runCatching { file.readBytes().takeIf { it.size == SIZE } }.getOrNull()?.let { return it }
        val fresh = ByteArray(SIZE).also { SecureRandom().nextBytes(it) }
        runCatching { file.parentFile?.mkdirs(); file.writeBytes(fresh) }
        return fresh
    }

    /** The browsing session: one random token per process (seeds stay the same until the app is started again). */
    val session: String by lazy { ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) } }
}
