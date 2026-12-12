package com.csc.mitv.system

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class DeviceProfileTest {
    private val json = java.io.File("src/main/assets/devices.json").readText()

    /** Only Mi TV 4 / 4A / 4X / 3S and Mi Box 4 are shipped; everything else matches nothing. */
    @Test fun onlyTheSupportedModelsAreInTheTable() {
        assertNotNull(DeviceProfile.match(json, "MiTV4-ANSM0", 22, 8))
        assertNotNull(DeviceProfile.match(json, "MiTV4A", 21))
        assertNull(DeviceProfile.match(json, "MiTV-NSOP0", 22))
        assertNull(DeviceProfile.match(json, "MiTV_MFTR0", 0))
        assertNull(DeviceProfile.match(json, "MiTV-MFFU1", 0))
        assertNull(DeviceProfile.match(json, "MiTV_ANTL0", 0))
        assertNull(DeviceProfile.match(json, "MiTV_MFZP0", 0))
        assertNull(DeviceProfile.match(json, "MiTV-MFTP0", 0))
        assertNull(DeviceProfile.match(json, "MiTV-MTTP0", 0))
        assertNull(DeviceProfile.match(json, "WTV43K1J", 0))
    }

    /** MiTV4-ANSM0: the fallback only below firmware 22 (#375). */
    @Test fun firmwareConditionHolds() {
        assertEquals(mapOf(7 to 23), DeviceProfile.match(json, "MiTV4-ANSM0", 8)!!.xiaomiFallbackSourceIds)
        assertEquals(mapOf(7 to 23), DeviceProfile.match(json, "MiTV4A", 21)!!.xiaomiFallbackSourceIds)
        assertNull(DeviceProfile.match(json, "MiTV4-ANSM0", 22, 4))
        // From 22.8 the registered HDMI3 service is the HDMI 1 port, source 23 (#592, #584).
        assertEquals(mapOf(7 to 23, 6 to 24, 5 to 25), DeviceProfile.match(json, "MiTV4-ANSM0", 22, 8)!!.xiaomiSourceIds)
        assertEquals(mapOf(7 to 23, 6 to 24, 5 to 25), DeviceProfile.match(json, "MiTV4-ANSM0", 22, 11)!!.xiaomiSourceIds)
        assertEquals("HDMI 1", DeviceProfile.match(json, "MiTV4-ANSM0", 23, 0)!!.labels[7])
    }

    @Test fun jsonRoundTrips() {
        val p = DeviceProfile(setOf(8, 3), mapOf(6 to "HDMI 1"), mapOf(6 to 23), mapOf(7 to 25), true,
            ignoresScreenBrightness = true)
        val back = DeviceProfile.parse(JSONObject(p.toJson().toString()))
        assertEquals(p.hiddenHardware, back.hiddenHardware)
        assertEquals(p.labels, back.labels)
        assertEquals(p.xiaomiSourceIds, back.xiaomiSourceIds)
        assertEquals(p.xiaomiFallbackSourceIds, back.xiaomiFallbackSourceIds)
        assertTrue(back.ignoresPictureBacklight)
        assertTrue(back.ignoresScreenBrightness)
        assertTrue(DeviceProfile().isEmpty)
        assertFalse(DeviceProfile(ignoresScreenBrightness = true).isEmpty)
        assertTrue(DeviceProfile(ignoresScreenBrightness = true).toJson().optBoolean("ignoresScreenBrightness"))
        assertEquals("{}", DeviceProfile().toJson().toString())
    }

    @Test fun ownProfileReplacesAndResets() {
        val context = RuntimeEnvironment.getApplication()
        assertTrue(DeviceProfile.setOwn(context, """{"hidden":[8],"xiaomiSources":{"6":24}}"""))
        assertEquals(DeviceProfile.Origin.ThisTv, DeviceProfile.origin(context))
        assertEquals(mapOf(6 to 24), DeviceProfile.current(context).xiaomiSourceIds)

        assertFalse(DeviceProfile.setOwn(context, "not json"))
        assertEquals(mapOf(6 to 24), DeviceProfile.current(context).xiaomiSourceIds)
        assertFalse(DeviceProfile.setOwn(context, """{"labels":{"HW6":"x"}}"""))

        assertTrue(DeviceProfile.setOwn(context, null as String?))
        assertTrue(DeviceProfile.origin(context) != DeviceProfile.Origin.ThisTv)
    }
}
