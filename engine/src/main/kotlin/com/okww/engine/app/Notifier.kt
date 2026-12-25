package com.okww.engine.app

import com.okww.engine.task.Config
import com.okww.engine.task.ConfigOption
import com.okww.engine.task.ConfigType
import com.okww.engine.core.ImageUtil
import com.okww.engine.core.Log
import org.opencv.core.Mat
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Port of ok-script's Notification page (`GlobalConfig.create_notification_options`) and its providers
 * (`notification/providers.py`, `pipeline.py`). Every task notification goes to the phone's notification shade
 * (when "System Notification" is on, handled by the app) and to each enabled provider, with the task's images where
 * the provider takes them (see [Notifier]). QQ/WeChat desktop automation is Windows-only and not ported.
 */
object NotificationOption {
    const val NAME = "Notification"
    const val SYSTEM = "System Notification"
    const val BARK = "Bark Notification"
    const val BARK_SERVER_URL = "Bark Server URL"
    const val BARK_DEVICE_KEY = "Bark Device Key"
    const val BARK_GROUP = "Bark Group"
    const val BARK_ICON = "Bark Icon"
    const val BARK_SOUND = "Bark Sound"
    const val BARK_LEVEL = "Bark Level"
    const val BARK_URL = "Bark URL"
    const val BARK_ARCHIVE = "Bark Archive"
    const val DISCORD = "Discord Notification"
    const val DISCORD_WEBHOOK = "Discord Webhook"
    const val TELEGRAM = "Telegram Notification"
    const val TELEGRAM_BOT_TOKEN = "Telegram Bot Token"
    const val TELEGRAM_CHAT_ID = "Telegram Chat ID"
    const val WECOM = "Enterprise WeChat Webhook Notification"
    const val WECOM_WEBHOOK = "Enterprise WeChat Webhook URL"
    const val QQ_BOT = "QQ Bot API Notification"
    const val QQ_BOT_APP_ID = "QQ Bot API App ID"
    const val QQ_BOT_TOKEN = "QQ Bot API Token"
    const val QQ_BOT_CHANNEL_ID = "QQ Bot API Channel ID"
    const val PUSHPLUS = "PushPlus Notification"
    const val PUSHPLUS_TOKEN = "PushPlus Token"
    const val PUSHPLUS_TOPIC = "PushPlus Topic"
    const val NTFY = "ntfy Notification"
    const val NTFY_TOPIC_URL = "ntfy Topic URL"
    const val NTFY_TOKEN = "ntfy Access Token"
    const val SMTP = "SMTP Notification"
    const val SMTP_HOST = "SMTP Host"
    const val SMTP_PORT = "SMTP Port"
    const val SMTP_USERNAME = "SMTP Username"
    const val SMTP_PASSWORD = "SMTP Password"
    const val SMTP_USE_TLS = "SMTP Use TLS"
    const val SMTP_DEFAULT_SENDER = "SMTP Default Sender"
    const val SMTP_DEFAULT_RECIPIENT = "SMTP Default Recipient"

    val PROVIDERS = listOf(BARK, DISCORD, TELEGRAM, WECOM, QQ_BOT, PUSHPLUS, NTFY, SMTP)

    /** A provider switch whose settings show only while it is on. */
    private fun sub(vararg keys: String) = ConfigType("", subConfigs = mapOf("true" to keys.toList()))

