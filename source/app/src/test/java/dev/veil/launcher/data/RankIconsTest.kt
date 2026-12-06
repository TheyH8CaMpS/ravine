package dev.veil.launcher.data

import org.junit.Assert.assertEquals
import org.junit.Test

class RankIconsTest {
    @Test fun fullAndShortSlugsComeFromBothLabelAndPackage() {
        assertEquals(listOf("nuvio_tv", "nuvio"), iconGuesses("Nuvio TV", "com.nuvio.tv"))
        assertEquals(listOf("smarttube_beta", "smarttube", "vendor_smarttube_beta", "vendor_smarttube"),
            iconGuesses("SmartTube Beta", "com.vendor.smarttube.beta"))
        assertEquals(listOf("settings"), iconGuesses("", "com.android.settings"))
    }

    @Test fun labelAndPackageMatchesComeFirstInPackOrder() {
        val names = listOf("radio", "nuvio", "comic", "nuvio_tv", "moon", "vendor_studio", "star")
        assertEquals(listOf("nuvio", "nuvio_tv", "vendor_studio", "radio", "comic", "moon", "star"),
            rankIcons(names, "Nuvio TV", "com.vendor.player"))
    }
}
