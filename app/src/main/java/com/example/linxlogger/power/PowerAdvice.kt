package com.example.linxlogger.power

/** Phone makers with their own aggressive background killers on top of Android's Doze. */
enum class Vendor {
    SAMSUNG, XIAOMI, HUAWEI, OTHER;

    companion object {
        fun from(manufacturer: String?): Vendor = when (manufacturer?.lowercase()?.trim()) {
            "samsung" -> SAMSUNG
            "xiaomi", "redmi", "poco" -> XIAOMI
            "huawei", "honor" -> HUAWEI
            else -> OTHER
        }
    }
}

/** Snapshot of everything that can stop us running in the background. */
data class PowerStatus(
    val vendor: Vendor,
    /** On Android's battery-optimisation allowlist (not throttled by Doze). */
    val ignoringBatteryOptimizations: Boolean,
    /** User set "Restricted" background usage (API 28+); always false below. */
    val backgroundRestricted: Boolean,
) {
    /** Android-level setup is fine (vendor settings can't be detected — they're only advised). */
    val androidOk: Boolean get() = ignoringBatteryOptimizations && !backgroundRestricted
}

/** One thing the user should do, with the screen to open for it. */
data class PowerStep(val text: String, val action: PowerAction?)

enum class PowerAction {
    /** System dialog "Let app always run in background?" (ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS). */
    REQUEST_IGNORE_OPTIMIZATIONS,
    /** App info screen — where Samsung's "Battery › Unrestricted" lives, and the fallback for everything. */
    APP_DETAILS,
    /** Vendor-specific screen (autostart / protected apps); falls back to APP_DETAILS. */
    VENDOR_AUTOSTART,
}

object PowerAdvice {

    fun steps(status: PowerStatus): List<PowerStep> = buildList {
        if (!status.ignoringBatteryOptimizations) {
            add(PowerStep("Allow LinxLogger to run in the background (battery optimisation off)", PowerAction.REQUEST_IGNORE_OPTIMIZATIONS))
        }
        if (status.backgroundRestricted) {
            add(PowerStep("Background usage is restricted — set Battery to “Unrestricted” in App info", PowerAction.APP_DETAILS))
        }
        when (status.vendor) {
            Vendor.SAMSUNG -> add(
                PowerStep(
                    "Samsung: App info › Battery › Unrestricted. This also keeps the app off " +
                        "“Sleeping apps” (Settings › Battery › Background usage limits).",
                    PowerAction.APP_DETAILS
                )
            )
            Vendor.XIAOMI -> {
                add(PowerStep("Xiaomi: enable Autostart for LinxLogger", PowerAction.VENDOR_AUTOSTART))
                add(PowerStep("Xiaomi: App info › Battery saver › No restrictions", PowerAction.APP_DETAILS))
            }
            Vendor.HUAWEI -> add(
                PowerStep(
                    "Huawei: Battery › App launch › LinxLogger › Manage manually, turn on all three switches",
                    PowerAction.VENDOR_AUTOSTART
                )
            )
            Vendor.OTHER -> Unit
        }
    }
}