    fun option(): ConfigOption = ConfigOption(
        NAME,
        linkedMapOf(
            SYSTEM to true,
            BARK to false, BARK_SERVER_URL to "https://api.day.app", BARK_DEVICE_KEY to "", BARK_GROUP to "",
            BARK_ICON to "", BARK_SOUND to "", BARK_LEVEL to "active", BARK_URL to "", BARK_ARCHIVE to "App Default",
            DISCORD to false, DISCORD_WEBHOOK to "",
            TELEGRAM to false, TELEGRAM_BOT_TOKEN to "", TELEGRAM_CHAT_ID to "",
            WECOM to false, WECOM_WEBHOOK to "",
            QQ_BOT to false, QQ_BOT_APP_ID to "", QQ_BOT_TOKEN to "", QQ_BOT_CHANNEL_ID to "",
            PUSHPLUS to false, PUSHPLUS_TOKEN to "", PUSHPLUS_TOPIC to "",
            NTFY to false, NTFY_TOPIC_URL to "", NTFY_TOKEN to "",
            SMTP to false, SMTP_HOST to "", SMTP_PORT to 587, SMTP_USERNAME to "", SMTP_PASSWORD to "",
            SMTP_USE_TLS to true, SMTP_DEFAULT_SENDER to "", SMTP_DEFAULT_RECIPIENT to "",
        ),
        description = "Choose where notifications are delivered. Notifications always appear in the app; " +
            "enable any additional providers you want to receive them.",
        configDescription = mapOf(
            SYSTEM to "Show notifications in the Android notification shade",
            BARK to "Send notifications through the Bark iOS app",
            BARK_SERVER_URL to "Bark server URL; do not change unless needed",
            BARK_DEVICE_KEY to "Device key registered in the Bark app",
            BARK_GROUP to "Notification group; leave empty to send without a group",
            BARK_ICON to "Notification icon URL; leave empty to use the app default icon",
            BARK_SOUND to "Ringtone name; leave empty to use the app default",
            BARK_LEVEL to "Normal: display immediately and wake the screen\nPassive: notification list only\n" +
                "Time Sensitive: show during Focus\nCritical: sound even in silent mode",
            BARK_URL to "Link to open when the notification is tapped",
            BARK_ARCHIVE to "Whether to save notifications in Bark history",
            DISCORD to "Send notifications to a Discord webhook",
            DISCORD_WEBHOOK to "Discord channel webhook URL",
            TELEGRAM to "Send notifications through the Telegram Bot API",
            TELEGRAM_BOT_TOKEN to "Telegram bot token from BotFather",
            TELEGRAM_CHAT_ID to "Telegram user, group, or channel chat ID",
            WECOM to "Send notifications through an Enterprise WeChat group bot",
            WECOM_WEBHOOK to "Enterprise WeChat group bot webhook URL",
            QQ_BOT to "Send notifications through the QQ Guild Bot API",
            QQ_BOT_APP_ID to "QQ Bot application ID",
            QQ_BOT_TOKEN to "QQ Bot application token",
            QQ_BOT_CHANNEL_ID to "QQ channel ID to receive notifications",
            PUSHPLUS to "Send notifications through PushPlus (pushplus.plus)",
            PUSHPLUS_TOKEN to "User or message token from pushplus.plus",
            PUSHPLUS_TOPIC to "Optional group code; leave empty to send only to yourself",
            NTFY to "Send notifications through ntfy (ntfy.sh or a self-hosted server)",
            NTFY_TOPIC_URL to "Full topic URL, e.g. https://ntfy.sh/your-topic",
            NTFY_TOKEN to "Optional access token; leave empty for public topics",
            SMTP to "Send notifications through an SMTP email server",
            SMTP_HOST to "SMTP server address (e.g. smtp.qq.com)",
            SMTP_PORT to "SMTP server port (587 or 465)",
            SMTP_USERNAME to "Username for SMTP authentication (your own email address)",
            SMTP_PASSWORD to "Get an authorization code from your email settings",
            SMTP_USE_TLS to "Enable TLS encryption (STARTTLS for 587, SMTPS for 465)",
            SMTP_DEFAULT_SENDER to "Sender email address",
            SMTP_DEFAULT_RECIPIENT to "Recipient email address(es), comma-separated",
        ),
        configType = mapOf(
            BARK to sub(BARK_SERVER_URL, BARK_DEVICE_KEY, BARK_GROUP, BARK_ICON, BARK_SOUND, BARK_LEVEL, BARK_URL, BARK_ARCHIVE),
            BARK_LEVEL to ConfigType("drop_down", listOf("active", "passive", "timeSensitive", "critical")),
            BARK_ARCHIVE to ConfigType("drop_down", listOf("App Default", "Save", "Do Not Save")),
            DISCORD to sub(DISCORD_WEBHOOK),
            TELEGRAM to sub(TELEGRAM_BOT_TOKEN, TELEGRAM_CHAT_ID),
            WECOM to sub(WECOM_WEBHOOK),
            QQ_BOT to sub(QQ_BOT_APP_ID, QQ_BOT_TOKEN, QQ_BOT_CHANNEL_ID),
            PUSHPLUS to sub(PUSHPLUS_TOKEN, PUSHPLUS_TOPIC),
            NTFY to sub(NTFY_TOPIC_URL, NTFY_TOKEN),
            SMTP to sub(SMTP_HOST, SMTP_PORT, SMTP_USERNAME, SMTP_PASSWORD, SMTP_USE_TLS, SMTP_DEFAULT_SENDER, SMTP_DEFAULT_RECIPIENT),
        ),
    )
}

