package com.kami.app

import org.json.JSONObject
import java.util.Base64

object JwtKeyPool {

    private class Entry(val key: String, val iat: Long?, val fetchedAt: Long)

    @Volatile
    private var entry: Entry? = null

    @Synchronized
    fun acquire(session: String): String {
        val now = System.currentTimeMillis()
        entry?.let { if (now - it.fetchedAt < MadModel.TTL_MS) return it.key }
        val key = MadModelAuth.fetchToken()
        entry = Entry(key, decodeIat(key), now)
        return key
    }

    @Synchronized
    fun drop(session: String) {
        entry = null
    }

    @Synchronized
    fun dropAll() {
        entry = null
    }

    @Synchronized
    fun setKey(key: String) {
        entry = Entry(key, decodeIat(key), System.currentTimeMillis())
    }

    @Synchronized
    fun snapshot(): List<Triple<String, Long?, Long>> {
        val e = entry ?: return emptyList()
        val minutes = (MadModel.TTL_MS - (System.currentTimeMillis() - e.fetchedAt)) / 60_000
        return listOf(Triple("共享 key", e.iat, minutes))
    }

    fun decodeIat(jwt: String): Long? = runCatching {
        val payload = jwt.split(".")[1]
        val iat = JSONObject(String(Base64.getUrlDecoder().decode(payload))).optLong("iat", -1L)
        iat.takeIf { it >= 0 }
    }.getOrNull()
}
