package com.voluene.monobrowser.userscripts

import kotlinx.serialization.Serializable

/** When a userscript runs (`@run-at`). */
@Serializable
enum class RunAt { DOCUMENT_START, DOCUMENT_END, DOCUMENT_IDLE }

/** The `// ==UserScript==` block of a script. Pure data. */
@Serializable
data class UserscriptMeta(
    val name: String,
    val namespace: String = "",
    val version: String = "",
    val description: String = "",
    val matches: List<String> = emptyList(),
    val includes: List<String> = emptyList(),
    val excludes: List<String> = emptyList(),
    val excludeMatches: List<String> = emptyList(),
    val runAt: RunAt = RunAt.DOCUMENT_IDLE,
    val noFrames: Boolean = false,
    /** `@grant` values other than `none` / `GM_addStyle` / `GM_info`: these APIs do not exist here (shown as a note). */
    val unsupportedGrants: List<String> = emptyList(),
)

/** A stored script: its metadata, source and switch. */
@Serializable
data class Userscript(
    val id: String,
    val meta: UserscriptMeta,
    val enabled: Boolean = true,
    val addedAt: Long = 0,
)

/** Parses the metadata block. Pure. */
object UserscriptParser {
    /** GM APIs the browser provides a shim for. */
    val SUPPORTED_GRANTS = setOf("none", "GM_addStyle", "GM.addStyle", "GM_info", "GM.info", "unsafeWindow")

    /** Largest script accepted (a userscript is text; anything bigger is not one). */
    const val MAX_SOURCE_CHARS = 2_000_000

    /** Null when [source] has no `==UserScript==` block, no `@name` or no `@match` / `@include` at all. */
    fun parse(source: String): UserscriptMeta? {
        if (source.length > MAX_SOURCE_CHARS) return null
        val start = source.indexOf("==UserScript==")
        if (start < 0) return null
        val end = source.indexOf("==/UserScript==", start)
        if (end < 0) return null
        var name = ""
        var namespace = ""
        var version = ""
        var description = ""
        val matches = mutableListOf<String>()
        val includes = mutableListOf<String>()
        val excludes = mutableListOf<String>()
        val excludeMatches = mutableListOf<String>()
        val grants = mutableListOf<String>()
        var runAt = RunAt.DOCUMENT_IDLE
        var noFrames = false
        source.substring(start, end).lineSequence().forEach { raw ->
            val line = raw.trim().removePrefix("//").trim()
            if (!line.startsWith("@")) return@forEach
            val key = line.substring(1).substringBefore(' ').substringBefore('\t').trim()
            val value = line.substring(1 + key.length).trim()
            when (key) {
                "name" -> if (name.isEmpty()) name = value
                "namespace" -> namespace = value
                "version" -> version = value
                "description" -> if (description.isEmpty()) description = value
                "match" -> if (value.isNotEmpty()) matches += value
                "include" -> if (value.isNotEmpty()) includes += value
                "exclude" -> if (value.isNotEmpty()) excludes += value
                "exclude-match" -> if (value.isNotEmpty()) excludeMatches += value
                "grant" -> if (value.isNotEmpty()) grants += value
                "noframes" -> noFrames = true
                "run-at" -> runAt = when (value) {
                    "document-start", "document-body" -> RunAt.DOCUMENT_START
                    "document-end" -> RunAt.DOCUMENT_END
                    else -> RunAt.DOCUMENT_IDLE
                }
            }
        }
        if (name.isBlank() || (matches.isEmpty() && includes.isEmpty())) return null
        return UserscriptMeta(
            name = name.take(200), namespace = namespace.take(200), version = version.take(50), description = description.take(500),
            matches = matches, includes = includes, excludes = excludes, excludeMatches = excludeMatches,
            runAt = runAt, noFrames = noFrames,
            unsupportedGrants = grants.filter { it !in SUPPORTED_GRANTS }.distinct(),
        )
    }
}