/**
 * Sends task notifications to the enabled providers on a background thread, at most one every 5 s (pipeline interval).
 * Port of ok-script notification/manager.py + providers.py. Images (the frames of `notification(images=...,
 * screenshot=True)`) are attached by Discord, Telegram, WeCom and SMTP; QQ Bot, PushPlus and ntfy only say how many
 * there were, Bark ignores them. [imageProcessor] runs on each image before it is encoded (the game UID blur).
 */
class Notifier(
    private val config: () -> Config?,
    private val appName: String = "OK-WUWA",
    private val imageProcessor: (Mat) -> Unit = {},
) {
    private val tag = "Notifier"

    private class Request(val title: String, val message: String, val images: List<Mat>)

    private val queue = LinkedBlockingQueue<Request>(64)
    @Volatile
    private var lastSent = 0L
    /** Images waiting in the queue (7.7 MB each at 2376x1080): later images are dropped past [MAX_PENDING_IMAGES]. */
    private val pendingImages = java.util.concurrent.atomic.AtomicInteger()
    private val thread = Thread({ loop() }, "notifier").apply { isDaemon = true; start() }

    /** Telegram Bot API base (tests point it at a local server). */
    internal var telegramApi = "https://api.telegram.org"

    /** Queues a notification; [images] stay owned by the caller (copied here when a provider is enabled). */
    fun submit(title: String, message: String, images: List<Mat> = emptyList()) {
        val c = config() ?: return
        if (NotificationOption.PROVIDERS.none { c[it] == true }) return
        val copies = ArrayList<Mat>()
        for (m in images) {
            if (m.empty()) continue
            if (pendingImages.incrementAndGet() > MAX_PENDING_IMAGES) {
                pendingImages.decrementAndGet()
                Log.w(tag, "too many queued notification images, one dropped")
                continue
            }
            copies += m.clone()
        }
        if (!queue.offer(Request(title, message, copies))) {
            Log.w(tag, "notification queue full, dropped: $message")
            release(copies)
        }
    }

    private fun release(images: List<Mat>) {
        for (m in images) m.release()
        pendingImages.addAndGet(-images.size)
    }

    private fun loop() {
        while (true) {
            val r = try {
                queue.take()
            } catch (_: InterruptedException) {
                return
            }
            val pngs = try {
                r.images.mapNotNull { m ->
                    try {
                        imageProcessor(m)
                        ImageUtil.encodePng(m)
                    } catch (t: Throwable) {
                        Log.w(tag, "notification image encoding failed: $t")
                        null
                    }
                }
            } finally {
                release(r.images)
            }
            val wait = 5_000 - (System.currentTimeMillis() - lastSent)
            if (wait > 0) try {
                Thread.sleep(wait)
            } catch (_: InterruptedException) {
                return
            }
            val c = config() ?: continue
            send(c, r.title, r.message, pngs)
            lastSent = System.currentTimeMillis()
        }
    }

    private fun send(c: Config, title: String, message: String, images: List<ByteArray> = emptyList()) {
        fun s(k: String) = c[k]?.toString()?.trim().orEmpty()
        fun on(k: String) = c[k] == true
        fun safe(name: String, block: () -> Boolean) {
            try {
                if (block()) Log.i(tag, "$name notification sent") else Log.w(tag, "$name notification not sent")
            } catch (e: Exception) {
                Log.e(tag, "$name notification failed: ${e.message}")
            }
        }
        val content = if (title.isNotEmpty()) "$title\n$message" else message
        if (on(NotificationOption.BARK)) safe("Bark") {
            val key = s(NotificationOption.BARK_DEVICE_KEY)
            if (key.isEmpty()) return@safe false
            val body = buildJsonObject {
                put("device_key", key); put("title", title); put("body", message)
                put("level", s(NotificationOption.BARK_LEVEL).ifEmpty { "active" }); put("group", s(NotificationOption.BARK_GROUP))
                put("icon", s(NotificationOption.BARK_ICON)); put("sound", s(NotificationOption.BARK_SOUND)); put("url", s(NotificationOption.BARK_URL))
                when (s(NotificationOption.BARK_ARCHIVE)) {
                    "Save" -> put("isArchive", "1")
                    "Do Not Save" -> put("isArchive", "0")
                }
            }
            postJson(s(NotificationOption.BARK_SERVER_URL).trimEnd('/') + "/push", body)
        }
        /** "[N image(s) attached]" for the text-only providers (ok-script QQBot/PushPlus). */
        fun withImageCount(text: String, suffix: String = "[${images.size} image(s) attached]") =
            if (images.isEmpty()) text else if (text.isNotEmpty()) "$text\n$suffix" else suffix
        if (on(NotificationOption.DISCORD)) safe("Discord") {
            val hook = s(NotificationOption.DISCORD_WEBHOOK)
            if (hook.isEmpty()) return@safe false
            val discordContent = if (title.isNotEmpty()) "**$title**\n$message" else message
            if (images.isEmpty()) postJson(hook, buildJsonObject {
                put("content", discordContent)
                put("username", appName)
            }) else postMultipart(
                hook,
                listOf(Part("content", discordContent), Part("username", appName)) +
                    images.mapIndexed { i, png -> Part("files[$i]", fileName = "notification_${i + 1}.png", bytes = png) },
            )
        }
        if (on(NotificationOption.TELEGRAM)) safe("Telegram") {
            val token = s(NotificationOption.TELEGRAM_BOT_TOKEN)
            val chat = s(NotificationOption.TELEGRAM_CHAT_ID)
            if (token.isEmpty() || chat.isEmpty()) return@safe false
            val base = "$telegramApi/bot$token"
            (content.isEmpty() || postJson("$base/sendMessage", buildJsonObject { put("chat_id", chat); put("text", content) })) &&
                images.all { png ->
                    postMultipart("$base/sendPhoto", listOf(Part("chat_id", chat), Part("photo", fileName = "notification.png", bytes = png)))
                }
        }
        if (on(NotificationOption.WECOM)) safe("WeCom") {
            val hook = s(NotificationOption.WECOM_WEBHOOK)
            if (hook.isEmpty()) return@safe false
            (content.isEmpty() || postJson(hook, buildJsonObject {
                put("msgtype", "markdown")
                put("markdown", buildJsonObject { put("content", content) })
            })) && images.all { png ->
                postJson(hook, buildJsonObject {
                    put("msgtype", "image")
                    put("image", buildJsonObject {
                        put("base64", Base64.getEncoder().encodeToString(png))
                        put("md5", MessageDigest.getInstance("MD5").digest(png).joinToString("") { "%02x".format(it) })
                    })
                })
            }
        }
        if (on(NotificationOption.QQ_BOT)) safe("QQ Bot") {
            val id = s(NotificationOption.QQ_BOT_APP_ID)
            val token = s(NotificationOption.QQ_BOT_TOKEN)
            val channel = s(NotificationOption.QQ_BOT_CHANNEL_ID)
            if (id.isEmpty() || token.isEmpty() || channel.isEmpty()) return@safe false
            postJson(
                "https://api.sgroup.qq.com/channels/${URLEncoder.encode(channel, "UTF-8")}/messages",
                buildJsonObject { put("content", withImageCount(content)) },
                mapOf("Authorization" to "Bot $id.$token"),
            )
        }
        if (on(NotificationOption.PUSHPLUS)) safe("PushPlus") {
            val token = s(NotificationOption.PUSHPLUS_TOKEN)
            if (token.isEmpty()) return@safe false
            postJson("https://www.pushplus.plus/send", buildJsonObject {
                put("token", token); put("title", title); put("content", withImageCount(message).ifEmpty { title }); put("template", "txt")
                s(NotificationOption.PUSHPLUS_TOPIC).takeIf { it.isNotEmpty() }?.let { put("topic", it) }
            })
        }
        if (on(NotificationOption.NTFY)) safe("ntfy") {
            val dest = ntfyDestination(s(NotificationOption.NTFY_TOPIC_URL)) ?: run {
                Log.w(tag, "ntfy notification needs a topic URL such as https://ntfy.sh/your-topic"); return@safe false
            }
            val token = s(NotificationOption.NTFY_TOKEN)
            postJson(
                dest.first,
                buildJsonObject {
                    val text = withImageCount(message, "[${images.size} image(s) not sent: ntfy notifications are text only]")
                    put("topic", dest.second); put("message", text.ifEmpty { title })
                    if (title.isNotEmpty()) put("title", title)
                },
                if (token.isEmpty()) emptyMap() else mapOf("Authorization" to if (' ' in token) token else "Bearer $token"),
            )
        }
        if (on(NotificationOption.SMTP)) safe("SMTP") {
            smtp(
                s(NotificationOption.SMTP_HOST), (c[NotificationOption.SMTP_PORT] as? Number)?.toInt() ?: 587,
                s(NotificationOption.SMTP_USERNAME), s(NotificationOption.SMTP_PASSWORD), on(NotificationOption.SMTP_USE_TLS),
                s(NotificationOption.SMTP_DEFAULT_SENDER), s(NotificationOption.SMTP_DEFAULT_RECIPIENT),
                title.ifEmpty { "$appName Notification" }, message, images,
            )
        }
    }

    /** ntfy: publish JSON to the server root, the topic in the body (keeps non-ASCII titles out of headers). */
    private fun ntfyDestination(topicUrl: String): Pair<String, String>? = runCatching {
        if (topicUrl.isEmpty() || topicUrl.any { it.isWhitespace() } || '\\' in topicUrl) return null
        val u = URI(topicUrl)
        if (u.scheme !in listOf("http", "https") || u.host.isNullOrEmpty() || u.userInfo != null) return null
        val path = (u.path ?: "").trimEnd('/')
        val topic = path.substringAfterLast('/')
        if (topic.isEmpty() || path.split('/').any { it == "." || it == ".." }) return null
        val prefix = path.substringBeforeLast('/', "")
        "${u.scheme}://${u.rawAuthority}$prefix/" to topic
    }.getOrNull()

    private fun postJson(url: String, body: JsonObject, headers: Map<String, String> = emptyMap()): Boolean {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = false
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            for ((k, v) in headers) conn.setRequestProperty(k, v)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = runCatching { conn.errorStream?.bufferedReader()?.readText()?.take(300) }.getOrNull()
                Log.w(tag, "POST ${URL(url).host} -> HTTP $code ${err ?: ""}")
                return false
            }
            return true
        } finally {
            conn.disconnect()
        }
    }

    private class Part(val name: String, val value: String? = null, val fileName: String? = null, val bytes: ByteArray? = null)

    /** multipart/form-data POST (requests' `data=` + `files=`). */
    private fun postMultipart(url: String, parts: List<Part>): Boolean {
        val boundary = "----okww" + UUID.randomUUID().toString().replace("-", "")
        val body = ByteArrayOutputStream()
        fun w(s: String) = body.write(s.toByteArray(Charsets.UTF_8))
        for (p in parts) {
            w("--$boundary\r\n")
            if (p.bytes != null) {
                w("Content-Disposition: form-data; name=\"${p.name}\"; filename=\"${p.fileName}\"\r\nContent-Type: image/png\r\n\r\n")
                body.write(p.bytes)
            } else {
                w("Content-Disposition: form-data; name=\"${p.name}\"\r\n\r\n${p.value.orEmpty()}")
            }
            w("\r\n")
        }
        w("--$boundary--\r\n")
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = false
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            conn.setFixedLengthStreamingMode(body.size())
            conn.outputStream.use { body.writeTo(it) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val err = runCatching { conn.errorStream?.bufferedReader()?.readText()?.take(300) }.getOrNull()
                Log.w(tag, "POST ${URL(url).host} -> HTTP $code ${err ?: ""}")
                return false
            }
            return true
        } finally {
            conn.disconnect()
        }
    }

    /** Minimal SMTP client: SMTPS on 465, STARTTLS otherwise (when TLS is on), AUTH LOGIN, a plain text mail. */
    private fun smtp(
        host: String, port: Int, user: String, password: String, tls: Boolean,
        sender: String, recipients: String, subject: String, text: String, images: List<ByteArray> = emptyList(),
    ): Boolean {
        if (host.isEmpty() || sender.isEmpty() || recipients.isEmpty()) {
            Log.w(tag, "SMTP notification enabled but host/sender/recipient not configured"); return false
        }
        val ssl = SSLSocketFactory.getDefault() as SSLSocketFactory
        var socket: Socket = if (tls && port == 465) ssl.createSocket(host, port).also { (it as SSLSocket).startHandshake() }
        else Socket().apply { connect(InetSocketAddress(host, port), 30_000) }
        socket.soTimeout = 30_000
        try {
            var reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            var writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
            fun reply(): Int {
                var line: String
                do {
                    line = reader.readLine() ?: throw IllegalStateException("SMTP connection closed")
                } while (line.length > 3 && line[3] == '-')
                return line.take(3).toIntOrNull() ?: 0
            }
            fun cmd(c: String, vararg ok: Int): Int {
                writer.write(c + "\r\n"); writer.flush()
                val r = reply()
                if (r !in ok) throw IllegalStateException("SMTP '${c.substringBefore(' ')}' failed: $r")
                return r
            }
            if (reply() != 220) throw IllegalStateException("SMTP greeting failed")
            cmd("EHLO localhost", 250)
            if (tls && port != 465) {
                cmd("STARTTLS", 220)
                socket = ssl.createSocket(socket, host, port, true).also { (it as SSLSocket).startHandshake() }
                reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
                cmd("EHLO localhost", 250)
            }
            val b64 = Base64.getEncoder()
            if (user.isNotEmpty()) {
                cmd("AUTH LOGIN", 334)
                cmd(b64.encodeToString(user.toByteArray()), 334)
                cmd(b64.encodeToString(password.toByteArray()), 235)
            }
            cmd("MAIL FROM:<$sender>", 250)
            val to = recipients.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            for (r in to) cmd("RCPT TO:<$r>", 250, 251)
            cmd("DATA", 354)
            val subj = "=?UTF-8?B?" + b64.encodeToString(subject.toByteArray(Charsets.UTF_8)) + "?="
            val body = b64.encodeToString(text.toByteArray(Charsets.UTF_8)).chunked(76).joinToString("\r\n")
            val headers = "From: $sender\r\nTo: ${to.joinToString(", ")}\r\nSubject: $subj\r\nMIME-Version: 1.0\r\n"
            val textPart = "Content-Type: text/plain; charset=utf-8\r\nContent-Transfer-Encoding: base64\r\n\r\n$body\r\n"
            val mail = if (images.isEmpty()) "$headers$textPart." else {
                // multipart/mixed with the images as attachments (EmailMessage.add_attachment); base64 lines never
                // start with '.', so no dot-stuffing is needed
                val boundary = "okww-" + UUID.randomUUID().toString().replace("-", "")
                buildString {
                    append(headers).append("Content-Type: multipart/mixed; boundary=\"$boundary\"\r\n\r\n")
                    append("--$boundary\r\n").append(textPart)
                    images.forEachIndexed { i, png ->
                        val name = "notification_${i + 1}.png"
                        append("--$boundary\r\nContent-Type: image/png; name=\"$name\"\r\n")
                        append("Content-Disposition: attachment; filename=\"$name\"\r\nContent-Transfer-Encoding: base64\r\n\r\n")
                        append(b64.encodeToString(png).chunked(76).joinToString("\r\n")).append("\r\n")
                    }
                    append("--$boundary--\r\n.")
                }
            }
            cmd(mail, 250)
            runCatching { cmd("QUIT", 221) }
            return true
        } finally {
            runCatching { socket.close() }
        }
    }

    fun close() {
        thread.interrupt()
        val left = ArrayList<Request>()
        queue.drainTo(left)
        for (r in left) release(r.images)
    }

    companion object {
        const val MAX_PENDING_IMAGES = 4
    }
}
