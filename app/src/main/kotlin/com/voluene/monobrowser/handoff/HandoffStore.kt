package com.voluene.monobrowser.handoff

import com.voluene.monobrowser.util.writeTextAtomically
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.io.File

/** Encrypts the identity's private key at rest. The Android implementation keeps its AES key in the Android Keystore. */
interface SecretBox {
    /** Written next to the sealed key so a different box is noticed on load. */
    val kind: String
    fun seal(plain: ByteArray): ByteArray

    /** The plain bytes, or null when [sealed] cannot be opened (a lost Keystore key, a damaged file). */
    fun open(sealed: ByteArray): ByteArray?
}

/** No encryption: the key sits in the app's private files (the fallback without a Keystore, and the box of the JVM tests). */
class PlainSecretBox : SecretBox {
    override val kind: String get() = "plain"
    override fun seal(plain: ByteArray): ByteArray = plain.copyOf()
    override fun open(sealed: ByteArray): ByteArray = sealed.copyOf()
}

/** The user's choices for this feature. Off by default. */
data class HandoffSettings(val enabled: Boolean = false, val deviceName: String, val port: Int? = null)

/** What [HandoffStore.loadIdentity] found. [regenerated]: a new identity replaced one that could not be read (paired devices no longer match). */
class LoadedIdentity(val identity: Identity, val regenerated: Boolean)

/**
 * Files of the feature under one directory (`filesDir/handoff`): `identity.json` (the X25519 private key, sealed by a
 * [SecretBox]), `devices.json` (paired devices, atomic writes) and `settings.json`. No Android classes: unit-tested on the
 * JVM with a [PlainSecretBox] and a temporary directory.
 */
class HandoffStore(private val dir: File, private val box: SecretBox, private val defaultName: String) {
    private val lock = Any()
    private val identityFile get() = File(dir, "identity.json")
    private val devicesFile get() = File(dir, "devices.json")
    private val settingsFile get() = File(dir, "settings.json")
    private companion object { const val PLAIN_KIND = "plain" }

    // ---- identity ----

    /** The stored identity; a new one is made (and saved) when there is none or it cannot be opened. */
    fun loadIdentity(): LoadedIdentity = synchronized(lock) {
        val stored = readIdentity()
        if (stored != null) return LoadedIdentity(stored, false)
        val existed = identityFile.isFile
        val created = Identity.create()
        writeTextAtomically(identityFile, IdentityCodec.encode(box.kind, box.seal(created.privateKey)))
        LoadedIdentity(created, existed)
    }

    private fun readIdentity(): Identity? {
        val text = runCatching { identityFile.takeIf { it.isFile }?.readText() }.getOrNull() ?: return null
        val record = IdentityCodec.decode(text) ?: return null
        // A key stored in the clear (no Keystore at the time) is read as it is and sealed with this box below.
        val plain = (if (record.kind == PLAIN_KIND) record.sealed else box.open(record.sealed)) ?: return null
        if (plain.size != 32) return null
        val identity = runCatching { Identity.fromPrivate(plain) }.getOrNull() ?: return null
        // Sealed by another box (the file was copied, or the Keystore became available): seal it again with this one.
        if (record.kind != box.kind) runCatching { writeTextAtomically(identityFile, IdentityCodec.encode(box.kind, box.seal(plain))) }
        return identity
    }

    // ---- paired devices ----

    fun loadDevices(): List<PairedDevice> = synchronized(lock) {
        val text = runCatching { devicesFile.takeIf { it.isFile }?.readText() }.getOrNull() ?: return emptyList()
        DevicesCodec.decode(text)
    }

    fun saveDevices(devices: List<PairedDevice>) = synchronized(lock) { writeTextAtomically(devicesFile, DevicesCodec.encode(devices)) }

    // ---- settings ----

    fun loadSettings(): HandoffSettings = synchronized(lock) {
        val text = runCatching { settingsFile.takeIf { it.isFile }?.readText() }.getOrNull()
        SettingsCodec.decode(text, defaultName)
    }

