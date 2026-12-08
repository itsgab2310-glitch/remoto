package app.remoto.discovery

import app.remoto.core.model.TvProtocol
import app.remoto.discovery.ssdp.DeviceDescription
import app.remoto.discovery.ssdp.DeviceDescriptionParser
import app.remoto.discovery.ssdp.SsdpResponse
import app.remoto.discovery.ssdp.SsdpResponseParser
import app.remoto.discovery.ssdp.SsdpTargets
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SsdpParsingTest {

    @Test
    fun `parses a Sony search response`() {
        val datagram = "HTTP/1.1 200 OK\r\n" +
            "CACHE-CONTROL: max-age=1800\r\n" +
            "EXT:\r\n" +
            "location: http://192.168.1.40:52323/dmr.xml\r\n" +
            "SERVER: Linux/4.9 UPnP/1.0 Sony-BDV/2.0\r\n" +
            "ST: urn:schemas-sony-com:service:ScalarWebAPI:1\r\n" +
            "USN: uuid:00000000-0000-1010-8000-aabbccddeeff::urn:schemas-sony-com:service:ScalarWebAPI:1\r\n\r\n"
        val response = SsdpResponseParser.parse(datagram, "192.168.1.40")!!
        assertThat(response).isEqualTo(
            SsdpResponse(
                host = "192.168.1.40",
                location = "http://192.168.1.40:52323/dmr.xml",
                st = "urn:schemas-sony-com:service:ScalarWebAPI:1",
                usn = "uuid:00000000-0000-1010-8000-aabbccddeeff::urn:schemas-sony-com:service:ScalarWebAPI:1",
                server = "Linux/4.9 UPnP/1.0 Sony-BDV/2.0",
            ),
        )
        assertThat(SsdpTargets.protocolFor(response)).isEqualTo(TvProtocol.SONY_BRAVIA)
    }

    @Test
    fun `maps every targeted ST and falls back to USN`() {
        fun proto(st: String?, usn: String? = null) = SsdpTargets.protocolFor(SsdpResponse("h", null, st, usn, null))
        assertThat(proto("roku:ecp")).isEqualTo(TvProtocol.ROKU_ECP)
        assertThat(proto("urn:samsung.com:device:RemoteControlReceiver:1")).isEqualTo(TvProtocol.SAMSUNG_TIZEN)
        assertThat(proto("urn:lge-com:service:webos-second-screen:1")).isEqualTo(TvProtocol.LG_WEBOS)
        assertThat(proto("upnp:rootdevice", "uuid:x::urn:schemas-sony-com:service:ScalarWebAPI:1")).isEqualTo(TvProtocol.SONY_BRAVIA)
        assertThat(proto("urn:schemas-upnp-org:device:InternetGatewayDevice:1")).isNull()
        assertThat(proto("urn:schemas-nds-com:device:SkyControl:2")).isEqualTo(TvProtocol.SKY_Q)
        assertThat(proto("urn:schemas-nds-com:device:SkyServe:2")).isEqualTo(TvProtocol.SKY_Q)
        assertThat(proto("upnp:rootdevice", "uuid:444D5376-3247-536B-7951-0019fbb9fe3c::urn:schemas-nds-com:device:SkyControl:2"))
            .isEqualTo(TvProtocol.SKY_Q)
    }

    @Test
    fun `location host wins over sender and missing location falls back`() {
        val withLocation = SsdpResponseParser.parse("HTTP/1.1 200 OK\nLOCATION: http://10.0.0.7:8060/\nST: roku:ecp\n", "10.0.0.99")!!
        assertThat(withLocation.host).isEqualTo("10.0.0.7")
        val without = SsdpResponseParser.parse("HTTP/1.1 200 OK\r\nST: roku:ecp\r\n", "10.0.0.99")!!
        assertThat(without.host).isEqualTo("10.0.0.99")
        assertThat(without.location).isNull()
    }

    @Test
    fun `accepts NOTIFY alive and rejects everything else`() {
        val alive = SsdpResponseParser.parse(
            "NOTIFY * HTTP/1.1\r\nNT: roku:ecp\r\nNTS: ssdp:alive\r\nLOCATION: http://10.0.0.7:8060/\r\n",
            "10.0.0.7",
        )
        assertThat(alive?.st).isEqualTo("roku:ecp")
        assertThat(SsdpResponseParser.parse("NOTIFY * HTTP/1.1\r\nNT: roku:ecp\r\nNTS: ssdp:byebye\r\n", "x")).isNull()
        assertThat(SsdpResponseParser.parse("M-SEARCH * HTTP/1.1\r\nST: ssdp:all\r\n", "x")).isNull()
        assertThat(SsdpResponseParser.parse("HTTP/1.1 404 Not Found\r\n", "x")).isNull()
        assertThat(SsdpResponseParser.parse("", "x")).isNull()
    }

    @Test
    fun `search message is well formed`() {
        val message = SsdpTargets.searchMessage("roku:ecp")
        assertThat(message).startsWith("M-SEARCH * HTTP/1.1\r\n")
        assertThat(message).contains("HOST: 239.255.255.250:1900\r\n")
        assertThat(message).contains("MAN: \"ssdp:discover\"\r\n")
        assertThat(message).contains("ST: roku:ecp\r\n")
        assertThat(message).endsWith("\r\n\r\n")
        assertThat(SsdpTargets.SEARCH_TARGETS.last()).isEqualTo("ssdp:all")
    }

    @Test
    fun `describes only interesting responses`() {
        assertThat(SsdpTargets.worthDescribing(SsdpResponse("h", "l", "urn:dial-multiscreen-org:service:dial:1", null, null))).isTrue()
        assertThat(SsdpTargets.worthDescribing(SsdpResponse("h", "l", "roku:ecp", null, null))).isTrue()
        assertThat(SsdpTargets.worthDescribing(SsdpResponse("h", "l", "urn:schemas-upnp-org:device:InternetGatewayDevice:1", null, null))).isFalse()
    }

    @Test
    fun `parses a namespaced UPnP description`() {
        val xml = """
            <?xml version="1.0"?>
            <root xmlns="urn:schemas-upnp-org:device-1-0" xmlns:av="urn:schemas-sony-com:av">
              <specVersion><major>1</major><minor>0</minor></specVersion>
              <device>
                <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
                <friendlyName> BRAVIA XR-55A80L </friendlyName>
                <manufacturer>Sony Corporation</manufacturer>
                <modelName>XR-55A80L</modelName>
                <av:X_ScalarWebAPI_DeviceInfo><av:X_ScalarWebAPI_BaseURL>http://192.168.1.40/sony</av:X_ScalarWebAPI_BaseURL></av:X_ScalarWebAPI_DeviceInfo>
                <deviceList><device><friendlyName>Embedded</friendlyName></device></deviceList>
              </device>
            </root>
        """.trimIndent()
        assertThat(DeviceDescriptionParser.parse(xml))
            .isEqualTo(DeviceDescription("BRAVIA XR-55A80L", "Sony Corporation", "XR-55A80L"))
    }

    @Test
    fun `parses Roku root without namespace and tolerates missing fields`() {
        val xml = "<root><device><friendlyName>Roku Ultra</friendlyName><modelName></modelName></device></root>"
        assertThat(DeviceDescriptionParser.parse(xml)).isEqualTo(DeviceDescription("Roku Ultra", null, null))
    }

    @Test
    fun `malformed or hostile XML yields null`() {
        assertThat(DeviceDescriptionParser.parse("<root><device>")).isNull()
        assertThat(DeviceDescriptionParser.parse("not xml")).isNull()
        assertThat(DeviceDescriptionParser.parse("<root/>")).isNull()
        val xxe = """<?xml version="1.0"?><!DOCTYPE r [<!ENTITY x SYSTEM "file:///etc/passwd">]><root><device><friendlyName>&x;</friendlyName></device></root>"""
        assertThat(DeviceDescriptionParser.parse(xxe)?.friendlyName.orEmpty()).doesNotContain("root:")
    }

    @Test
    fun `DTD in a device description is refused`() {
        val bomb = """<?xml version="1.0"?><!DOCTYPE r [<!ENTITY a "aaaa"><!ENTITY b "&a;&a;&a;&a;">]>""" +
            "<root><device><friendlyName>&b;</friendlyName></device></root>"
        assertThat(DeviceDescriptionParser.parse(bomb)).isNull()
    }

    @Test
    fun `LOCATION outside the LAN or with another scheme is ignored and the sender is used`() {
        val hostile = listOf(
            "http://203.0.113.5:8060/",
            "http://evil.example.com/desc.xml",
            "http://127.0.0.1:8080/",
            "http://localhost/",
            "file:///data/data/app.remoto/",
            "ftp://192.168.1.5/",
            "http://[::1]/",
            "http://[2001:db8::1]/",
        )
        hostile.forEach { location ->
            val response = SsdpResponseParser.parse("HTTP/1.1 200 OK\r\nLOCATION: $location\r\nST: roku:ecp\r\n", "192.168.1.9")!!
            assertThat(response.location).isNull()
            assertThat(response.host).isEqualTo("192.168.1.9")
        }
        val lan = listOf("http://172.20.1.2:8060/", "http://169.254.3.4/", "https://[fe80::1]:52323/", "http://[fd12::3]/")
        lan.forEach { location ->
            assertThat(SsdpResponseParser.parse("HTTP/1.1 200 OK\r\nLOCATION: $location\r\nST: roku:ecp\r\n", "x")!!.location)
                .isEqualTo(location)
        }
    }

    @Test
    fun `parses a Sky Q response, searches for it and controls it on 49160`() {
        val datagram = "HTTP/1.1 200 OK\r\n" +
            "CACHE-CONTROL: max-age=115\r\n" +
            "LOCATION: http://192.168.1.60:49153/description2.xml\r\n" +
            "SERVER: Linux/2.6.18.5, UPnP/1.0 SKY DLNADOC/1.50\r\n" +
            "ST: urn:schemas-nds-com:device:SkyControl:2\r\n" +
            "USN: uuid:444D5376-3247-536B-7951-0019fbb9fe3c::urn:schemas-nds-com:device:SkyControl:2\r\n\r\n"
        val response = SsdpResponseParser.parse(datagram, "192.168.1.60")!!
        assertThat(response.host).isEqualTo("192.168.1.60")
        assertThat(SsdpTargets.protocolFor(response)).isEqualTo(TvProtocol.SKY_Q)
        assertThat(SsdpTargets.worthDescribing(response)).isTrue()
        assertThat(SsdpTargets.controlPortFor(TvProtocol.SKY_Q)).isEqualTo(49160)
        assertThat(SsdpTargets.controlPortFor(TvProtocol.ROKU_ECP)).isNull()
        assertThat(SsdpTargets.SEARCH_TARGETS).contains(SsdpTargets.SKY_Q_CONTROL)
        assertThat(SsdpTargets.SEARCH_TARGETS.last()).isEqualTo(SsdpTargets.ALL)
    }

    @Test
    fun `a Sky Q LOCATION on a public address is not trusted`() {
        val response = SsdpResponseParser.parse(
            "HTTP/1.1 200 OK\r\nLOCATION: http://8.8.8.8:49153/description2.xml\r\nST: urn:schemas-nds-com:device:SkyControl:2\r\n",
            "192.168.1.60",
        )!!
        assertThat(response.location).isNull()
        assertThat(response.host).isEqualTo("192.168.1.60")
    }
}
