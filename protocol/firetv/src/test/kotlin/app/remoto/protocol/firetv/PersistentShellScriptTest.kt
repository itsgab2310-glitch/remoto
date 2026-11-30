package app.remoto.protocol.firetv

import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/**
 * The lines the controller writes to the persistent shell, fed to a real POSIX `sh` reading commands from stdin —
 * exactly how `shell:sh` runs them on the TV. `input` and `sendevent` are replaced by shell functions that log
 * their arguments.
 */
class PersistentShellScriptTest {
    private lateinit var dir: File
    private lateinit var log: File

    @Before
    fun setUp() {
        assumeTrue(File("/bin/sh").canExecute())
        dir = Files.createTempDirectory("firetv-sh").toFile()
        log = File(dir, "log")
    }

    @After
    fun tearDown() {
        if (::dir.isInitialized) dir.deleteRecursively()
    }

    @Test
    fun `typed text reaches input verbatim and the shell stays in sync`() {
        val hostile = listOf(
            "Rock'n'roll; \$(reboot) & `id` | \"quoted\" 100%",
            "it's", "a;reboot", "x && rm -rf /", "a|b", "\$HOME", "\${PATH}", "`id`", "\$(id)", "back\\slash",
            "tab\there", "*", "~", "#comment", "!", "''", "'\\''", "{ echo pwned; }", "\\", "'",
        )
        val lines = hostile.flatMap { text -> ShellCommands.inputText(text) + "echo next" }

        val output = runShell(lines + "echo END")

        assertThat(output.lines().last { it.isNotEmpty() }).isEqualTo("END")
        val typed = output.lines().filter { it.startsWith("input text ") }.map { it.removePrefix("input text ") }
        val expected = hostile.map { ShellCommands.toTypeable(it).replace('\t', ' ') }
        assertThat(typed.map { it.replace("%s", " ") }).isEqualTo(expected)
        // Every command line ran exactly once, and nothing else did.
        assertThat(output.lines().count { it == "next" }).isEqualTo(hostile.size)
        // Only `input` printed anything: no injected command ran (`echo pwned`, `id`, `reboot`…).
        assertThat(output.lines().filter { it.isNotEmpty() }.all { it.startsWith("input text ") || it == "next" || it == "END" })
            .isTrue()
    }

    @Test
    fun `a raw press injects down, sync, up, sync`() {
        val output = runShell(listOf(RawKeyCommands.press("/dev/input/event4", 106, 22), "echo END"))

        assertThat(log.readLines()).containsExactly(
            "sendevent /dev/input/event4 1 106 1",
            "sendevent /dev/input/event4 0 0 0",
            "sendevent /dev/input/event4 1 106 0",
            "sendevent /dev/input/event4 0 0 0",
        ).inOrder()
        assertThat(output).doesNotContain(RawKeyCommands.RAW_FAILED)
    }

    @Test
    fun `a failing sendevent reports it and falls back to input keyevent`() {
        val output = runShell(
            listOf(RawKeyCommands.press("/dev/input/event4", 106, 22), "echo END"),
            sendeventFails = true,
        )

        assertThat(output.lines()).containsAtLeast(RawKeyCommands.RAW_FAILED, "input keyevent 22", "END").inOrder()
    }

    @Test
    fun `a held key is released by the watchdog when UP never comes`() {
        runShell(listOf(RawKeyCommands.hold("/dev/input/event4", 103, 19, watchdogSeconds = 1)), waitMs = 1_800)

        assertThat(log.readLines()).containsExactly(
            "sendevent /dev/input/event4 1 103 1",
            "sendevent /dev/input/event4 0 0 0",
            "sendevent /dev/input/event4 1 103 0",
            "sendevent /dev/input/event4 0 0 0",
        ).inOrder()
    }

    @Test
    fun `release cancels the watchdog so it cannot cut a later hold short`() {
        runShell(
            listOf(
                RawKeyCommands.hold("/dev/input/event4", 103, 19, watchdogSeconds = 1),
                RawKeyCommands.release("/dev/input/event4", 103),
                RawKeyCommands.release("/dev/input/event4", 103), // a second UP: no watchdog left to kill
            ),
            waitMs = 1_800,
        )

        assertThat(log.readLines().count { it == "sendevent /dev/input/event4 1 103 0" }).isEqualTo(2) // the two UPs
        assertThat(log.readLines()).hasSize(6) // no third up from the watchdog
    }

    /** Runs [lines] in one `sh` reading stdin; waits [waitMs] before closing stdin. Returns stdout+stderr. */
    private fun runShell(lines: List<String>, sendeventFails: Boolean = false, waitMs: Long = 0): String {
        val process = ProcessBuilder("/bin/sh").redirectErrorStream(true).start()
        val prelude = listOf(
            "input() { printf '%s\\n' \"input \$*\"; }", // printf: dash's echo would interpret backslashes
            if (sendeventFails) {
                "sendevent() { return 1; }"
            } else {
                "sendevent() { echo \"sendevent \$*\" >> ${ShellCommands.quote(log.absolutePath)}; }"
            },
        )
        process.outputStream.bufferedWriter().let { writer ->
            (prelude + lines).forEach { writer.write(it + "\n") }
            writer.flush()
            if (waitMs > 0) Thread.sleep(waitMs)
            writer.close()
        }
        val output = process.inputStream.readBytes().decodeToString()
        check(process.waitFor(10, TimeUnit.SECONDS))
        if (!log.exists()) log.createNewFile()
        return output
    }
}