    fun saveSettings(settings: HandoffSettings) = synchronized(lock) { writeTextAtomically(settingsFile, SettingsCodec.encode(settings)) }

    /** Removes everything (identity, pairings, settings). */
    fun wipe() = synchronized(lock) { listOf(identityFile, devicesFile, settingsFile).forEach { it.delete() } }

    object SettingsCodec {
        fun encode(settings: HandoffSettings): String = buildJsonObject {
            put("enabled", settings.enabled)
            put("name", Pairing.sanitizeName(settings.deviceName))
            settings.port?.let { put("port", it) }
        }.toString()

        fun decode(text: String?, defaultName: String): HandoffSettings {
            val fallback = Pairing.sanitizeName(defaultName)
            val o = text?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } as? JsonObject ?: return HandoffSettings(false, fallback)
            val port = (o["port"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.toInt()?.takeIf { it in 1..65535 }
            return HandoffSettings(
                enabled = (o["enabled"] as? JsonPrimitive)?.booleanOrNull == true,
                deviceName = Pairing.sanitizeName((o["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content, fallback),
                port = port,
            )
        }
    }
}

/** `identity.json`: `{"v":1,"box":"keystore","key":"<base64url sealed private key>"}`. */
object IdentityCodec {
    class Record(val kind: String, val sealed: ByteArray)

    fun encode(kind: String, sealed: ByteArray): String =
        buildJsonObject { put("v", 1); put("box", kind); put("key", Pairing.toBase64Url(sealed)) }.toString()

    fun decode(text: String): Record? {
        val o = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null
        fun str(key: String) = (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val kind = str("box") ?: return null
        val sealed = Pairing.fromBase64Url(str("key") ?: return null) ?: return null
        return Record(kind, sealed)
    }
}

/** `devices.json`: the paired devices, validated on load (a damaged or hand-edited entry is dropped, never trusted). */
object DevicesCodec {
    const val MAX_DEVICES = 32

    fun encode(devices: List<PairedDevice>): String = buildJsonObject {
        put("v", 1)
        put("devices", buildJsonArray {
            devices.forEach { d ->
                add(buildJsonObject {
                    put("id", d.id); put("name", d.name); put("key", d.key); put("pairedAt", d.pairedAt)
                    put("addrs", buildJsonArray { d.addrs.forEach { add(JsonPrimitive(it)) } })
                    if (d.port != null) put("port", d.port) else put("port", JsonNull)
                    if (d.lastSeen != null) put("lastSeen", d.lastSeen) else put("lastSeen", JsonNull)
                })
            }
        })
    }.toString()

    fun decode(text: String): List<PairedDevice> {
        val root = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return emptyList()
        val array = root["devices"] as? JsonArray ?: return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<PairedDevice>()
        for (item in array) {
            val device = parseDevice(item) ?: continue
            if (out.size < MAX_DEVICES && seen.add(device.id)) out += device
        }
        return out
    }

    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonElement?.long(): Long? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() && it >= 0 && it < 9.0E15 }?.toLong()

    private fun parseDevice(item: JsonElement): PairedDevice? {
        val o = item as? JsonObject ?: return null
        val id = o["id"].str() ?: return null
        val key = o["key"].str() ?: return null
        val keyBytes = Pairing.fromBase64Url(key, 32) ?: return null
        // The id is derived from the key: an entry that does not agree with itself is not trusted.
        if (!Pairing.isDeviceId(id) || Pairing.deviceId(keyBytes) != id) return null
        val addrs = (o["addrs"] as? JsonArray)?.mapNotNull { it.str() }?.filter(Pairing::isUsableAddress)?.distinct()?.take(4).orEmpty()
        val port = o["port"].long()?.toInt()?.takeIf { it in 1..65535 }
        return PairedDevice(
            id = id,
            name = Pairing.sanitizeName(o["name"].str()),
            key = Pairing.toBase64Url(keyBytes),
            pairedAt = o["pairedAt"].long() ?: 0L,
            addrs = addrs,
            port = port,
            lastSeen = o["lastSeen"].long(),
        )
    }
}
