package org.opencardboardlink.mcvr

import org.junit.Assert.*
import org.junit.Test

class GameTest {
    @Test fun versions() {
        for (good in listOf("0.12.1", "0.14.3", "0.15.10.0", "1.0.9.1", "1.1.5.1", "1.16.221.01", "1.18.12.01")) assertEquals(good, Game.Fit.GOOD, Game.fit(good))
        for (old in listOf("0.6.1", "0.11.1", "0.12.0.b3")) assertEquals(old, Game.Fit.NO_CONTROLLERS, Game.fit(old))
        for (new in listOf("1.18.30.04", "1.20.1", "1.26.71.1", "26.52")) assertEquals(new, Game.Fit.NEW_RENDERER, Game.fit(new))
        for (odd in listOf(null, "", "beta", "99999999999.1.1")) assertEquals(Game.Fit.UNKNOWN, Game.fit(odd))
    }

    @Test fun preload() {
        assertTrue(Game.PROPERTY.length <= 31)
        assertEquals("LD_PRELOAD=/data/app/org.opencardboardlink.mcvr-1/lib/arm/libGLESvr.so", Game.preload("/data/app/org.opencardboardlink.mcvr-1/lib/arm/libGLESvr.so"))
        assertNull(Game.preload("/data/app/~~abcdefghijklmnopqrstuv==/org.opencardboardlink.mcvr-abcdefghijklmnopqrstuv==/lib/arm/libGLESvr.so"))
        assertNull(Game.preload("/data/a b;reboot"))
    }

    @Test fun optionsSurviveTheShell() {
        val before = Options("9", "com.x/.It's", 10001, 10002, "/lib", 0, false, true, listOf("fov=40.0", "k1=0.2"))
        val after = Options.parse(before.arguments().toTypedArray())
        assertEquals(before.arguments(), after.arguments())
        assertEquals("'com.x/.It'\\''s'", Options.quote(before.component))
    }

    @Test fun settings() {
        val values = Settings.values(ScreenSize.of(2560, 1440, 515f, 518f, 640), Viewer.CARDBOARD_V1, 0.5f, 0.6f, true)
            .associate { it.substringBefore('=') to it.substringAfter('=').toFloat() }
        assertEquals(0.126f, values.getValue("screenWidth"), 0.001f)
        assertEquals(0.032f, values.getValue("lensHeight"), 1e-4f)
        assertEquals(0.2205f, values.getValue("k1"), 1e-4f)
        assertEquals(40f, values.getValue("fov"), 0f)
    }
}
