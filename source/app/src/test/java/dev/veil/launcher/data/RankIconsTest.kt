package dev.veil.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Test

class RankIconsTest {
    @Test fun labelAndPackageMatchesComeFirstInPackOrder() {
        val names = listOf("radio", "nuvio", "comic", "nuvio_tv", "moon", "vendor_studio", "star")
        assertEquals(listOf("nuvio", "nuvio_tv", "vendor_studio", "radio", "comic", "moon", "star"),
            rankIcons(names, "Nuvio TV", "com.vendor.player"))
    }
}
