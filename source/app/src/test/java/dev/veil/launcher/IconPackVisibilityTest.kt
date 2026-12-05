package dev.veil.launcher

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class IconPackVisibilityTest {
    @Test fun packageQueriesCoverInstalledIconPacks() {
        val manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/AndroidManifest.xml"))
        val queries = manifest.getElementsByTagName("queries").item(0) as Element
        fun declares(tag: String, name: String): Boolean {
            val nodes = queries.getElementsByTagName(tag)
            return (0 until nodes.length).any { (nodes.item(it) as Element).getAttribute("android:name") == name }
        }
        for (action in listOf("org.adw.launcher.THEMES", "com.novalauncher.THEME", "com.gau.go.launcherex.theme")) {
            assertTrue("Missing package query for $action", declares("action", action))
        }
        assertTrue("Missing Apex category query", declares("category", "com.anddoes.launcher.THEME"))
    }
}
