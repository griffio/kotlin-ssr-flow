package news

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.cio.*
import io.ktor.server.engine.*
import io.ktor.server.http.content.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.sse.*
import io.ktor.sse.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Clock
import kotlin.time.Duration.Companion.seconds

private const val COOKIE = "news_reader"
private const val SESSION_TTL = 24 * 60 * 60 * 1000L

// Bounded, expiring in-memory browser sessions for this single-process demo.
class Readers(private val clock: Clock = Clock.systemUTC()) {
    private data class Entry(val reader: ReaderSession, var touched: Long)
    private val entries = mutableMapOf<String, Entry>()
    @Synchronized fun find(id: String?): ReaderSession? {
        val now = clock.millis()
        entries.entries.removeIf { now - it.value.touched >= SESSION_TTL }
        return entries[id]?.also { it.touched = now }?.reader
    }
    @Synchronized fun create(): ReaderSession {
        find(null)
        if (entries.size >= 1000) entries.remove(entries.minBy { it.value.touched }.key)
        return ReaderSession().also { entries[it.id] = Entry(it, clock.millis()) }
    }
}

fun main() {
    embeddedServer(CIO, host = "127.0.0.1", port = System.getenv("PORT")?.toIntOrNull() ?: 8080) {
        newsModule()
    }.start(wait = true)
}

fun Application.newsModule(
    store: NewsStore = NewsStore(),
    readers: Readers = Readers(),
    demo: Boolean = true,
) {
    install(SSE)
    install(createApplicationPlugin("StreamHeaders") {
        onCall { call ->
            if (call.request.path().startsWith("/events/")) {
                call.response.header(HttpHeaders.CacheControl, "no-store")
                call.response.header("X-Accel-Buffering", "no")
            }
        }
    })
    if (demo) launch(CoroutineName("demo-news")) {
        var sequence = 4
        while (isActive) {
            delay(20.seconds)
            val topic = Topic.entries[(sequence - 4) % Topic.entries.size]
            store.publish(Post(sequence, "${topic.label} dispatch #${sequence - 3}", topic,
                "A fresh story from the ${topic.label.lowercase()} desk. This fragment arrived as server-rendered HTML over SSE."))
            store.addComment(1, Comment("Demo reader", "Live observation #${sequence - 3}: a new perspective from the newsroom."))
            sequence++
        }
    }
    fun ApplicationCall.reader(): ReaderSession = readers.find(request.cookies[COOKIE]) ?: readers.create().also {
        response.cookies.append(Cookie(COOKIE, it.id, path = "/", httpOnly = true,
            secure = request.local.scheme == "https", extensions = mapOf("SameSite" to "Lax")))
    }
    routing {
        staticResources("/static", "static")
        get("/") {
            val reader = call.reader()
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respondText(feedPage(feedUi(store.posts.value, reader.topics.value)), ContentType.Text.Html)
        }
        get("/posts/{id}") {
            val id = call.parameters["id"]?.toIntOrNull()
            val post = store.posts.value.find { it.id == id }
            if (post == null) {
                call.respondText("Story not found", status = HttpStatusCode.NotFound)
            } else {
                val reader = call.reader()
                call.response.header(HttpHeaders.CacheControl, "no-store")
                call.respondText(detailPage(DetailUi(post), post.id, reader,
                    if (reader.detailOptions.value.related) FeatureUi.Content(store.relatedSnapshot(post)) else FeatureUi.Disabled,
                    if (reader.detailOptions.value.comments) FeatureUi.Content(store.commentsSnapshot(post.id)) else FeatureUi.Disabled), ContentType.Text.Html)
            }
        }
        post("/posts/{id}/options") {
            val reader = readers.find(call.request.cookies[COOKIE])
            val params = call.receiveParameters()
            if (reader == null || params["csrf"] != reader.csrf) {
                call.respondText("Session expired or invalid form. Reload the story page.", status = HttpStatusCode.Forbidden)
                return@post
            }
            val id = call.parameters["id"]?.toIntOrNull()
            if (store.posts.value.none { it.id == id }) {
                call.respondText("Story not found", status = HttpStatusCode.NotFound)
                return@post
            }
            val feature = params["feature"]
            val values = feature?.let { params.getAll(it) }
            if (params.getAll("feature")?.size != 1 || feature !in setOf("related", "comments") ||
                values?.let { it.size != 1 || it.single() !in setOf("on", "true", "false") } == true) {
                call.respondText("Invalid preview preference", status = HttpStatusCode.BadRequest)
                return@post
            }
            reader.setDetailFeature(feature!!, values?.single() in setOf("on", "true"))
            call.response.header(HttpHeaders.Location, "/posts/$id")
            call.respond(HttpStatusCode.SeeOther)
        }
        get("/topics") {
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respondText(topicsPage(call.reader(), call.request.queryParameters["saved"] == "1"), ContentType.Text.Html)
        }
        post("/topics") {
            val reader = readers.find(call.request.cookies[COOKIE])
            val params = call.receiveParameters()
            if (reader == null || params["csrf"] != reader.csrf) {
                call.respondText("Session expired or invalid form. Reload the topics page.", status = HttpStatusCode.Forbidden)
                return@post
            }
            val names = params.getAll("topic").orEmpty()
            if (names.any { name -> Topic.entries.none { it.name == name } }) {
                call.respondText("Unknown topic", status = HttpStatusCode.BadRequest)
                return@post
            }
            reader.subscribe(names.map(Topic::valueOf).toSet())
            call.response.header(HttpHeaders.Location, "/topics?saved=1")
            call.respond(HttpStatusCode.SeeOther)
        }
        sse("/events/{page}") {
            val reader = readers.find(call.request.cookies[COOKIE])
            if (reader == null) {
                send(ServerSentEvent(event = "expired", data = "Reload this page to reconnect."))
                return@sse
            }
            coroutineScope {
                val updates = when (call.parameters["page"]) {
                    "feed" -> regionUpdates(FeedPresenter(store, reader, this).state, "feed", ::feedRegion)
                    "topics" -> regionUpdates(TopicsPresenter(reader, this).state, "topics-summary", ::topicsRegion)
                    else -> return@coroutineScope
                }
                stream(updates)
            }
        }
        sse("/events/posts/{id}") {
            val reader = readers.find(call.request.cookies[COOKIE])
            if (reader == null) {
                send(ServerSentEvent(event = "expired", data = "Reload this page to reconnect."))
                return@sse
            }
            val id = call.parameters["id"]?.toIntOrNull() ?: return@sse
            coroutineScope {
                val detail = DetailPresenter(store, id, this)
                val extras = DetailExtrasPresenter(store, detail.state, reader.detailOptions, this)
                stream(merge(
                    regionUpdates(detail.state, "detail", ::detailRegion),
                    regionUpdates(extras.related, "related", ::relatedRegion),
                    regionUpdates(extras.comments, "comments", ::commentsRegion),
                ))
            }
        }
    }
}

private suspend fun ServerSSESession.stream(updates: Flow<RegionUpdate>) {
    val heartbeat = flow {
        while (currentCoroutineContext().isActive) {
            delay(15.seconds)
            emit(ServerSentEvent(comments = "keep-alive"))
        }
    }
    // One writer; structured cancellation also stops heartbeat and stateIn producers.
    merge(updates.map { ServerSentEvent(event = "region", data = Json.encodeToString(it)) }, heartbeat)
        .collect { send(it) }
}
