package app.remoto.discovery.ssdp

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/** The interesting bits of a UPnP device description (root device). */
data class DeviceDescription(
    val friendlyName: String?,
    val manufacturer: String?,
    val modelName: String?,
)

/** Parses UPnP device description XML (also used for Roku's ECP root document). */
object DeviceDescriptionParser {

    /** @return `null` when [xml] is not well-formed or has no `device` element. */
    fun parse(xml: String): DeviceDescription? = runCatching {
        // Android's parser ignores most hardening features below: refuse any DTD up front (entity expansion / XXE).
        if (DOCTYPE.containsMatchIn(xml)) return null
        val document = newFactory().newDocumentBuilder().parse(InputSource(StringReader(xml)))
        val device = document.getElementsByTagNameLocal("device").firstOrNull() ?: return null
        DeviceDescription(
            friendlyName = device.childText("friendlyName"),
            manufacturer = device.childText("manufacturer"),
            modelName = device.childText("modelName"),
        )
    }.getOrNull()

    private val DOCTYPE = Regex("<!DOCTYPE", RegexOption.IGNORE_CASE)

    private fun newFactory() = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        isExpandEntityReferences = false
        // Hardening against XXE; not every platform parser supports every feature.
        runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
    }

    private fun org.w3c.dom.Document.getElementsByTagNameLocal(name: String): List<Element> {
        val nodes = getElementsByTagNameNS("*", name)
        return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
    }

    /** Text of the first direct child named [name] (ignoring namespaces), blank → `null`. */
    private fun Element.childText(name: String): String? {
        val children = childNodes
        for (i in 0 until children.length) {
            val child = children.item(i) as? Element ?: continue
            if ((child.localName ?: child.tagName) == name) return child.textContent?.trim()?.takeIf(String::isNotEmpty)
        }
        return null
    }
}
