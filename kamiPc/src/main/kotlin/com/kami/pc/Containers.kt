package com.kami.pc

import com.kami.app.core.ContainerInfo
import com.kami.app.core.ContainerRuntime

private class ProcessResult(val code: Int, val text: String) {
    val ok: Boolean get() = code == 0
}

private fun runProcess(exe: String, args: List<String>, utf16: Boolean = false): ProcessResult {
    val process = ProcessBuilder(listOf(exe) + args).redirectErrorStream(true).start()
    val bytes = process.inputStream.use { it.readBytes() }
    val code = process.waitFor()
    val text = String(bytes, if (utf16) Charsets.UTF_16LE else Charsets.UTF_8)
        .replace("﻿", "")
        .replace("\r", "")
        .take(6000)
    return ProcessResult(code, text)
}

class WslRuntime : ContainerRuntime {
    override val id = "wsl"
    override val displayName = "WSL 2"

    override fun available(): Boolean = runProcess("wsl.exe", listOf("--version"), true).ok

    override fun list(): List<ContainerInfo> {
        val all = runProcess("wsl.exe", listOf("-l", "-q"), true)
        if (!all.ok) return emptyList()
        val running = runProcess("wsl.exe", listOf("-l", "--running", "-q"), true)
            .text.lineSequence().map { it.trim() }.toSet()
        return all.text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { ContainerInfo(id, it, it in running) }
            .toList()
    }

    override fun start(name: String): String =
        result(runProcess("wsl.exe", listOf("-d", name, "--", "true"), true), "启动")

    override fun stop(name: String): String =
        result(runProcess("wsl.exe", listOf("-t", name), true), "停止")

    override fun exec(name: String, command: String): String =
        result(runProcess("wsl.exe", listOf("-d", name, "--", "/bin/sh", "-c", command)), "执行")
}

class DockerLikeRuntime(
    private val exe: String,
    override val id: String,
    override val displayName: String,
) : ContainerRuntime {
    override fun available(): Boolean = runProcess(exe, listOf("--version")).ok

    override fun list(): List<ContainerInfo> {
        val result = runProcess(exe, listOf("ps", "-a", "--format", "{{.Names}}\t{{.Status}}"))
        if (!result.ok) return emptyList()
        return result.text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val parts = line.split("\t", limit = 2)
                if (parts.size != 2) null else ContainerInfo(id, parts[0], parts[1].startsWith("Up"))
            }
            .toList()
    }

    override fun start(name: String): String = result(runProcess(exe, listOf("start", name)), "启动")
    override fun stop(name: String): String = result(runProcess(exe, listOf("stop", name)), "停止")
    override fun exec(name: String, command: String): String =
        result(runProcess(exe, listOf("exec", name, "/bin/sh", "-c", command)), "执行")
}

private fun result(result: ProcessResult, action: String): String = if (result.ok) {
    result.text.trim().ifEmpty { "$action 完成" }
} else {
    "$action 失败(exit=${result.code})：${result.text.trim().take(300)}"
}

object ContainerRegistry {
    private val runtimes: List<ContainerRuntime> by lazy {
        listOf(
            WslRuntime(),
            DockerLikeRuntime("docker.exe", "docker", "Docker"),
            DockerLikeRuntime("podman.exe", "podman", "Podman"),
            DockerLikeRuntime("nerdctl.exe", "nerdctl", "nerdctl"),
        ).filter { runCatching { it.available() }.getOrDefault(false) }
    }

    fun availableRuntimes(): List<ContainerRuntime> = runtimes

    fun containers(): List<ContainerInfo> = runtimes.flatMap { runtime ->
        runCatching { runtime.list() }.getOrDefault(emptyList())
    }

    fun runtime(id: String): ContainerRuntime? = runtimes.firstOrNull { it.id == id }

    fun key(info: ContainerInfo): String = "${info.runtime}:${info.name}"

    fun runOnce(key: String, command: String, stopAfter: Boolean = true): String {
        val (runtimeId, name) = split(key) ?: return "未知容器：$key"
        val runtime = runtime(runtimeId) ?: return "未知运行时：$runtimeId"
        val info = containers().firstOrNull { it.runtime == runtimeId && it.name == name }
            ?: return "容器不存在：$key"
        val started = !info.running
        if (started) {
            val startResult = runtime.start(name)
            if (startResult.startsWith("启动失败")) return startResult
        }
        val output = runCatching { runtime.exec(name, command) }
            .getOrElse { "执行异常：$it" }
        if (started && stopAfter) {
            return "$output\n[按需停止] ${runtime.stop(name)}"
        }
        return output
    }

    private fun split(key: String): Pair<String, String>? {
        val i = key.indexOf(':')
        if (i <= 0 || i == key.lastIndex) return null
        return key.substring(0, i) to key.substring(i + 1)
    }
}
