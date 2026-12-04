package com.example.linxlogger

import com.example.linxlogger.power.PowerAction
import com.example.linxlogger.power.PowerAdvice
import com.example.linxlogger.power.PowerStatus
import com.example.linxlogger.power.Vendor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerAdviceTest {

    @Test fun vendorDetection() {
        assertEquals(Vendor.SAMSUNG, Vendor.from("samsung"))
        assertEquals(Vendor.XIAOMI, Vendor.from("Xiaomi"))
        assertEquals(Vendor.XIAOMI, Vendor.from("POCO"))
        assertEquals(Vendor.HUAWEI, Vendor.from("HONOR"))
        assertEquals(Vendor.OTHER, Vendor.from("Google"))
        assertEquals(Vendor.OTHER, Vendor.from(null))
    }

    @Test fun pixelFullySetUpNeedsNothing() {
        val s = PowerStatus(Vendor.OTHER, ignoringBatteryOptimizations = true, backgroundRestricted = false)
        assertTrue(s.androidOk)
        assertTrue(PowerAdvice.steps(s).isEmpty())
    }

    @Test fun optimisedAppIsAskedToBeAllowlistedFirst() {
        val s = PowerStatus(Vendor.SAMSUNG, ignoringBatteryOptimizations = false, backgroundRestricted = false)
        assertFalse(s.androidOk)
        val steps = PowerAdvice.steps(s)
        assertEquals(PowerAction.REQUEST_IGNORE_OPTIMIZATIONS, steps.first().action)
        assertTrue(steps.any { it.text.startsWith("Samsung") })
    }

    @Test fun restrictedBackgroundIsReported() {
        val s = PowerStatus(Vendor.OTHER, ignoringBatteryOptimizations = true, backgroundRestricted = true)
        assertFalse(s.androidOk)
        assertEquals(listOf(PowerAction.APP_DETAILS), PowerAdvice.steps(s).map { it.action })
    }

    @Test fun xiaomiGetsAutostartAndBatterySaver() {
        val s = PowerStatus(Vendor.XIAOMI, ignoringBatteryOptimizations = true, backgroundRestricted = false)
        assertEquals(
            listOf(PowerAction.VENDOR_AUTOSTART, PowerAction.APP_DETAILS),
            PowerAdvice.steps(s).map { it.action }
        )
    }
}
