package app.remoto.protocol.firetv

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class FireTvPointerTest {
    @Test fun `screen size prefers the override`() {
        assertThat(PointerCommands.parseScreenSize("Physical size: 1920x1080\n")).isEqualTo(1920 to 1080)
        assertThat(PointerCommands.parseScreenSize("Physical size: 3840x2160\r\nOverride size: 1920x1080\r\n")).isEqualTo(1920 to 1080)
        assertThat(PointerCommands.parseScreenSize("cmd: Can't find service: window")).isNull()
    }

    @Test fun `virtual cursor starts centred and is clamped`() {
        val cursor = VirtualCursor(1920, 1080)
        assertThat(cursor.x to cursor.y).isEqualTo(960 to 540)
        cursor.moveBy(-5_000, 10_000)
        assertThat(cursor.x to cursor.y).isEqualTo(0 to 1079)
        cursor.moveBy(5_000, -5_000)
        assertThat(cursor.x to cursor.y).isEqualTo(1919 to 0)
    }

    @Test fun `coalescer sums moves and spaces flushes`() {
        val moves = MoveCoalescer(intervalMs = 120)
        assertThat(moves.take(0)).isNull()
        moves.add(3, 1)
        moves.add(4, -2)
        assertThat(moves.waitBeforeFlush(now = 1_000)).isEqualTo(0)
        assertThat(moves.take(1_000)).isEqualTo(7 to -1)
        moves.add(1, 1)
        assertThat(moves.waitBeforeFlush(now = 1_050)).isEqualTo(70)
        assertThat(moves.waitBeforeFlush(now = 1_200)).isEqualTo(0)
        assertThat(moves.take(1_200)).isEqualTo(1 to 1)
        assertThat(moves.take(1_300)).isNull()
    }

    @Test fun `mouse detection needs relative axes and a left button`() {
        val mouse = InputDeviceInfo("/dev/input/event4", "Mouse", eventTypes = setOf(1, 2), keys = setOf(0x110))
        val remote = InputDeviceInfo("/dev/input/event2", "Remote", eventTypes = setOf(1), keys = setOf(103, 108))
        val wheelOnly = InputDeviceInfo("/dev/input/event5", "Knob", eventTypes = setOf(2))
        assertThat(PointerCommands.findMouse(listOf(remote, wheelOnly, mouse))).isEqualTo(mouse)
        assertThat(PointerCommands.findMouse(listOf(remote))).isNull()
    }

    @Test fun `commands are integers only and reject odd device paths`() {
        val dev = "/dev/input/event3"
        assertThat(PointerCommands.rawMove(dev, 0, 4)).isEqualTo("sendevent $dev 2 1 4;sendevent $dev 0 0 0")
        assertThat(PointerCommands.rawClick(dev))
            .isEqualTo("sendevent $dev 1 272 1;sendevent $dev 0 0 0;sendevent $dev 1 272 0;sendevent $dev 0 0 0")
        assertThat(PointerCommands.rawScroll(dev, 0, -10)).isEqualTo("sendevent $dev 2 8 1;sendevent $dev 0 0 0")
        assertThat(PointerCommands.rawScroll(dev, 0, 0)).isNull()
        assertThat(PointerCommands.injectedTap(12, 34)).isEqualTo("input mouse tap 12 34")
        assertThrows(IllegalArgumentException::class.java) { PointerCommands.rawMove("/dev/input/event3;reboot", 1, 1) }
        assertThrows(IllegalArgumentException::class.java) { PointerCommands.writableProbe("/sdcard/x") }
    }

    @Test fun `injected scroll drags against the scroll direction, within the screen`() {
        val cursor = VirtualCursor(1000, 600)
        assertThat(PointerCommands.injectedScroll(cursor, 0, 100)).isEqualTo("input touchscreen swipe 500 300 500 200 150")
        assertThat(PointerCommands.injectedScroll(cursor, 0, -5_000)).isEqualTo("input touchscreen swipe 500 300 500 500 150")
        assertThat(PointerCommands.injectedScroll(cursor, 0, 0)).isNull()
    }
}
