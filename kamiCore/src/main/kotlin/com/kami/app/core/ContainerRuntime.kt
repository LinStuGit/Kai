package com.kami.app.core

data class ContainerInfo(
    val runtime: String,
    val name: String,
    val running: Boolean,
)

interface ContainerRuntime {
    val id: String
    val displayName: String
    fun available(): Boolean
    fun list(): List<ContainerInfo>
    fun start(name: String): String
    fun stop(name: String): String
    fun exec(name: String, command: String): String
}
