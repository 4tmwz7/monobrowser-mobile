package com.voluene.monobrowser.ai.agent

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * "My details" (Settings -> AI on this device): what the agent may type into forms. Stored on this phone only, in its own
 * file (`files/agent/details.json`): not in settings, not in the backup, not in the sync file. The model is told which
 * keys exist (`name`, `email` ...), never the values; the user sees the values in the preview before anything is typed.
 */
@Serializable
data class UserDetails(
    val name: String = "",
    val email: String = "",
    val phone: String = "",
    val address: String = "",
) : AgentDetails {
    override val keys: List<String> get() = KEYS.filter { !value(it).isNullOrBlank() }

    override fun value(key: String): String? = when (key) {
        "name" -> name
        "email" -> email
        "phone" -> phone
        "address" -> address
        else -> null
    }?.trim()?.takeIf { it.isNotEmpty() }

    val isEmpty: Boolean get() = keys.isEmpty()

    companion object {
        val KEYS = listOf("name", "email", "phone", "address")
        const val MAX_CHARS = 200
        const val MAX_ADDRESS_CHARS = 400
    }
}

object UserDetailsCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }

    fun sanitize(d: UserDetails): UserDetails {
        fun one(text: String, max: Int) = text.replace(Regex("[\\p{Cntrl}&&[^\\n]]"), " ").replace(Regex("[ \\t]+"), " ").trim().take(max)
        return UserDetails(
            name = one(d.name, UserDetails.MAX_CHARS).replace('\n', ' '),
            email = one(d.email, UserDetails.MAX_CHARS).replace('\n', ' '),
            phone = one(d.phone, UserDetails.MAX_CHARS).replace('\n', ' '),
            address = one(d.address, UserDetails.MAX_ADDRESS_CHARS).replace('\n', ' '),
        )
    }

    fun encode(d: UserDetails): String = json.encodeToString(UserDetails.serializer(), sanitize(d))

    fun decode(text: String): UserDetails? = runCatching { sanitize(json.decodeFromString(UserDetails.serializer(), text)) }.getOrNull()
}
