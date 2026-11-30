package app.remoto.protocol.firetv

import app.remoto.core.model.KnownApp
import app.remoto.core.model.PowerState
import com.google.common.truth.Truth.assertThat
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

class ShellCommandsTest {

    // ---- quoting -------------------------------------------------------------------------------

    @Test
    fun `quote wraps in single quotes and escapes embedded single quotes`() {
        assertThat(ShellCommands.quote("abc")).isEqualTo("'abc'")
        assertThat(ShellCommands.quote("it's")).isEqualTo("'it'\\''s'")
        assertThat(ShellCommands.quote("")).isEqualTo("''")
    }

    @Test
    fun `quoted arguments reach the program verbatim through a real POSIX shell`() {
        assumeTrue(File("/bin/sh").canExecute())
        val hostile = listOf(
            "a b", "it's", "\"double\"", "a;reboot", "x && rm -rf /", "a|b", "\$HOME", "\${PATH}", "`id`", "\$(id)",
            "back\\slash", "line\nbreak", "tab\there", "*", "~", "#comment", "%s", "!", "''", "'\\''",
        ) // Non-ASCII is left out: the test JVM may pass process arguments in a non-UTF-8 locale.
        for (value in hostile) {
            assertThat(runSh("printf '%s' ${ShellCommands.quote(value)}")).isEqualTo(value)
        }
    }

    // ---- input text ----------------------------------------------------------------------------

    @Test
    fun `spaces are encoded as percent-s`() {
        assertThat(ShellCommands.inputText("hello world")).containsExactly("input text 'hello%sworld'")
    }

    @Test
    fun `shell metacharacters stay inside single quotes`() {
        assertThat(ShellCommands.inputText("a;b&c|d\$e`f`")).containsExactly("input text 'a;b&c|d\$e`f`'")
        assertThat(ShellCommands.inputText("don't")).containsExactly("input text 'don'\\''t'")
    }

    @Test
    fun `typed text survives the shell exactly as input text expects it`() {
        assumeTrue(File("/bin/sh").canExecute())
        val text = "Rock'n'roll; \$(reboot) & `id` | \"quoted\" 100%"
        val command = ShellCommands.inputText(text).single()
        // Replace the `input` binary with printf to see the argument the TV would receive.
        val received = runSh(command.replaceFirst("input text ", "printf '%s' "))
        assertThat(received.replace("%s", " ")).isEqualTo(text)
    }

    @Test
    fun `a literal percent followed by s is split so it is not read as a space`() {
        assertThat(ShellCommands.inputText("50%sale")).containsExactly("input text '50%' && input text 'sale'")
        // `%` followed by an encoded space is fine: `input` reads `%%s` as `%` + space.
        assertThat(ShellCommands.inputText("50% off")).containsExactly("input text '50%%soff'")
    }

    @Test
    fun `line breaks become ENTER presses and tabs spaces`() {
        assertThat(ShellCommands.inputText("one\r\ntwo\nthree\tfour")).containsExactly(
            "input text 'one' && input keyevent 66 && input text 'two' && input keyevent 66 && input text 'three%sfour'",
        )
    }

    @Test
    fun `accents are stripped, typography normalized and untypeable characters dropped`() {
        assertThat(ShellCommands.toTypeable("perché è così")).isEqualTo("perche e cosi")
        assertThat(ShellCommands.toTypeable("l’amica “ciao” — ok…")).isEqualTo("l'amica \"ciao\" - ok...")
        assertThat(ShellCommands.toTypeable("pizza 🍕 €5 日本 \u0000\u0007")).isEqualTo("pizza  5  ")
        assertThat(ShellCommands.inputText("😀")).isEmpty()
    }

    @Test
    fun `long text is chunked into bounded commands`() {
        val commands = ShellCommands.inputText("a".repeat(2_000))
        assertThat(commands.size).isGreaterThan(1)
        assertThat(commands.all { it.length <= 1_500 }).isTrue()
        val typed = commands.joinToString("") { cmd ->
            Regex("input text '([a]+)'").findAll(cmd).joinToString("") { it.groupValues[1] }
        }
        assertThat(typed).isEqualTo("a".repeat(2_000))
    }

    // ---- keys ----------------------------------------------------------------------------------

    @Test
    fun `key events are batched in one input call`() {
        assertThat(ShellCommands.keyEvents(listOf(22), longPress = false)).isEqualTo("input keyevent 22")
        assertThat(ShellCommands.keyEvents(listOf(22, 22, 23), longPress = false)).isEqualTo("input keyevent 22 22 23")
        assertThat(ShellCommands.keyEvents(listOf(3), longPress = true)).isEqualTo("input keyevent --longpress 3")
    }

