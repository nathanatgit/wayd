package com.nathanhanapps.wayd.privilege

import java.util.concurrent.TimeUnit

/**
 * Runs one allowlisted [Command] argv through `su` when the user has already granted root.
 * The pieces are joined only after each one is checked for shell metacharacters, so a package name cannot become a second command.
 */
object RootCommands {
    fun run(argv: List<String>): Boolean {
        if (argv.isEmpty() || argv.any { token -> token.isEmpty() || token.any { it.isWhitespace() || it in SHELL } }) return false
        return runCatching {
            val p = ProcessBuilder(listOf("su", "-c", argv.joinToString(" "))).redirectErrorStream(true).start()
            p.inputStream.bufferedReader().use { r -> while (r.readLine() != null) Unit }
            p.waitFor(20, TimeUnit.SECONDS) && p.exitValue() == 0
        }.getOrDefault(false)
    }

    private const val SHELL = ";|&`$\"'\\"
}
