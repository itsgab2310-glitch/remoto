package app.remoto.protocol.firetv

import app.remoto.core.model.RemoteKey
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RawInputTest {

    // ---- getevent ------------------------------------------------------------------------------

    @Test
    fun `getevent -i lists every device with ids, event types and key codes`() {
        val devices = Getevent.parse(InputSamples.GETEVENT_I)

        assertThat(devices.map { it.path }).containsExactly(
            "/dev/input/event0", "/dev/input/event1", InputSamples.REMOTE, InputSamples.KEYBOARD, "/dev/input/event6",
        ).inOrder()
        val remote = devices.single { it.path == InputSamples.REMOTE }
        assertThat(remote.name).isEqualTo("Amazon Fire TV Remote")
        assertThat(remote.bus).isEqualTo(0x0005)
        assertThat(remote.vendor).isEqualTo(0x1949)
        assertThat(remote.product).isEqualTo(0x0404)
        assertThat(remote.version).isEqualTo(0x0001) // not the driver "version:  1.0.1"
        assertThat(remote.eventTypes).containsExactly(0x01, 0x04, 0x11, 0x14)
        assertThat(remote.keys).containsExactly(
            102, 103, 105, 106, 108, 113, 114, 115, 139, 158, 164, 168, 172, 208, 353, 582,
        )
        // MSC/LED/REP codes are not keys; neither are ABS axes of the touch panel.
        val touch = devices.first()
        assertThat(touch.keys).containsExactly(139, 158, 172, 330)
        assertThat(touch.eventTypes).containsExactly(0x01, 0x03)
        assertThat(devices.single { it.name == "mtk-kpd" }.keys).containsExactly(114, 115, 116)
    }

    @Test
    fun `getevent -lp labels are understood, including hex codes without a label`() {
        val devices = Getevent.parse(InputSamples.GETEVENT_LP)

        val remote = devices.single { it.name == "AR" }
        assertThat(remote.path).isEqualTo("/dev/input/event2")
        assertThat(remote.vendor).isNull()
        assertThat(remote.keys).containsExactly(102, 103, 105, 106, 108, 139, 158, 164, 168, 172, 208, 353, 0xf7)
        val sensor = devices.single { it.name == "accelerometer" }
        assertThat(sensor.keys).isEmpty()
        assertThat(sensor.eventTypes).containsExactly(0x03)
    }

    @Test
    fun `garbage or errors parse to no devices`() {
        assertThat(Getevent.parse("")).isEmpty()
        assertThat(Getevent.parse("/system/bin/sh: getevent: not found")).isEmpty()
        assertThat(Getevent.parse("could not open /dev/input/event3, Permission denied")).isEmpty()
    }

    // ---- device selection ----------------------------------------------------------------------

    @Test
    fun `ranking keeps D-pad devices only, remote first, pointer devices last`() {
        val ranked = InputProbe.rank(Getevent.parse(InputSamples.GETEVENT_I))

        // Touch panel (no arrows) and power/volume keypad are excluded.
        assertThat(ranked.map { it.path })
            .containsExactly(InputSamples.REMOTE, InputSamples.KEYBOARD, "/dev/input/event6").inOrder()
        assertThat(InputProbe.rank(Getevent.parse(InputSamples.GETEVENT_LP)).map { it.name }).containsExactly("AR")
    }

    @Test
    fun `devices at unexpected paths are never candidates`() {
        val dpad = setOf(103, 105, 106, 108, 28)
        val devices = listOf(
            InputDeviceInfo("/dev/input/event1;reboot", "remote", keys = dpad),
            InputDeviceInfo("/dev/uinput", "remote", keys = dpad),
            InputDeviceInfo("/dev/input/event7", "remote", keys = dpad),
        )
        assertThat(InputProbe.rank(devices).map { it.path }).containsExactly("/dev/input/event7")
    }

    @Test
    fun `layout candidates follow Android's search order`() {
        val remote = Getevent.parse(InputSamples.GETEVENT_I).single { it.path == InputSamples.REMOTE }

        val candidates = InputProbe.layoutCandidates(remote)

        assertThat(candidates.first()).isEqualTo("/odm/usr/keylayout/Vendor_1949_Product_0404_Version_0001.kl")
        assertThat(candidates).containsAtLeast(
            "/odm/usr/keylayout/Vendor_1949_Product_0404_Version_0001.kl",
            "/system/usr/keylayout/Vendor_1949_Product_0404_Version_0001.kl",
            "/odm/usr/keylayout/Vendor_1949_Product_0404.kl",
            "/system/usr/keylayout/Vendor_1949_Product_0404.kl",
            "/system/usr/keylayout/Amazon_Fire_TV_Remote.kl",
            "/system/usr/keylayout/Generic.kl",
        ).inOrder()
        assertThat(candidates.last()).isEqualTo("/data/system/devices/usr/keylayout/Generic.kl")
        // Without vendor/product ids, only the device name and Generic.
        val keyboard = InputDeviceInfo("/dev/input/event5", "Virtual Keyboard", vendor = 0, product = 0)
        assertThat(InputProbe.layoutCandidates(keyboard).map { it.substringAfterLast('/') }.distinct())
            .containsExactly("Virtual_Keyboard.kl", "Generic.kl").inOrder()
    }

    @Test
    fun `probe script quotes layout paths and checks writability with a real event`() {
        val hostile = InputDeviceInfo("/dev/input/event3", "Remote'; reboot; '", keys = emptySet())

        val script = InputProbe.probeScript(listOf(hostile))

        assertThat(script).startsWith("echo remoto:dev /dev/input/event3; ")
        assertThat(script).contains("if test -w /dev/input/event3 && sendevent /dev/input/event3 0 0 0 2>/dev/null")
        // The name is canonicalized ([A-Za-z0-9_-] only), so nothing of it can reach the shell unquoted.
        assertThat(script).contains("'/system/usr/keylayout/Remote___reboot___.kl'")
        assertThat(script).doesNotContain("reboot;")
    }

    @Test
    fun `probe output is split per device`() {
        val results = InputProbe.parseProbe(InputSamples.PROBE_OUTPUT)

        val remote = results.getValue(InputSamples.REMOTE)
        assertThat(remote.writable).isTrue()
        assertThat(remote.layoutFile).isEqualTo(InputSamples.REMOTE_LAYOUT)
        assertThat(remote.layout!!.scanCodesFor("DPAD_UP")).containsExactly(103)
        val keyboard = results.getValue(InputSamples.KEYBOARD)
        assertThat(keyboard.writable).isFalse()
        assertThat(keyboard.layoutFile).isEqualTo("/system/usr/keylayout/Generic.kl")
    }

    @Test
    fun `the first writable candidate with a D-pad layout is chosen`() {
        val ranked = InputProbe.rank(Getevent.parse(InputSamples.GETEVENT_I))

        val chosen = InputProbe.choose(ranked, InputProbe.parseProbe(InputSamples.PROBE_OUTPUT))!!

        assertThat(chosen.device.path).isEqualTo(InputSamples.REMOTE)
        assertThat(chosen.layoutFile).isEqualTo(InputSamples.REMOTE_LAYOUT)
    }

    @Test
    fun `non-writable devices and layouts without the D-pad are skipped`() {
        val ranked = InputProbe.rank(Getevent.parse(InputSamples.GETEVENT_I))
        val remoteNotWritable = InputSamples.PROBE_OUTPUT.replaceFirst("remoto:writable\n", "")
        assertThat(InputProbe.choose(ranked, InputProbe.parseProbe(remoteNotWritable))).isNull()

        // The keyboard is writable and its Generic.kl has the D-pad: it is chosen when the remote is not usable.
        val keyboardOnly = "remoto:dev ${InputSamples.KEYBOARD}\nremoto:writable\n" +
            "remoto:kl /system/usr/keylayout/Generic.kl\nkey 103 DPAD_UP\nkey 108 DPAD_DOWN\nkey 105 DPAD_LEFT\n" +
            "key 106 DPAD_RIGHT\nkey 353 DPAD_CENTER\n"
        assertThat(InputProbe.choose(ranked, InputProbe.parseProbe(keyboardOnly))!!.device.path)
            .isEqualTo(InputSamples.KEYBOARD)

        val noSelect = keyboardOnly.replace("key 353 DPAD_CENTER\n", "")
        assertThat(InputProbe.choose(ranked, InputProbe.parseProbe(noSelect))).isNull()
    }

    @Test
    fun `a device without a readable layout uses the built-in Generic subset`() {
        val ranked = InputProbe.rank(Getevent.parse(InputSamples.GETEVENT_I))
        val chosen = InputProbe.choose(ranked, mapOf(InputSamples.REMOTE to InputProbe.ProbeResult(true, null, null)))!!
        assertThat(chosen.layoutFile).isNull()
        assertThat(chosen.scanCodes[RemoteKey.OK]).isEqualTo(353)
        assertThat(chosen.scanCodes[RemoteKey.HOME]).isEqualTo(172)
    }

    // ---- key layout & resolution ---------------------------------------------------------------

    @Test
    fun `kl parser reads key lines and ignores usages, leds, comments and flags`() {
        val layout = KeyLayout.parse(InputSamples.REMOTE_KL)

        assertThat(layout.scanCodesFor("HOME")).containsExactly(102, 172).inOrder()
        assertThat(layout.scanCodesFor("SEARCH")).containsExactly(582) // not the `key usage` line
        assertThat(layout.entries.single { it.scanCode == 582 }.flags).containsExactly("WAKE")
        assertThat(layout.scanCodesFor("SETTINGS")).isEmpty() // FUNCTION mapping needs the Fn modifier
        assertThat(layout.entries.map { it.label }).doesNotContain("CAPS_LOCK")
    }

    @Test
    fun `keys resolve to declared scan codes producing the same Android key`() {
        val remote = Getevent.parse(InputSamples.GETEVENT_I).single { it.path == InputSamples.REMOTE }

        val codes = InputProbe.resolve(remote, KeyLayout.parse(InputSamples.REMOTE_KL))

        assertThat(codes).containsExactly(
            RemoteKey.UP, 103, RemoteKey.DOWN, 108, RemoteKey.LEFT, 105, RemoteKey.RIGHT, 106,
            RemoteKey.OK, 353, // 28 comes first in the layout but the remote does not declare it
            RemoteKey.BACK, 158, RemoteKey.HOME, 102, RemoteKey.MENU, 139,
            RemoteKey.PLAY_PAUSE, 164, RemoteKey.REWIND, 168, RemoteKey.FAST_FORWARD, 208,
            RemoteKey.VOLUME_UP, 115, RemoteKey.VOLUME_DOWN, 114, RemoteKey.MUTE, 113, RemoteKey.SEARCH, 582,
        )
    }

    @Test
    fun `power keys are never resolved for sendevent`() {
        val device = InputDeviceInfo("/dev/input/event1", "kbd", keys = setOf(116, 142, 143))
        val layout = KeyLayout.parse("key 116 POWER WAKE\nkey 142 SLEEP\nkey 143 WAKEUP")
        assertThat(InputProbe.resolve(device, layout)).isEmpty()
    }

    @Test
    fun `every remote key has an Android key label matching its key code`() {
        val labels = RemoteKey.entries.map { it.androidKeyLabel }
        assertThat(labels).containsNoDuplicates()
        assertThat(RemoteKey.OK.androidKeyLabel).isEqualTo("DPAD_CENTER")
        assertThat(RemoteKey.MUTE.androidKeyLabel).isEqualTo("VOLUME_MUTE")
        assertThat(RemoteKey.DIGIT_7.androidKeyLabel).isEqualTo("7")
    }

    // ---- sendevent lines -----------------------------------------------------------------------

    @Test
    fun `press line injects down, sync, up, sync and falls back to input keyevent`() {
        assertThat(RawKeyCommands.press("/dev/input/event4", 106, 22)).isEqualTo(
            "sendevent /dev/input/event4 1 106 1&&sendevent /dev/input/event4 0 0 0&&" +
                "sendevent /dev/input/event4 1 106 0&&sendevent /dev/input/event4 0 0 0" +
                "||{ echo remoto:raw-failed;input keyevent 22;}",
        )
    }

    @Test
    fun `hold line arms a release watchdog that release cancels`() {
        val hold = RawKeyCommands.hold("/dev/input/event4", 172, 3)
        assertThat(hold).startsWith(
            "sendevent /dev/input/event4 1 172 1&&sendevent /dev/input/event4 0 0 0" +
                "||{ echo remoto:raw-failed;input keyevent --longpress 3;};",
        )
        assertThat(hold).contains("(sleep ${RawKeyCommands.HOLD_WATCHDOG_SECONDS};sendevent /dev/input/event4 1 172 0")
        assertThat(hold).endsWith("& remoto_hold_172=\$!")
        assertThat(RawKeyCommands.release("/dev/input/event4", 172)).isEqualTo(
            "kill \$remoto_hold_172 2>/dev/null;unset remoto_hold_172;" +
                "sendevent /dev/input/event4 1 172 0&&sendevent /dev/input/event4 0 0 0",
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `sendevent lines reject unexpected device paths`() {
        RawKeyCommands.press("/dev/input/event4;reboot", 106, 22)
    }
}
