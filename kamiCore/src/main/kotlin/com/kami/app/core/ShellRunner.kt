package com.kami.app.core

interface ShellRunner {
    fun granted(): Boolean
    fun run(command: String): String
    fun killAll()
}
