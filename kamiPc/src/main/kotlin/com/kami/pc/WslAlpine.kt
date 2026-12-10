package com.kami.pc

import com.kami.app.core.ShellRunner
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class WslAlpine(private val distro: String = DEFAULT_DISTRO) : ShellRunner {
    private val dir = File(System.getProperty("user.home"), ".kami-pc")
    private val rootfs = File(dir, ROOTFS_NAME)
    private val installDir = File(dir, "alpine")

    fun installed(): Boolean = invoke(listOf("-d", distro, "--", "true"), utf16 = true).ok

    override fun granted(): Boolean = installed()

    override fun killAll() {
    }

    fun status(): String {
        if (!wslAvailable()) return "错误：未找到 wsl.exe，请先启用 WSL 2"
        return if (installed()) "Alpine WSL 已就绪：${run("cat /etc/alpine-release").trim()}" else "Alpine WSL 未初始化"
    }

    fun setup(): String {
        if (!wslAvailable()) return "错误：未找到 wsl.exe，请先启用 WSL 2"
        if (installed()) return status()
        dir.mkdirs()
        extractRootfs()
        if (!rootfs.exists()) return "错误：内置 rootfs 资源缺失"
        val actual = sha256(rootfs)
        if (!actual.equals(ROOTFS_SHA256, ignoreCase = true)) {
            return "错误：内置 rootfs 校验失败（$actual）"
        }
        val result = invoke(
            listOf("--import", distro, installDir.absolutePath, rootfs.absolutePath, "--version", "2"),
            utf16 = true,
        )
        if (!result.ok) return "导入失败：${result.text.take(400)}"
        return "Alpine WSL 已导入：${run("cat /etc/alpine-release").trim()}"
    }

    override fun run(command: String): String {
        if (!installed()) return "错误：Alpine 未初始化，请先点「初始化 Alpine」"
        val result = invoke(execArgs(command), utf16 = false)
        return if (result.ok) {
            result.text.trim().ifEmpty { "(无输出)" }
        } else {
            "错误(exit=${result.code})：${result.text.trim().take(600)}"
        }
    }

    internal fun execArgs(command: String): List<String> =
        listOf("-d", distro, "--", "/bin/sh", "-c", command)

    private fun wslAvailable(): Boolean =
        invoke(listOf("--version"), utf16 = true).ok

    private fun extractRootfs() {
        if (rootfs.exists() && sha256(rootfs).equals(ROOTFS_SHA256, ignoreCase = true)) return
        val input = WslAlpine::class.java.getResourceAsStream("/$ROOTFS_NAME")
            ?: error("内置 rootfs 资源缺失")
        input.use { it.copyTo(rootfs.outputStream()) }
    }

    private fun sha256(file: File): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun invoke(args: List<String>, utf16: Boolean): Result {
        val process = ProcessBuilder(listOf("wsl.exe") + args)
            .redirectErrorStream(true)
            .start()
        val bytes = process.inputStream.use { it.readBytes() }
        if (!process.waitFor(5, TimeUnit.MINUTES)) {
            process.destroyForcibly()
            return Result(-1, "WSL 命令超时")
        }
        val text = String(bytes, if (utf16) Charsets.UTF_16LE else Charsets.UTF_8)
            .replace("﻿", "")
            .replace("\r", "")
        return Result(process.exitValue(), text)
    }

    private data class Result(val code: Int, val text: String) {
        val ok: Boolean get() = code == 0
    }

    companion object {
        const val DEFAULT_DISTRO = "KamiConsoleAlpine"
        const val ROOTFS_NAME = "alpine-minirootfs-3.25.0-x86_64.tar.gz"
        const val ROOTFS_SHA256 = "2ca566adec81d9e0002c2a50366c3a139236bfc9b5763165fd02809613bab568"
    }
}
