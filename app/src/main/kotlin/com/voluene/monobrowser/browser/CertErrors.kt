package com.voluene.monobrowser.browser

import androidx.annotation.StringRes
import com.voluene.monobrowser.R
import com.voluene.monobrowser.adblock.HostUtils
import java.security.MessageDigest

/** Why a certificate was rejected (the most important of the reported problems), for the interstitial's text. */
enum class CertProblem(@param:StringRes val hint: Int) {
    EXPIRED(R.string.cert_expired),
    NOT_YET_VALID(R.string.cert_not_yet_valid),
    WRONG_HOST(R.string.cert_wrong_host),
    UNTRUSTED(R.string.cert_untrusted),
    DATE_INVALID(R.string.cert_date_invalid),
    INVALID(R.string.cert_invalid);

    companion object {
        // android.net.http.SslError codes (kept here so the mapping is testable without the framework).
        const val SSL_NOTYETVALID = 0
        const val SSL_EXPIRED = 1
        const val SSL_IDMISMATCH = 2
        const val SSL_UNTRUSTED = 3
        const val SSL_DATE_INVALID = 4
        const val SSL_INVALID = 5

        /**
         * Chromium reports an expired (or not yet valid) certificate as SSL_DATE_INVALID: the certificate's own dates
         * tell which one it is ([notBefore] / [notAfter] in ms, null = unknown).
         */
        fun refine(problem: CertProblem, notBefore: Long?, notAfter: Long?, now: Long): CertProblem {
            if (problem != DATE_INVALID && problem != INVALID) return problem
            return when {
                notAfter != null && now > notAfter -> EXPIRED
                notBefore != null && now < notBefore -> NOT_YET_VALID
                else -> problem
            }
        }

        /**
         * [has] tells whether the error carries a given code. A wrong host matters most (it can be an attack even with an
         * otherwise valid certificate), then an untrusted issuer, then the dates.
         */
        fun from(primary: Int, has: (Int) -> Boolean = { it == primary }): CertProblem = when {
            has(SSL_IDMISMATCH) -> WRONG_HOST
            has(SSL_UNTRUSTED) -> UNTRUSTED
            has(SSL_EXPIRED) -> EXPIRED
            has(SSL_NOTYETVALID) -> NOT_YET_VALID
            has(SSL_DATE_INVALID) -> DATE_INVALID
            else -> INVALID
        }
    }
}

/**
 * "Proceed anyway" decisions for this run of the app only: a host together with the exact certificate the user saw (a
 * different certificate for the same host asks again). Never written to disk; private tabs have their own instance that
 * is dropped with the private session.
 */
class CertExceptions {
    private val keys = HashSet<String>()

    fun allow(host: String, fingerprint: String) { key(host, fingerprint)?.let(keys::add) }

    fun isAllowed(host: String?, fingerprint: String?): Boolean {
        if (host == null || fingerprint == null) return false
        return key(host, fingerprint) in keys
    }

    /** Hosts with at least one accepted certificate (for the "Not secure" state of the address bar). */
    fun hasHost(host: String?): Boolean {
        val h = host?.let(::normalize) ?: return false
        return keys.any { it.substringBefore('|') == h }
    }

    /**
     * "Not secure" for a page of [host] served with the certificate [currentFingerprint]: only when that is a certificate
     * the user accepted (a host that later presents a valid certificate is secure again). An unknown current certificate
     * on a host with an accepted one stays "not secure" (the safe direction).
     */
    fun isBypassed(host: String?, currentFingerprint: String?): Boolean {
        if (!hasHost(host)) return false
        return currentFingerprint == null || isAllowed(host, currentFingerprint)
    }

    fun clear() = keys.clear()

    companion object {
        private fun normalize(host: String): String? = HostUtils.hostOfUrl(host)?.removePrefix("www.")
            ?: host.trim().lowercase().removePrefix("www.").takeIf { it.isNotEmpty() && '/' !in it }

        /** `host|SHA-256 of the DER certificate (hex)`; null without a host or a fingerprint. */
        fun key(host: String, fingerprint: String): String? {
            val h = normalize(host) ?: return null
            if (fingerprint.isBlank()) return null
            return "$h|${fingerprint.lowercase()}"
        }

        fun fingerprint(der: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }
    }
}
