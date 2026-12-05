package dev.veil.launcher.ui;

import org.junit.Test;
import org.w3c.dom.Element;

import java.io.File;
import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;

public class LauncherArtworkTest {
    private static Element xml(String path) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new File("src/main", path)).getDocumentElement();
    }

    private static Element child(Element parent, String tag) {
        return (Element) parent.getElementsByTagName(tag).item(0);
    }

    private static Element resource(String reference, String qualifier) throws Exception {
        String[] parts = reference.substring(1).split("/");
        return xml("res/" + parts[0] + qualifier + "/" + parts[1] + ".xml");
    }

    @Test public void tvBannerUsesTheRavinePaletteAtWidescreenSize() throws Exception {
        Element app = child(xml("AndroidManifest.xml"), "application");
        Element banner = resource(app.getAttribute("android:banner"), "");
        assertEquals("vector", banner.getTagName());
        assertEquals("320", banner.getAttribute("android:viewportWidth"));
        assertEquals("180", banner.getAttribute("android:viewportHeight"));
        assertEquals("@color/ravine_green", child(banner, "path").getAttribute("android:fillColor"));
        Element wordmark = (Element) banner.getElementsByTagName("path").item(1);
        assertEquals("@color/ravine_bone", wordmark.getAttribute("android:fillColor"));
    }

    @Test public void appPickerIconHasSeparateBackgroundAndVectorMark() throws Exception {
        Element app = child(xml("AndroidManifest.xml"), "application");
        Element icon = resource(app.getAttribute("android:icon"), "-anydpi-v26");
        assertEquals("adaptive-icon", icon.getTagName());
        assertEquals("@color/ravine_green", child(icon, "background").getAttribute("android:drawable"));
        Element mark = resource(child(icon, "foreground").getAttribute("android:drawable"), "");
        assertEquals("vector", mark.getTagName());
        assertEquals("@color/ravine_bone", child(mark, "path").getAttribute("android:fillColor"));
    }
}
