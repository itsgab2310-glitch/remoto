package app.remoto.protocol.roku

import app.remoto.core.model.PowerState
import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Information reported by `GET /query/device-info`.
 * [wifiMac] / [ethernetMac] are normalized to `AA:BB:CC:DD:EE:FF` (or `null` when absent).
 */
data class RokuDeviceInfo(
    val friendlyName: String?,
    val modelName: String?,
    val vendorName: String?,
    /** `true` for a Roku TV (TCL, Hisense, ...), `false` for sticks / boxes / soundbars. */
    val isTv: Boolean,
    val supportsWakeOnWlan: Boolean,
    /** `wifi` or `ethernet` as reported by the device. */
    val networkType: String?,
    val wifiMac: String?,
    val ethernetMac: String?,
    /** Raw `power-mode` value (`PowerOn`, `DisplayOff`, `Ready`, `Headless`, ...). */
    val powerMode: String?,
) {
    val powerState: PowerState get() = powerStateOf(powerMode)

    /** MAC of the interface currently in use (per [networkType]), else whichever is reported. */
    val macAddress: String?
        get() = when (networkType?.lowercase()) {
            "ethernet" -> ethernetMac ?: wifiMac
            else -> wifiMac ?: ethernetMac
        }
}

/** A channel (app) installed on the Roku, from `GET /query/apps`. */
data class RokuApp(val id: String, val name: String, val type: String?)

internal fun powerStateOf(mode: String?): PowerState = when (mode?.trim()?.lowercase()) {
    "poweron" -> PowerState.ON
    "displayoff", "ready", "headless", "standby", "suspend" -> PowerState.STANDBY
    else -> PowerState.UNKNOWN
}

internal fun normalizeMac(raw: String?): String? {
    val hex = raw?.filter { it.isLetterOrDigit() }?.uppercase() ?: return null
    if (hex.length != 12 || hex.any { it !in '0'..'9' && it !in 'A'..'F' }) return null
    if (hex == "000000000000") return null
    return hex.chunked(2).joinToString(":")
}

/**
 * Hardened XML parsing for ECP responses: DOCTYPE declarations (and therefore entities / XXE / billion laughs)
 * are rejected before parsing, and the parser is configured to refuse them as well where it supports it
 * (Android's parser ignores most of these features, hence the explicit pre-check).
 */
internal object RokuXml {

    private val DOCTYPE = Regex("<!\\s*(DOCTYPE|ENTITY)", RegexOption.IGNORE_CASE)

    fun parseDeviceInfo(xml: String): RokuDeviceInfo {
        val root = parse(xml, "device-info")
        val fields = root.childElements().associate { it.tagName to it.textContent.trim() }
        fun text(name: String) = fields[name]?.takeIf { it.isNotEmpty() }
        fun flag(name: String) = text(name).equals("true", ignoreCase = true)
        return RokuDeviceInfo(
            friendlyName = text("friendly-device-name") ?: text("user-device-name") ?: text("default-device-name"),
            modelName = text("model-name"),
            vendorName = text("vendor-name"),
            isTv = flag("is-tv"),
            supportsWakeOnWlan = flag("supports-wake-on-wlan"),
            networkType = text("network-type"),
            wifiMac = normalizeMac(text("wifi-mac")),
            ethernetMac = normalizeMac(text("ethernet-mac")),
            powerMode = text("power-mode"),
        )
    }

    fun parseApps(xml: String): List<RokuApp> =
        parse(xml, "apps").childElements()
            .filter { it.tagName == "app" }
            .mapNotNull { app ->
                val id = app.getAttribute("id").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                RokuApp(id, app.textContent.trim(), app.getAttribute("type").takeIf { it.isNotEmpty() })
            }

    private fun parse(xml: String, expectedRoot: String): Element {
        if (DOCTYPE.containsMatchIn(xml)) throw malformed(expectedRoot, "DOCTYPE not allowed")
        val document = try {
            factory().newDocumentBuilder().apply { setEntityResolver { _, _ -> InputSource(StringReader("")) } }
                .parse(InputSource(StringReader(xml)))
        } catch (e: Exception) {
            throw malformed(expectedRoot, e.message, e)
        }
        val root = document.documentElement
        if (root == null || root.tagName != expectedRoot) throw malformed(expectedRoot, "unexpected root ${root?.tagName}")
        return root
    }

    private fun factory(): DocumentBuilderFactory = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = false
        isValidating = false
        trySet { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
        trySet { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        trySet { setFeature("http://xml.org/sax/features/external-general-entities", false) }
        trySet { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        trySet { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        trySet { setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "") }
        trySet { setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "") }
        trySet { isXIncludeAware = false }
        trySet { isExpandEntityReferences = false }
    }

    private inline fun trySet(block: () -> Unit) {
        try {
            block()
        } catch (_: Exception) {
            // Not supported by this platform's parser (e.g. Android); the DOCTYPE pre-check still applies.
        } catch (_: AbstractMethodError) {
        }
    }

    private fun Element.childElements(): List<Element> {
        val nodes = childNodes
        return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
    }

    private fun malformed(what: String, detail: String?, cause: Throwable? = null) =
        TvException(TvError.Protocol("Malformed Roku $what response"), detail, cause)
}
