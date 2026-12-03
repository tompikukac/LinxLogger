package com.example.linxlogger.device

/** A sensor we can connect to (or have connected to before). */
data class CgmDevice(val mac: String, val name: String?) {
    val label: String get() = name?.takeIf { it.isNotBlank() } ?: mac
}

/** A device shown in the picker. */
data class DeviceCandidate(
    val device: CgmDevice,
    /** Paired with the phone. The CGM rejects unpaired clients, so only these are usable. */
    val bonded: Boolean,
    /** Currently connected at the OS level — for a CGM that means the Linx app is using it. */
    val connectedNow: Boolean,
    /** Seen advertising during the current scan (null if not seen). */
    val rssi: Int?,
    /** Name starts with "LinX" or it advertises the CGM service. */
    val looksLikeCgm: Boolean,
)

/** Why a device was picked — logged and shown so the user knows what happened. */
enum class SelectionReason {
    SENSOR_CHANGED,      // saved sensor differs from the one the Linx app is connected to now
    SAVED,
    ONLY_CONNECTED_CGM,
    ONLY_BONDED_CGM,
    BUILD_CONFIG_FALLBACK,
}

data class Selection(val device: CgmDevice, val reason: SelectionReason)

object DeviceSelection {

    /** Placeholder from local.properties.example — treated as "not configured". */
    const val PLACEHOLDER_MAC = "AA:BB:CC:DD:EE:FF"

    private val MAC_REGEX = Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$")

    fun isLinxName(name: String?) = name?.startsWith("LinX", ignoreCase = true) == true

    fun isValidMac(mac: String?) =
        mac != null && mac.uppercase() != PLACEHOLDER_MAC && MAC_REGEX.matches(mac.uppercase())

    /**
     * Decide which sensor to connect to without asking the user, or null if the
     * user has to pick. Only bonded CGM-like devices are considered.
     *
     * A new Linx sensor is a new BLE device with a new MAC. When the user changes
     * sensors, the Linx app pairs and connects the new one — so a connected CGM
     * that differs from the saved one means the sensor was changed.
     */
    fun choose(
        saved: CgmDevice?,
        candidates: List<DeviceCandidate>,
        fallbackMac: String?,
    ): Selection? {
        val usable = candidates.filter { it.bonded && it.looksLikeCgm }
        val connected = usable.filter { it.connectedNow }

        if (saved != null) {
            val savedIsConnected = connected.any { it.device.mac.equals(saved.mac, ignoreCase = true) }
            if (!savedIsConnected && connected.size == 1) {
                return Selection(connected.single().device, SelectionReason.SENSOR_CHANGED)
            }
            return Selection(saved, SelectionReason.SAVED)
        }
        if (connected.size == 1) return Selection(connected.single().device, SelectionReason.ONLY_CONNECTED_CGM)
        if (connected.isEmpty() && usable.size == 1) return Selection(usable.single().device, SelectionReason.ONLY_BONDED_CGM)
        if (connected.isEmpty() && usable.isEmpty() && isValidMac(fallbackMac)) {
            return Selection(CgmDevice(fallbackMac!!.uppercase(), null), SelectionReason.BUILD_CONFIG_FALLBACK)
        }
        return null
    }
}
