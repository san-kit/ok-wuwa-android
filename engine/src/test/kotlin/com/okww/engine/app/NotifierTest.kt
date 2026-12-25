package com.okww.engine.app

import com.okww.engine.task.Config
import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.core.MatOfByte
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Notification providers against local servers: text, image attachments and the text-only image notes. */
class NotifierTest {
    init {
        nu.pattern.OpenCV.loadLocally()
    }

    private class Req(val path: String, val contentType: String, val body: ByteArray) {
        val text get() = String(body, Charsets.ISO_8859_1)
    }

    private val requests = CopyOnWriteArrayList<Req>()
    private var expected = CountDownLatch(0)
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { ex ->
            requests += Req(ex.requestURI.path, ex.requestHeaders.getFirst("Content-Type") ?: "", ex.requestBody.readBytes())
            val reply = """{"ok":true,"errcode":0,"code":200}""".toByteArray()
            ex.sendResponseHeaders(200, reply.size.toLong())
            ex.responseBody.use { it.write(reply) }
            expected.countDown()
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"
    private val notifiers = ArrayList<Notifier>()

    @AfterTest
    fun tearDown() {
        notifiers.forEach { it.close() }
        server.stop(0)
    }

    private fun notifier(values: Map<String, Any?>, processor: (Mat) -> Unit = {}): Notifier {
        val c = Config(NotificationOption.NAME, values, null)
        return Notifier({ c }, imageProcessor = processor).also { notifiers += it }
    }

    private fun frame(): Mat = Mat(90, 160, CvType.CV_8UC3, Scalar(10.0, 20.0, 30.0))

    private fun decodePng(bytes: ByteArray): Mat = Imgcodecs.imdecode(MatOfByte(*bytes), Imgcodecs.IMREAD_COLOR)

    /** The bytes of the multipart part named [name] (between its blank line and the next boundary). */
    private fun part(req: Req, name: String): ByteArray {
        val boundary = "--" + req.contentType.substringAfter("boundary=")
        val text = req.text
        val start = text.indexOf("name=\"$name\"")
        assertTrue(start >= 0, "part $name in ${text.take(300)}")
        val dataStart = text.indexOf("\r\n\r\n", start) + 4
        val dataEnd = text.indexOf("\r\n$boundary", dataStart)
        return req.body.copyOfRange(dataStart, dataEnd)
    }

    @Test
    fun discordAttachesBlurredImages() {
        expected = CountDownLatch(1)
        val n = notifier(
            mapOf(NotificationOption.DISCORD to true, NotificationOption.DISCORD_WEBHOOK to "$base/discord"),
        ) { m -> m.setTo(Scalar(255.0, 255.0, 255.0)) } // stands in for the UID blur
        val f = frame()
        n.submit("Daily Task", "Characters dead", listOf(f))
        // the caller keeps ownership of its frame
        assertEquals(10.0, f.get(0, 0)[0])
        assertTrue(expected.await(10, TimeUnit.SECONDS))
        val r = requests.single()
        assertTrue(r.contentType.startsWith("multipart/form-data; boundary="), r.contentType)
        assertEquals("**Daily Task**\nCharacters dead", String(part(r, "content"), Charsets.UTF_8))
        assertEquals("OK-WUWA", String(part(r, "username"), Charsets.UTF_8))
        assertTrue(r.text.contains("filename=\"notification_1.png\""))
        val png = decodePng(part(r, "files[0]"))
        assertEquals(160, png.cols())
        assertEquals(255.0, png.get(5, 5)[0], "image processor applied before encoding")
    }

    @Test
    fun discordWithoutImagesPostsJson() {
        expected = CountDownLatch(1)
        val n = notifier(mapOf(NotificationOption.DISCORD to true, NotificationOption.DISCORD_WEBHOOK to "$base/discord"))
        n.submit("T", "hello")
        assertTrue(expected.await(10, TimeUnit.SECONDS))
        val r = requests.single()
        assertTrue(r.contentType.startsWith("application/json"), r.contentType)
        val json = Json.parseToJsonElement(String(r.body, Charsets.UTF_8)).jsonObject
        assertEquals("**T**\nhello", json["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun telegramSendsTextThenPhotos() {
        expected = CountDownLatch(3)
        val n = notifier(
            mapOf(
                NotificationOption.TELEGRAM to true, NotificationOption.TELEGRAM_BOT_TOKEN to "123:abc",
                NotificationOption.TELEGRAM_CHAT_ID to "42",
            )
        )
        n.telegramApi = base
        n.submit("Daily Task", "done", listOf(frame(), frame()))
        assertTrue(expected.await(10, TimeUnit.SECONDS), "requests: ${requests.map { it.path }}")
        assertEquals(listOf("/bot123:abc/sendMessage", "/bot123:abc/sendPhoto", "/bot123:abc/sendPhoto"), requests.map { it.path })
        val text = Json.parseToJsonElement(String(requests[0].body, Charsets.UTF_8)).jsonObject
        assertEquals("Daily Task\ndone", text["text"]!!.jsonPrimitive.content)
        assertEquals("42", String(part(requests[1], "chat_id"), Charsets.UTF_8))
        assertEquals(160, decodePng(part(requests[1], "photo")).cols())
    }

    @Test
    fun weComSendsBase64ImagesAndNtfySaysTheyWereDropped() {
        expected = CountDownLatch(3)
        val n = notifier(
            mapOf(
                NotificationOption.WECOM to true, NotificationOption.WECOM_WEBHOOK to "$base/wecom",
                NotificationOption.NTFY to true, NotificationOption.NTFY_TOPIC_URL to "$base/ntfy/mytopic",
            )
        )
        n.submit("Title", "msg", listOf(frame()))
        assertTrue(expected.await(10, TimeUnit.SECONDS), "requests: ${requests.map { it.path }}")
        val wecom = requests.filter { it.path == "/wecom" }.map { Json.parseToJsonElement(String(it.body, Charsets.UTF_8)).jsonObject }
        assertEquals(listOf("markdown", "image"), wecom.map { it["msgtype"]!!.jsonPrimitive.content })
        val image = wecom[1]["image"]!!.jsonObject
        val bytes = Base64.getDecoder().decode(image["base64"]!!.jsonPrimitive.content)
        val md5 = java.security.MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals(md5, image["md5"]!!.jsonPrimitive.content)
        val ntfy = Json.parseToJsonElement(String(requests.single { it.path == "/ntfy/" }.body, Charsets.UTF_8)).jsonObject
        assertEquals("mytopic", ntfy["topic"]!!.jsonPrimitive.content)
        assertEquals("msg\n[1 image(s) not sent: ntfy notifications are text only]", ntfy["message"]!!.jsonPrimitive.content)
    }

    @Test
    fun smtpAttachesImages() {
        val ss = ServerSocket(0)
        val mail = StringBuilder()
        val done = CountDownLatch(1)
        thread(isDaemon = true) {
            ss.accept().use { s ->
                val r = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                val w = OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8)
                fun say(line: String) { w.write(line + "\r\n"); w.flush() }
                say("220 test")
                while (true) {
                    val line = r.readLine() ?: break
                    when {
                        line.startsWith("EHLO") -> say("250 ok")
                        line.startsWith("MAIL") || line.startsWith("RCPT") -> say("250 ok")
                        line == "DATA" -> {
                            say("354 go")
                            while (true) {
                                val l = r.readLine() ?: break
                                if (l == ".") break
                                mail.append(l).append('\n')
                            }
                            say("250 queued")
                        }
                        line == "QUIT" -> { say("221 bye"); break }
                    }
                }
            }
            done.countDown()
        }
        val n = notifier(
            mapOf(
                NotificationOption.SMTP to true, NotificationOption.SMTP_HOST to "127.0.0.1",
                NotificationOption.SMTP_PORT to ss.localPort, NotificationOption.SMTP_USE_TLS to false,
                NotificationOption.SMTP_DEFAULT_SENDER to "a@example.com", NotificationOption.SMTP_DEFAULT_RECIPIENT to "b@example.com",
            )
        )
        n.submit("Daily Task", "done", listOf(frame()))
        assertTrue(done.await(15, TimeUnit.SECONDS))
        ss.close()
        val m = mail.toString()
        assertTrue(m.contains("Content-Type: multipart/mixed; boundary="), m.take(400))
        assertTrue(m.contains("Content-Disposition: attachment; filename=\"notification_1.png\""))
        val b64 = m.substringAfter("filename=\"notification_1.png\"").substringAfter("\n\n").substringBefore("\n--").replace("\n", "")
        assertEquals(160, decodePng(Base64.getDecoder().decode(b64)).cols())
        val text = m.substringAfter("Content-Type: text/plain; charset=utf-8").substringAfter("\n\n").substringBefore("\n--").replace("\n", "")
        assertEquals("done", String(Base64.getDecoder().decode(text), Charsets.UTF_8))
    }

    @Test
    fun noProviderNoCopies() {
        // nothing enabled: submit returns without touching the images
        val n = notifier(emptyMap())
        val f = frame()
        n.submit("T", "m", listOf(f))
        Thread.sleep(200)
        assertTrue(requests.isEmpty())
        f.release()
    }
}