    // ---- apps ----------------------------------------------------------------------------------

    @Test
    fun `Fire TV package table prefers Amazon builds and falls back to the Android package`() {
        assertThat(KnownApp.NETFLIX.fireTvPackages).containsExactly("com.netflix.ninja")
        assertThat(KnownApp.YOUTUBE.fireTvPackages).containsExactly(
            "com.amazon.firetv.youtube", "com.amazon.firetv.youtube.tv", "com.google.android.youtube.tv",
        ).inOrder()
        assertThat(KnownApp.PRIME_VIDEO.fireTvPackages).containsExactly(
            "com.amazon.firebat", "com.amazon.avod", "com.amazon.amazonvideo.livingroom",
        ).inOrder()
        KnownApp.entries.forEach { app ->
            assertThat(app.fireTvPackages.last()).isEqualTo(app.androidPackage)
            assertThat(app.fireTvPackages).containsNoDuplicates()
        }
    }

    @Test
    fun `launch script tries each package with monkey and reports the outcome`() {
        val script = ShellCommands.launchApp(listOf("com.netflix.ninja", "com.example.tv"))
        assertThat(script).startsWith("for p in 'com.netflix.ninja' 'com.example.tv'; do")
        assertThat(script).contains("monkey -p \"\$p\" -c android.intent.category.\$c 1")
        assertThat(script).contains(ShellCommands.LAUNCHED_MARKER)
    }

    @Test
    fun `launch script runs the first package monkey can start`() {
        assumeTrue(File("/bin/sh").canExecute())
        val dir = createTempDir()
        try {
            // A fake `monkey` that only knows com.example.installed, like the real one prints.
            File(dir, "monkey").apply {
                writeText(
                    "#!/bin/sh\nif [ \"\$2\" = com.example.installed ]; then echo 'Events injected: 1'; " +
                        "else echo '** No activities found to run, monkey aborted.'; fi\n",
                )
                setExecutable(true)
            }
            val script = ShellCommands.launchApp(listOf("com.example.missing", "com.example.installed"))
            assertThat(runSh(script, path = dir).trim()).isEqualTo(ShellCommands.LAUNCHED_MARKER)
            val missing = ShellCommands.launchApp(listOf("com.example.missing"))
            assertThat(runSh(missing, path = dir).trim()).isEqualTo("remoto:not_installed")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `launch script rejects anything that is not a package name`() {
        ShellCommands.launchApp(listOf("com.x; reboot"))
    }

    // ---- power ---------------------------------------------------------------------------------

    @Test
    fun `power state from mWakefulness`() {
        assertThat(ShellCommands.parsePowerState("  mWakefulness=Awake\n  mWakefulnessChanging=false")).isEqualTo(PowerState.ON)
        assertThat(ShellCommands.parsePowerState("mWakefulness=Dreaming")).isEqualTo(PowerState.ON)
        assertThat(ShellCommands.parsePowerState("mWakefulness=Asleep")).isEqualTo(PowerState.STANDBY)
        assertThat(ShellCommands.parsePowerState("mWakefulness=Dozing")).isEqualTo(PowerState.STANDBY)
    }

    @Test
    fun `power state from a full dumpsys sample`() {
        val dump = """
            POWER MANAGER (dumpsys power)

            Power Manager State:
              mDirty=0x0
              mWakefulness=Asleep
              mWakefulnessChanging=false
              mIsPowered=true
            Display Power: state=OFF
        """.trimIndent()
        assertThat(ShellCommands.parsePowerState(dump)).isEqualTo(PowerState.STANDBY)
    }

    @Test
    fun `power state falls back to display power, then unknown`() {
        assertThat(ShellCommands.parsePowerState("Display Power: state=ON")).isEqualTo(PowerState.ON)
        assertThat(ShellCommands.parsePowerState("Display Power: state=OFF")).isEqualTo(PowerState.STANDBY)
        assertThat(ShellCommands.parsePowerState("")).isEqualTo(PowerState.UNKNOWN)
        assertThat(ShellCommands.parsePowerState("/system/bin/sh: dumpsys: not found")).isEqualTo(PowerState.UNKNOWN)
    }

    private fun runSh(command: String, path: File? = null): String {
        val builder = ProcessBuilder("/bin/sh", "-c", command).redirectErrorStream(true)
        if (path != null) builder.environment()["PATH"] = "${path.absolutePath}:${System.getenv("PATH")}"
        val process = builder.start()
        val output = process.inputStream.readBytes().decodeToString()
        check(process.waitFor(10, TimeUnit.SECONDS))
        return output
    }

    private fun createTempDir(): File = Files.createTempDirectory("firetv-test").toFile()
}
