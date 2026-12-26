package io.github.al0new0lf.carscanner

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The README promises that nothing leaves the phone on its own, so Android's cloud backup must skip the app. */
class BackupRulesTest {

    /** Everywhere Android would back up from. */
    private val domains = listOf(
        "root", "file", "database", "sharedpref", "external",
        "device_root", "device_file", "device_database", "device_sharedpref",
    )

    private fun elements(file: String, tag: String): List<Element> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main", file))
        val nodes = document.getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    @Test
    fun cloudBackupTakesNothing() {
        val application = elements("AndroidManifest.xml", "application").single()
        assertEquals("@xml/data_extraction_rules", application.getAttribute("android:dataExtractionRules"))

        val rules = elements("res/xml/data_extraction_rules.xml", "cloud-backup").single().getElementsByTagName("*")
        assertEquals(
            domains.map { "exclude $it ." },
            (0 until rules.length).map { rules.item(it) as Element }
                .map { "${it.tagName} ${it.getAttribute("domain")} ${it.getAttribute("path")}" },
        )
    }
}
