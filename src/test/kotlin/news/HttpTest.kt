package news

import io.ktor.client.request.*
import io.ktor.client.request.forms.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.testing.*
import io.ktor.utils.io.*
import kotlinx.coroutines.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlin.test.*

class HttpTest {
    @Test fun `pages render without JS and subscription forms validate then redirect`() = testApplication {
        application { newsModule(demo = false) }
        val browser = createClient { followRedirects = false }
        val topics = browser.get("/topics")
        assertEquals(HttpStatusCode.OK, topics.status)
        val cookie = topics.headers[HttpHeaders.SetCookie]!!.substringBefore(';')
        val csrf = Regex("name=\"csrf\"[^>]*value=\"([^\"]+)\"").find(topics.bodyAsText())!!.groupValues[1]
        val denied = browser.submitForm("/topics", Parameters.build { append("csrf", "wrong") }) {
            header(HttpHeaders.Cookie, cookie)
        }
        assertEquals(HttpStatusCode.Forbidden, denied.status)
        val invalid = browser.submitForm("/topics", parameters { append("csrf", csrf); append("topic", "UNKNOWN") }) {
            header(HttpHeaders.Cookie, cookie)
        }
        assertEquals(HttpStatusCode.BadRequest, invalid.status)
        val saved = browser.submitForm("/topics", parameters { append("csrf", csrf); append("topic", "KOTLIN") }) {
            header(HttpHeaders.Cookie, cookie)
        }
        assertEquals(HttpStatusCode.SeeOther, saved.status)
        val feed = browser.get("/") { header(HttpHeaders.Cookie, cookie) }.bodyAsText()
        assertContains(feed, "Making data flow visible")
        assertFalse(feed.contains("A smaller, calmer web"))
        assertContains(browser.get("/").bodyAsText(), "A smaller, calmer web")
        assertEquals(HttpStatusCode.NotFound, browser.get("/posts/999").status)
        assertContains(browser.get("/posts/1").bodyAsText(), "A smaller, calmer web")
        assertEquals(HttpStatusCode.OK, browser.get("/static/live.js").status)
    }

    @Test fun `detail forms and multiplexed SSE update conditional regions`() = testApplication {
        val store = NewsStore()
        store.publish(Post(4, "A related web story", Topic.WEB, "Body"))
        application { newsModule(store = store, demo = false) }
        val browser = createClient { followRedirects = false }
        val page = browser.get("/posts/1")
        val cookie = page.headers[HttpHeaders.SetCookie]!!.substringBefore(';')
        val csrf = Regex("name=\"csrf\"[^>]*value=\"([^\"]+)\"").find(page.bodyAsText())!!.groupValues[1]
        suspend fun update(feature: String, value: String, token: String = csrf) =
            browser.submitForm("/posts/1/options", parameters {
                append("csrf", token); append("feature", feature); append(feature, value)
            }) { header(HttpHeaders.Cookie, cookie) }
        assertEquals(HttpStatusCode.Forbidden, update("comments", "true", "wrong").status)
        assertEquals(HttpStatusCode.BadRequest, update("comments", "invalid").status)
        assertEquals(HttpStatusCode.SeeOther, update("related", "on").status)
        assertEquals(HttpStatusCode.SeeOther, update("comments", "true").status)
        val enabled = browser.get("/posts/1") { header(HttpHeaders.Cookie, cookie) }.bodyAsText()
        assertContains(enabled, "A related web story")
        assertContains(enabled, "An interesting perspective.")
        assertContains(enabled, "Hide live comments")
        // A different browser does not inherit these feature preferences.
        assertContains(browser.get("/posts/1").bodyAsText(), "Comments are collapsed.")
        withTimeout(10_000) {
            browser.prepareGet("/events/posts/1") { header(HttpHeaders.Cookie, cookie) }.execute { response ->
                val channel = response.bodyAsChannel()
                suspend fun untilRegion(target: String, text: String) {
                    while (true) {
                        val line = channel.readUTF8Line() ?: error("SSE ended early")
                        if (!line.startsWith("data:")) continue
                        val update = Json.decodeFromString<RegionUpdate>(line.removePrefix("data:").trim())
                        if (update.target == target && text in update.html) return
                    }
                }
                store.addComment(1, Comment("Reader", "A conditional live comment"))
                untilRegion("comments", "A conditional live comment")
                store.publish(Post(5, "Another related dispatch", Topic.WEB, "Body"))
                untilRegion("related", "Another related dispatch")
                assertEquals(HttpStatusCode.SeeOther, update("comments", "false").status)
                untilRegion("comments", "Comments are collapsed.")
                channel.cancel()
            }
        }
    }

    @Test fun `SSE sends initial snapshot changes and a fresh snapshot on reconnect`() = testApplication {
        val store = NewsStore()
        application { newsModule(store = store, demo = false) }
        val response = client.get("/")
        val cookie = response.headers[HttpHeaders.SetCookie]!!.substringBefore(';')
        suspend fun readRegion(channel: ByteReadChannel): RegionUpdate {
            while (true) {
                val line = channel.readUTF8Line() ?: error("SSE ended early")
                if (line.startsWith("data:")) return Json.decodeFromString(line.removePrefix("data:").trim())
            }
        }
        withTimeout(10_000) {
            client.prepareGet("/events/feed") { header(HttpHeaders.Cookie, cookie) }.execute {
                assertTrue(it.contentType()!!.match(ContentType.Text.EventStream))
                val channel = it.bodyAsChannel()
                assertContains(readRegion(channel).html, "A smaller, calmer web")
                store.publish(Post(4, "Live story", Topic.WEB, "Arrived over SSE"))
                assertContains(readRegion(channel).html, "Live story")
                channel.cancel()
            }
            client.prepareGet("/events/feed") { header(HttpHeaders.Cookie, cookie) }.execute {
                val channel = it.bodyAsChannel()
                assertContains(readRegion(channel).html, "Live story")
                channel.cancel()
            }
        }
    }
}
