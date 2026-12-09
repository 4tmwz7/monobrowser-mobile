package com.voluene.monobrowser.handoff

/**
 * The DNS-SD records of the handoff service (docs/handoff-protocol.md section 2), without any Android class so that
 * they are unit-tested on the JVM: [NsdDiscovery] publishes [serviceName] / [txt] and turns what it resolves into a
 * [DiscoveredService] with [parse]. The device name is never advertised.
 */
object NsdRecords {
    /** Instance name: `mb-` and the first 12 characters of the device id. */
    fun serviceName(id: String): String = "mb-" + id.take(12)

    /** The TXT attributes: version, device id and whether a pairing window is open. */
    fun txt(id: String, pairing: Boolean): Map<String, String> =
        linkedMapOf("v" to Pairing.PROTOCOL_VERSION.toString(), "id" to id, "pair" to if (pairing) "1" else "0")

    /**
     * What a resolved service means, or null for a record that does not follow the protocol (another version, a bad id,
     * no usable address, a bad port): such services are ignored. [hosts] are textual addresses in any order; only
     * [Pairing.isUsableAddress] ones are kept (IPv4 first, at most four).
     */
    fun parse(attributes: Map<String, ByteArray?>, hosts: List<String>, port: Int): DiscoveredService? {
        fun text(key: String): String? = attributes[key]?.let { String(it, Charsets.US_ASCII) }
        if (text("v") != Pairing.PROTOCOL_VERSION.toString()) return null
        val id = text("id")
        if (!Pairing.isDeviceId(id)) return null
        val pairing = when (text("pair")) {
            "1" -> true
            "0" -> false
            else -> return null
        }
        if (port !in 1..65535) return null
        val addresses = hosts.map { it.substringBefore('%') }.filter(Pairing::isUsableAddress).distinct()
            .sortedBy { if (it.contains(':')) 1 else 0 }.take(MAX_ADDRESSES)
        if (addresses.isEmpty()) return null
        return DiscoveredService(id!!, addresses, port, pairing)
    }

    private const val MAX_ADDRESSES = 4
}
