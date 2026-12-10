package com.kami.app.phonebridge

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

/**
 * Tiny MQTT 3.1.1 client for the phone bridge. No new dependency: one socket,
 * QoS 0/1 PUBLISH, SUBSCRIBE, PINGREQ, LWT, and reconnect with backoff.
 */
internal class MqttClient(
    private val host: String,
    private val port: Int,
    private val clientId: String,
    private val keepAlive: Int,
    private val prefix: String,
    private val device: String,
    private val onCommand: (String) -> Unit,
    private val onState: (String) -> Unit,
) {
    private val commandTopic = "$prefix/$device/commands"
    val eventsTopic = "$prefix/$device/events"
    val statusTopic = "$prefix/$device/status"
    private val packetIds = AtomicInteger(1)
    private var socket: Socket? = null
    private var output: OutputStream? = null
    private var thread: Thread? = null
    @Volatile private var running = true

    fun start() {
        running = true
        thread = Thread({ loop() }, "phone-bridge-mqtt").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        try { socket?.close() } catch (_: IOException) {}
        thread?.interrupt()
        thread = null
    }

    private fun loop() {
        var delay = 2000L
        while (running) {
            try {
                session()
                delay = 2000L
            } catch (t: Throwable) {
                onState("disconnected: ${t.message ?: t.javaClass.simpleName}")
            }
            if (!running) break
            try { Thread.sleep(delay) } catch (_: InterruptedException) { break }
            delay = min(delay * 2, 60000L)
        }
    }

    private fun session() {
        val s = Socket()
        socket = s
        s.tcpNoDelay = true
        s.soTimeout = keepAlive * 1000 + 5000
        s.connect(InetSocketAddress(host, port), 8000)
        val input = DataInputStream(s.getInputStream())
        output = s.getOutputStream().buffered()

        val flags = 0x02 or 0x04 or 0x08 or 0x10 // clean, will, QoS1, retain
        val body = ByteArrayOutputStream().apply {
            write(encString("MQTT"))
            write(byteArrayOf(4, flags.toByte()))
            write(shortBytes(keepAlive))
            write(encString(clientId))
            write(encString(statusTopic))
            write(encString("offline"))
        }.toByteArray()
        writePacket(0x10, body)
        val header = input.read()
        val length = readLength(input)
        val connack = ByteArray(length).also { input.readFully(it) }
        if (header != 0x20 || length < 2 || connack[1].toInt() != 0) {
            throw IOException("MQTT CONNACK rejected")
        }

        val sub = ByteArrayOutputStream().apply {
            write(shortBytes(1))
            write(encString(commandTopic))
            write(1)
        }.toByteArray()
        writePacket(0x82, sub)
        readPacket(input) // SUBACK

        onState("connected")
        publish(statusTopic, "online".toByteArray(StandardCharsets.UTF_8), retain = true)

        while (running) {
            try {
                val packetHeader = input.read()
                if (packetHeader < 0) throw IOException("socket closed")
                val remaining = readLength(input)
                val payload = ByteArray(remaining).also { input.readFully(it) }
                when (packetHeader shr 4) {
                    3 -> handlePublish(packetHeader, payload)
                    13 -> Unit // PINGRESP
                }
            } catch (t: java.net.SocketTimeoutException) {
                writePacket(0xc0, ByteArray(0))
            }
        }
    }

    private fun handlePublish(header: Int, body: ByteArray) {
        if (body.size < 2) return
        val topicLength = ((body[0].toInt() and 0xff) shl 8) or (body[1].toInt() and 0xff)
        if (body.size < topicLength + 2) return
        val topic = String(body, 2, topicLength, StandardCharsets.UTF_8)
        val qos = (header shr 1) and 0x03
        var index = 2 + topicLength
        var id = 0
        if (qos > 0) {
            if (body.size < index + 2) return
            id = ((body[index].toInt() and 0xff) shl 8) or (body[index + 1].toInt() and 0xff)
            index += 2
        }
        if (qos == 1) writePacket(0x40, shortBytes(id))
        if (topic == commandTopic && body.size > index) {
            val text = String(body, index, body.size - index, StandardCharsets.UTF_8)
            onCommand(text)
        }
    }

    fun publish(topic: String, payload: ByteArray, qos: Int = 0, retain: Boolean = false) {
        val header = 0x30 or (qos shl 1) or (if (retain) 1 else 0)
        val bytes = ByteArrayOutputStream().apply {
            write(encString(topic))
            if (qos > 0) write(shortBytes(packetIds.getAndIncrement().let { if (it == 0) 1 else it }))
            write(payload)
        }.toByteArray()
        writePacket(header, bytes)
    }

    @Synchronized
    private fun writePacket(header: Int, body: ByteArray) {
        val out = output ?: throw IOException("MQTT is not connected")
        out.write(header)
        out.write(encLen(body.size))
        out.write(body)
        out.flush()
    }

    private fun readPacket(input: InputStream): ByteArray {
        input.read()
        return ByteArray(readLength(input)).also { input.readFully(it) }
    }

    companion object {
        private fun shortBytes(value: Int): ByteArray =
            byteArrayOf((value shr 8).toByte(), value.toByte())

        private fun encString(value: String): ByteArray {
            val bytes = value.toByteArray(StandardCharsets.UTF_8)
            return shortBytes(bytes.size) + bytes
        }

        private fun encLen(value: Int): ByteArray {
            val out = ByteArrayOutputStream()
            var n = value
            while (true) {
                var digit = n and 0x7f
                n = n shr 7
                if (n != 0) digit = digit or 0x80
                out.write(digit)
                if (n == 0) return out.toByteArray()
            }
        }

        private fun readLength(input: InputStream): Int {
            var value = 0
            var multiplier = 1
            repeat(4) {
                val byte = input.read()
                if (byte < 0) throw IOException("socket closed")
                value += (byte and 0x7f) * multiplier
                if (byte and 0x80 == 0) return value
                multiplier *= 128
            }
            throw IOException("invalid MQTT remaining length")
        }
    }
}

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import com.kami.app.ShizukuRunner
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.UUID

