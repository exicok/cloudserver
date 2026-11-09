package com.example.cloudserver.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

object RootAccess {
    data class ShellResult(val success: Boolean, val output: String)

    /** Runs a privileged script; callers must quote every interpolated value. */
    suspend fun run(command: String, timeoutSeconds: Long = 5): ShellResult = execute(command, timeoutSeconds)

    suspend fun isAvailable(): Boolean = execute("id -u", timeoutSeconds = 15).let { it.success && it.output.trim() == "0" }

    suspend fun validateDirectory(path: String, asRoot: Boolean = true): Boolean {
        if (!path.startsWith('/')) return false
        return if (asRoot) execute("test -d ${shellQuote(path)} && test -r ${shellQuote(path)}").success
        else withContext(Dispatchers.IO) { java.io.File(path).let { it.isDirectory && it.canRead() } }
    }

    suspend fun installPortForward(externalPort: Int, internalPort: Int): Boolean {
        if (externalPort !in 1..1023 || internalPort !in 1024..65535) return false
        if (!isAvailable()) return false
        val rule = "-p tcp --dport $externalPort -j REDIRECT --to-ports $internalPort"
        val ipv4 = execute(
            "iptables -t nat -C PREROUTING $rule 2>/dev/null || " +
                "iptables -t nat -A PREROUTING $rule; " +
                "iptables -t nat -C OUTPUT $rule 2>/dev/null || " +
                "iptables -t nat -A OUTPUT $rule",
            timeoutSeconds = 10
        )
        if (!ipv4.success) {
            removePortForward(externalPort, internalPort)
            return false
        }
        // IPv6 NAT is not present on every Android kernel, so it is best-effort.
        execute(
            "ip6tables -t nat -C PREROUTING $rule 2>/dev/null || " +
                "ip6tables -t nat -A PREROUTING $rule 2>/dev/null; " +
                "ip6tables -t nat -C OUTPUT $rule 2>/dev/null || " +
                "ip6tables -t nat -A OUTPUT $rule 2>/dev/null"
        )
        return true
    }

    suspend fun removePortForward(externalPort: Int, internalPort: Int) {
        if (externalPort !in 1..1023 || internalPort !in 1024..65535) return
        val rule = "-p tcp --dport $externalPort -j REDIRECT --to-ports $internalPort"
        execute(
            "while iptables -t nat -C PREROUTING $rule 2>/dev/null; do " +
                "iptables -t nat -D PREROUTING $rule; done; " +
                "while iptables -t nat -C OUTPUT $rule 2>/dev/null; do " +
                "iptables -t nat -D OUTPUT $rule; done; " +
                "while ip6tables -t nat -C PREROUTING $rule 2>/dev/null; do " +
                "ip6tables -t nat -D PREROUTING $rule; done; " +
                "while ip6tables -t nat -C OUTPUT $rule 2>/dev/null; do " +
                "ip6tables -t nat -D OUTPUT $rule; done"
        )
    }

    private suspend fun execute(command: String, timeoutSeconds: Long = 5): ShellResult = withContext(Dispatchers.IO) {
        runCatching {
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            val output = if (finished) process.inputStream.bufferedReader().use { it.readText() } else ""
            if (!finished) process.destroyForcibly()
            ShellResult(finished && process.exitValue() == 0, output)
        }.getOrElse { ShellResult(false, "") }
    }

    private fun shellQuote(value: String) = "'${value.replace("'", "'\\''")}'"
}
