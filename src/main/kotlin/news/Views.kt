package news

import kotlinx.html.*
import kotlinx.html.stream.createHTML

fun feedRegion(ui: FeedUi): String = createHTML().section {
    id = "feed"
    attributes["aria-live"] = "polite"
    h2 { +"Your briefing" }
    p(classes = "muted") { +"${ui.posts.size} stories · ${ui.topics.size} topics followed" }
    if (ui.posts.isEmpty()) p { +"No stories here yet. Follow a topic to fill your briefing." }
    ui.posts.forEach { post ->
        article(classes = "story") {
            span(classes = "tag") { +post.topic.label }
            h3 { a(href = "/posts/${post.id}") { +post.title } }
            p { +post.body.take(140) }
            a(href = "/posts/${post.id}", classes = "read") { +"Read story →" }
        }
    }
}

fun detailRegion(ui: DetailUi): String = createHTML().section {
    id = "detail"
    attributes["aria-live"] = "polite"
    val post = ui.post
    if (post == null) {
        h1 { +"Story no longer available" }
        a(href = "/") { +"Back to your briefing" }
    } else {
        span(classes = "tag") { +post.topic.label }
        h1 { +post.title }
        p(classes = "muted") { +"The Newsroom · Edition ${post.revision}" }
        p(classes = "body-copy") { +post.body }
        a(href = "/") { +"← All stories" }
    }
}

// This live summary is separate from the editable form so SSE cannot erase unsaved choices.
fun topicsRegion(ui: TopicsUi): String = createHTML().section {
    id = "topics-summary"
    attributes["aria-live"] = "polite"
    h2 { +"Currently following" }
    p { +ui.topics.sortedBy { it.ordinal }.joinToString { it.label }.ifEmpty { "No topics yet" } }
}

fun page(title: String, events: String, content: MAIN.() -> Unit): String = "<!DOCTYPE html>\n" + createHTML().html {
    lang = "en"
    head {
        meta { charset = "utf-8" }
        meta { name = "viewport"; this.content = "width=device-width, initial-scale=1" }
        title { +"$title · Newsroom" }
        link(rel = "stylesheet", href = "/static/style.css")
        script(src = "/static/live.js") { defer = true }
    }
    body {
        attributes["data-events"] = events
        header {
            a(href = "/", classes = "brand") { +"THE NEWSROOM" }
            nav {
                a(href = "/") { +"Briefing" }
                a(href = "/topics") { +"Your topics" }
            }
        }
        main { content() }
        footer {
            span { id = "connection"; attributes["role"] = "status"; +"Live updates connecting…" }
            p { +"An evolving demo edition. Fresh stories arrive every 20 seconds." }
        }
    }
}
fun feedPage(ui: FeedUi): String = page("Briefing", "/events/feed") {
    p(classes = "eyebrow") { +"A little perspective, in real time" }
    h1 { +"Stay curious." }
    p(classes = "intro") { +"Ideas, discoveries, and a quieter way to keep up." }
    unsafe { +feedRegion(ui) }
}
fun detailPage(
    ui: DetailUi, id: Int, reader: ReaderSession,
    related: FeatureUi<List<Post>>, comments: FeatureUi<List<Comment>>,
): String = page("Story", "/events/posts/$id") {
    unsafe { +detailRegion(ui) }
    form(action = "/posts/$id/options", method = FormMethod.post) {
        input(type = InputType.hidden, name = "csrf") { value = reader.csrf }
        fieldSet {
            legend { +"Explore this story" }
            label(classes = "choice") {
                input(type = InputType.checkBox, name = "related") {
                    value = "on"; checked = reader.detailOptions.value.related
                }
                +"More on this topic"
            }
            p { +"Preferences apply to story pages in this browser." }
        }
        input(type = InputType.hidden, name = "feature") { value = "related" }
        button(type = ButtonType.submit) { +"Apply preview preference" }
    }
    unsafe { +relatedRegion(related) }
    form(action = "/posts/$id/options", method = FormMethod.post) {
        input(type = InputType.hidden, name = "csrf") { value = reader.csrf }
        input(type = InputType.hidden, name = "feature") { value = "comments" }
        input(type = InputType.hidden, name = "comments") { value = (!reader.detailOptions.value.comments).toString() }
        button(type = ButtonType.submit) {
            attributes["aria-expanded"] = reader.detailOptions.value.comments.toString()
            attributes["aria-controls"] = "comments"
            +if (reader.detailOptions.value.comments) "Hide live comments" else "Show live comments"
        }
    }
    unsafe { +commentsRegion(comments) }
}
fun topicsPage(reader: ReaderSession, saved: Boolean): String = page("Your topics", "/events/topics") {
    h1 { +"Follow your curiosity." }
    p(classes = "intro") { +"Choose what belongs in your briefing. Your choices apply to this browser." }
    if (saved) p(classes = "notice") { attributes["role"] = "status"; +"Your topics have been saved." }
    form(action = "/topics", method = FormMethod.post) {
        input(type = InputType.hidden, name = "csrf") { value = reader.csrf }
        fieldSet {
            legend { +"Topics of interest" }
            Topic.entries.forEach { topic ->
                label(classes = "choice") {
                    input(type = InputType.checkBox, name = "topic") {
                        value = topic.name
                        checked = topic in reader.topics.value
                    }
                    +topic.label
                }
            }
        }
        button(type = ButtonType.submit) { +"Save topics" }
    }
    unsafe { +topicsRegion(TopicsUi(reader.topics.value)) }
}

fun relatedRegion(ui: FeatureUi<List<Post>>): String = createHTML().section {
    id = "related"
    attributes["aria-live"] = "polite"
    h2 { +"More on this topic" }
    when (ui) {
        FeatureUi.Disabled -> p { +"Enable the preview to see related stories." }
        FeatureUi.Loading -> p { +"Loading related stories…" }
        is FeatureUi.Content -> {
            if (ui.value.isEmpty()) p { +"No other stories yet. New stories will appear here live." }
            ul { ui.value.forEach { post -> li { a(href = "/posts/${post.id}") { +post.title } } } }
        }
    }
}

fun commentsRegion(ui: FeatureUi<List<Comment>>): String = createHTML().section {
    id = "comments"
    attributes["aria-live"] = "polite"
    h2 { +"Live comments" }
    when (ui) {
        FeatureUi.Disabled -> p { +"Comments are collapsed." }
        FeatureUi.Loading -> p { +"Loading comments…" }
        is FeatureUi.Content -> {
            if (ui.value.isEmpty()) p { +"No comments yet." }
            ui.value.forEach { comment -> article(classes = "story") {
                strong { +comment.author }
                p { +comment.text }
            } }
        }
    }
}