/**
 * Lightweight phone-side daemon for the ShiritaiBot phone bridge plugin.
 *
 * One MQTT connection publishes events and receives RPC commands; every action
 * is on demand, so the phone is never polled. START_STICKY follows Kami's
 * KeepAliveService pattern. Configuration can be supplied via intent extras
 * (host/port/prefix/device) and is persisted for boot restart.
 */
class PhoneBridgeService : Service() {
    private var mqtt: MqttClient? = null
    private var batteryReceiver: BroadcastReceiver? = null
    private var networkReceiver: BroadcastReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Kami 手机桥接", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Must run on EVERY startForegroundService call, not just onCreate.
        goForeground()
        val config = loadConfig(intent)
        val host = config.optString("host")
        if (host.isBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }
        stopLink()
        registerEvents()
        mqtt = MqttClient(
            host = host,
            port = config.optInt("port", 1883),
            clientId = config.optString("client_id", "kami-phone"),
            keepAlive = config.optInt("keepalive", 120),
            prefix = config.optString("prefix", "shiritaibot/phone"),
            device = config.optString("device", "phone"),
            onCommand = ::handleCommand,
            onState = ::handleState,
        ).also { it.start() }
        return START_STICKY
    }

    private fun goForeground() {
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Kami 手机桥接")
            .setContentText("事件监听已启用")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun loadConfig(intent: Intent?): JSONObject {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val host = intent?.getStringExtra("host") ?: prefs.getString("host", "") ?: ""
        val port = intent?.getIntExtra("port", prefs.getInt("port", 1883)) ?: 1883
        val prefix = intent?.getStringExtra("prefix")
            ?: prefs.getString("prefix", "shiritaibot/phone") ?: "shiritaibot/phone"
        val device = intent?.getStringExtra("device") ?: prefs.getString("device", "phone") ?: "phone"
        val clientId = intent?.getStringExtra("client_id")
            ?: prefs.getString("client_id", "kami-phone") ?: "kami-phone"
        val keepalive = intent?.getIntExtra("keepalive", prefs.getInt("keepalive", 120)) ?: 120
        prefs.edit()
            .putString("host", host)
            .putInt("port", port)
            .putString("prefix", prefix)
            .putString("device", device)
            .putString("client_id", clientId)
            .putInt("keepalive", keepalive)
            .apply()
        return JSONObject()
            .put("host", host)
            .put("port", port)
            .put("prefix", prefix)
            .put("device", device)
            .put("client_id", clientId)
            .put("keepalive", keepalive)
    }

    private fun handleState(state: String) {
        publishEvent(
            kind = "phone.link_state",
            title = if (state == "connected") "手机桥接已连接" else "手机桥接断开",
            urgency = if (state == "connected") "low" else "normal",
            payload = JSONObject().put("state", state),
        )
    }

    private fun handleCommand(text: String) {
        Thread {
            try {
                val request = JSONObject(text)
                val action = request.optString("action")
                val params = request.optJSONObject("params") ?: JSONObject()
                val replyTo = request.optString("reply_to")
                val response = execute(action, params)
                if (replyTo.isNotBlank() && mqtt != null) {
                    val envelope = JSONObject()
                        .put("request_id", request.optString("request_id"))
                        .put("ok", response.optBoolean("ok", true))
                    val result = response.optJSONObject("result")
                    if (result != null) envelope.put("result", result)
                    val error = response.optString("error")
                    if (error.isNotBlank()) envelope.put("error", error)
                    mqtt?.publish(replyTo, envelope.toString().toByteArray(StandardCharsets.UTF_8), 1)
                }
            } catch (t: Throwable) {
                // Never let one command kill the MQTT read thread.
            }
        }.apply { isDaemon = true }.start()
    }

    private fun ok(value: JSONObject): JSONObject = JSONObject().put("ok", true).put("result", value)

    private fun fail(message: String): JSONObject = JSONObject().put("ok", false).put("error", message)

    private fun execute(action: String, params: JSONObject): JSONObject = try {
        when (action) {
            "ping" -> ok(
                JSONObject()
                    .put("online", true)
                    .put("model", Build.MODEL)
                    .put("sdk", Build.VERSION.SDK_INT)
                    .put("shizuku", ShizukuRunner.granted())
                    .put("device", params.optString("device", "phone"))
            )
            "exec" -> {
                val command = params.optString("command")
                if (command.isBlank()) fail("empty command")
                else ok(JSONObject().put("output", shell(command)))
            }
            "query" -> ok(status())
            "read_screen" -> ok(
                JSONObject().put(
                    "text",
                    shell("uiautomator dump /sdcard/window.xml >/dev/null 2>&1; cat /sdcard/window.xml")
                        .take(params.optInt("max_chars", 6000))
                )
            )
            "screenshot" -> {
                val encoded = shell(
                    "screencap -p /sdcard/phone_bridge.png >/dev/null 2>&1 && base64 /sdcard/phone_bridge.png"
                ).replace(Regex("\\s"), "")
                if (encoded.isBlank()) fail("screenshot unavailable")
                else ok(JSONObject().put("image_base64", encoded).put("mime", "image/png"))
            }
            "touch" -> {
                val x = params.optInt("x")
                val y = params.optInt("y")
                val command = when (params.optString("action")) {
                    "tap" -> "input tap $x $y"
                    "swipe" -> "input swipe $x $y ${params.optInt("x2")} ${params.optInt("y2")} ${params.optInt("duration_ms", 300)}"
                    "long_press" -> {
                        val d = params.optInt("duration_ms", 600).coerceIn(100, 10000)
                        "input swipe $x $y $x $y $d"
                    }
                    else -> ""
                }
                if (command.isBlank()) fail("unsupported touch action")
                else ok(JSONObject().put("output", shell(command)))
            }
            "key" -> {
                val key = when (params.optString("key")) {
                    "home" -> "KEYCODE_HOME"
                    "back" -> "KEYCODE_BACK"
                    "recents" -> "KEYCODE_APP_SWITCH"
                    else -> ""
                }
                if (key.isBlank()) fail("unsupported key")
                else ok(JSONObject().put("output", shell("input keyevent $key")))
            }
            "input_text" -> {
                val safe = params.optString("text").replace(Regex("[^A-Za-z0-9_@.+-]"), "%s")
                if (safe.isBlank()) fail("empty text")
                else ok(JSONObject().put("output", shell("input text $safe")))
            }
            "app" -> {
                val packageName = params.optString("package")
                if (!packageName.matches(Regex("[A-Za-z0-9_.]+"))) fail("invalid package")
                else when (params.optString("action")) {
                    "launch" -> {
                        val intent = packageManager.getLaunchIntentForPackage(packageName)
                        if (intent == null) fail("package not launchable")
                        else {
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            startActivity(intent)
                            ok(JSONObject().put("launched", packageName))
                        }
                    }
                    "stop" -> ok(JSONObject().put("output", shell("am force-stop $packageName")))
                    else -> fail("unsupported app action")
                }
            }
            "notify", "nudge" -> {
                notify(params.optString("title", "ShiritaiBot"), params.optString("message"))
                ok(JSONObject().put("posted", true))
            }
            else -> fail("unsupported action: $action")
        }
    } catch (t: Throwable) {
        fail(t.message ?: t.javaClass.simpleName)
    }

    private fun shell(command: String): String = try {
        val output = if (ShizukuRunner.granted()) {
            ShizukuRunner.run(command)
        } else {
            val process = Runtime.getRuntime().exec(arrayOf("sh", "-c", command))
            val out = process.inputStream.bufferedReader().use { it.readText() }
            val err = process.errorStream.bufferedReader().use { it.readText() }
            process.waitFor()
            out + err
        }
        output.trim().take(6000)
    } catch (t: Throwable) {
        "shell error: ${t.message}".take(6000)
    }

    private fun status(): JSONObject {
        val battery = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val sticky = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val charging = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
        val network = when {
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "wifi"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "cellular"
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "ethernet"
            else -> "none"
        }
        return JSONObject()
            .put("online", true)
            .put("battery", level)
            .put("charging", charging != 0)
            .put("network", network)
            .put("shizuku", ShizukuRunner.granted())
            .put("model", Build.MODEL)
    }

    private fun notify(title: String, message: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(NOTIFY_CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(NOTIFY_CHANNEL, "ShiritaiBot", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        val notification = Notification.Builder(this, NOTIFY_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title.take(120))
            .setContentText(message.take(500))
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIFY_ID, notification)
    }

    private fun publishEvent(kind: String, title: String, urgency: String, payload: JSONObject) {
        val event = JSONObject()
            .put("id", UUID.randomUUID().toString())
            .put("kind", kind)
            .put("title", title.take(1000))
            .put("occurred_at", Instant.now().toString())
            .put("urgency", urgency)
            .put("payload", payload)
        val client = mqtt ?: return
        client.publish(
            client.eventsTopic,
            event.toString().toByteArray(StandardCharsets.UTF_8),
            1,
        )
    }

    private fun registerEvents() {
        try {
            if (batteryReceiver == null) {
                batteryReceiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        publishEvent(
                            "phone.battery_low",
                            "手机电量低",
                            "high",
                            JSONObject().put("battery", status().optInt("battery")),
                        )
                    }
                }
                registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_LOW))
            }
            if (networkReceiver == null) {
                networkReceiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        publishEvent(
                            "phone.network_changed",
                            "手机网络状态变化",
                            "low",
                            JSONObject().put("network", status().optString("network")),
                        )
                    }
                }
                registerReceiver(networkReceiver, IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION))
            }
        } catch (_: Throwable) {
        }
    }

    private fun stopLink() {
        mqtt?.stop()
        mqtt = null
        for (receiver in listOf(batteryReceiver, networkReceiver)) {
            if (receiver != null) runCatching { unregisterReceiver(receiver) }
        }
        batteryReceiver = null
        networkReceiver = null
    }

    override fun onDestroy() {
        stopLink()
        runCatching { (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NOTIF_ID) }
        super.onDestroy()
    }

    companion object {
        const val PREFS = "phone_bridge"
        private const val CHANNEL = "phone_bridge_fgs"
        private const val NOTIFY_CHANNEL = "phone_bridge_notify"
        private const val NOTIF_ID = 4101
        private const val NOTIFY_ID = 4102
    }
}

class PhoneBridgeBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.getSharedPreferences(PhoneBridgeService.PREFS, Context.MODE_PRIVATE)
        if (prefs.getString("host", "").isNullOrBlank()) return
        runCatching {
            context.startForegroundService(Intent(context, PhoneBridgeService::class.java))
        }
    }
}
