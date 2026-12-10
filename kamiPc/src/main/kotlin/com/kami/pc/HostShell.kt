package com.kami.pc

import com.kami.app.core.ShellRunner
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.Charset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class HostShell : ShellRunner {
    private val process = ProcessBuilder(argv()).redirectErrorStream(true).start()
    private val writer = OutputStreamWriter(process.outputStream, Charset.defaultCharset())
    private val output = StringBuilder()
    private val lock = Any()
    private val seq = AtomicInteger()
    @Volatile private var pending: Pending? = null
    private var skipBanner = true
    private val reader = Thread({ readLoop() }, "kami-host-shell-reader").apply { isDaemon = true }

    init {
        writer.write("@echo off\r\ncls\r\n")
        writer.flush()
        reader.start()
    }

    override fun granted(): Boolean = process.isAlive

    override fun run(command: String): String {
        if (!process.isAlive) return "错误：宿主 shell 已退出"
        val marker = "__KAMI_END_${seq.incrementAndGet()}_"
        val latch = CountDownLatch(1)
        val start = synchronized(lock) { output.length }
        pending = Pending(marker, latch)
        writer.write("$command\r\necho $marker%CD%\r\n")
        writer.flush()
        if (!latch.await(30, TimeUnit.SECONDS)) {
            pending = null
            return "错误：命令超时（30s）"
        }
        return synchronized(lock) {
            val text = output.substring(start).trim()
            if (output.length > BUFFER_CAP) output.delete(0, output.length - BUFFER_CAP)
            text
        }.ifEmpty { "(无输出)" }
    }

    override fun killAll() {
        process.destroyForcibly()
    }

    private fun readLoop() {
        val input = BufferedReader(InputStreamReader(process.inputStream, Charset.defaultCharset()))
        while (true) {
            val line = input.readLine() ?: break
            if (skipBanner) {
                if (line.startsWith("Microsoft Windows") || line.startsWith("(c) Microsoft Corporation")) {
                    continue
                }
                if (line.isBlank()) continue
                skipBanner = false
            }
            val current = pending
            if (current != null && line.contains(current.marker)) {
                current.latch.countDown()
                pending = null
            } else {
                synchronized(lock) { output.append(line).append('\n') }
            }
        }
        pending?.latch?.countDown()
    }

    private data class Pending(val marker: String, val latch: CountDownLatch)

    companion object {
        private const val BUFFER_CAP = 40_000
        internal fun argv(): List<String> = listOf("cmd.exe", "/q")
    }
}
