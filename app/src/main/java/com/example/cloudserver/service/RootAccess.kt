package com.example.cloudserver.service

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

object RootAccess {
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

    suspend fun canExecute(path: String, asRoot: Boolean): Boolean {
        if (!path.startsWith('/')) return false
        return if (asRoot) execute("test -x ${shellQuote(path)}").success
        else withContext(Dispatchers.IO) { java.io.File(path).canExecute() }
    }

    suspend fun startCommand(command: String, asRoot: Boolean): Process? = withContext(Dispatchers.IO) {
        runCatching {
            ProcessBuilder(if (asRoot) listOf("su", "-c", "exec $command") else listOf("sh", "-c", "exec $command"))
                .redirectErrorStream(true)
                .start()
        }.getOrNull()
    }

    private suspend fun execute(command: String, timeoutSeconds: Long = 5): Result = withContext(Dispatchers.IO) {
        runCatching {
            val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            val output = if (finished) process.inputStream.bufferedReader().use { it.readText() } else ""
            if (!finished) process.destroyForcibly()
            Result(finished && process.exitValue() == 0, output)
        }.getOrElse { Result(false, "") }
    }

    fun shellQuote(value: String) = "'${value.replace("'", "'\\''")}'"

    private data class Result(val success: Boolean, val output: String)
}
