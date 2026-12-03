# Newsroom

A small Kotlin/JVM news app: server-rendered pages, explicit Flow presenters, and live HTML fragments over Server-Sent Events. No JavaScript libraries, or client build pipeline.

## Run

Install JDK 17 or newer, then:

```sh
./gradlew run
```

Open <http://localhost:8080>. The server binds to loopback; set `PORT` to change the port. Follow topics at `/topics`, then open your briefing in another tab to see preferences propagate live. A demo coroutine publishes a story every 20 seconds. Ordinary links and form submissions work with JavaScript disabled; live updates require JavaScript.

```sh
./gradlew test
./gradlew build
```

Gradle 9.9.1 is pinned in the wrapper. Dependencies and Kotlin plugins are pinned in `gradle/libs.versions.toml`:

| Component | Version | Release source |
| --- | --- | --- |
| Kotlin | 2.4.21 | [Kotlin releases](https://kotlinlang.org/docs/releases.html) |
| Ktor | 3.6.1 | [Ktor release](https://github.com/ktorio/ktor/releases/tag/3.6.1) |
| kotlinx.coroutines | 1.11.0 | [Coroutines release](https://github.com/Kotlin/kotlinx.coroutines/releases/tag/1.11.0) |
| kotlinx.serialization | 1.13.0 | [Serialization release](https://github.com/Kotlin/kotlinx.serialization/releases/tag/v1.13.0) |
| kotlinx.html | 0.12.0 | [HTML releases](https://github.com/Kotlin/kotlinx.html/releases) |

Stable versions checked on 13 November 2026. The direct application dependencies are Ktor and the requested kotlinx libraries, plus Kotlin's standard library. The only Kotlin compiler plugins are JVM and serialization. Tests use Kotlin Test/JUnit, Ktor's test host, and coroutines-test.

## Data flow and lifetime

`Domain.kt` holds immutable domain/UI values, an in-memory news store, and presenters. The feed explicitly combines posts and the browser's selected topics. Detail presentation maps only the selected post, so unrelated stories do not emit detail changes. Topics presentation observes the saved selection.

`Views.kt` uses the same typed kotlinx.html region renderers for the initial page and SSE fragments. User-facing text is escaped by the DSL. `unsafe` is used solely to embed HTML already produced by those renderers; never pass untrusted HTML to it.

`Regions.kt` maps each presenter's `StateFlow<Ui>` into a distinct HTML region. State equality suppresses unchanged UI values; a second equality check suppresses identical rendered fragments. Region boundaries are explicit: the feed, the story, and the saved-topic summary. The editable topics form is outside the live region so incoming events preserve unsaved selections. The browser replaces a region and restores focus on a matching story link; this is a small replacement strategy, not a general DOM morphing engine. Keep interactive form controls outside live regions.

`Application.kt` creates presenters inside a `coroutineScope` owned by each SSE request. `stateIn` uses `SharingStarted.Eagerly` because its lifetime is already bounded by that connection. Heartbeat and region flows merge into one sender. Disconnect/write failure cancels the connection's presenter producers and heartbeat; a silent broken connection is detected on a later write (heartbeats every 15 seconds). Demo publishing runs in the application's scope and stops with the application.

Each page opens one EventSource. The detail page multiplexes its story, related-story preview, and live comments over that same connection. Named `region` events carry JSON `{ "target": "feed", "html": "<section ...>...</section>" }`. JSON escapes embedded line breaks. Browser-native EventSource handles reconnection. Every connection sends its presenter's current snapshot, covering changes between initial HTML and connection establishment and changes while offline. This is current-state synchronization: events have no replay log or IDs, and intermediate states may be conflated by StateFlow.

To add another region to a page, create another typed UI flow and renderer, then merge their region flows into the existing stream. Use `flatMapLatest` explicitly if a future presenter conditionally depends on another source. Do not introduce an application-scoped presenter for browser-specific state.

## Conditional detail features

Open `/posts/1`. Check **More on this topic** and apply the preference to reveal the related-story preview. Click **Show live comments** to expand seeded comments. The demo adds a comment to this story every 20 seconds; related web stories arrive as the demo cycles topics. Both controls are ordinary POST forms, so they work without JavaScript. Preferences apply to all story pages in the same browser, and each form updates only its own preference. Controls stay outside streamed regions.

`ConditionalFlows.kt` contains `startWithNull` and `flatMapLatestOrNull`. The latter cancels on absent keys, preserves subscriptions on equal keys, and emits null before each new source's data. `DetailExtrasPresenter` derives two nullable keys:

```kotlin
// A body/revision change leaves these keys equal and does not restart collection.
ui.post?.topic?.takeIf { settings.related }
ui.post?.id?.takeIf { settings.comments }
```

Those keys drive `watchRelated(topic)` and `watchComments(postId)` through the operator. Each source is a cold flow, so a disabled feature has no repository subscription. Related stories exclude the current story. Missing/disabled keys render a disabled message; enabled keys without results render a loading placeholder. Results retain their key so a new key cannot be combined with data belonging to an old key. In-memory sources usually return immediately, so loading placeholders may be too brief to notice. Cancelling the connection releases both subscriptions.

The operator tests use delayed sources to verify loading and cancellation. Presenter tests verify disabled features do not collect, revisions do not restart the subscriptions, comments update live, and connection cancellation releases all sources. The HTTP/SSE integration test covers preference validation, browser isolation, server-rendered enabled content, multiplexed updates, and collapsing comments on a connected page.

## Routes

| Method | Path | Behavior |
| --- | --- | --- |
| GET | `/` | Filtered news list |
| GET | `/posts/{id}` | Detail page, or 404 |
| GET | `/topics` | Subscription form and saved-topic summary |
| POST | `/posts/{id}/options` | CSRF-protected related-story or comments preference; redirects with 303 |
| POST | `/topics` | Validates CSRF token and topics; saves and redirects with 303 |
| GET | `/events/feed` | Live filtered feed |
| GET | `/events/posts/{id}` | Live story, related stories, and comments |
| GET | `/events/topics` | Live saved-topic summary |

## Tests and verification

Three layers cover presenter dependencies/isolation/cancellation, rendering/escaping/JSON framing, and HTTP forms/routes/SSE initial state, updates, and reconnect snapshots. `newsModule(demo = false)` makes HTTP tests deterministic; tests can publish through the injected store.

In the creation sandbox, eleven operator, presenter, and view tests passed via direct compilation with the cached Kotlin 2.4.21 compiler, coroutines 1.11.0, and HTML 0.11.0. This verifies those components, not the complete pinned build. JavaScript (`node --check`) and wrapper shell syntax checks passed. Full Gradle verification was blocked before task execution by the sandbox denying Gradle's lock-coordination socket; shell DNS resolution for dependency downloads was also unavailable. The HTTP/SSE and serialization tests still need to run with `./gradlew test` in an unrestricted development environment, including validation against HTML 0.12.0 and the other pinned artifacts.

## Demo boundaries

News and browser preferences are in memory and reset on restart. The demo retains the three original stories and up to 27 new stories. Random, HttpOnly, SameSite=Lax browser cookies reference server-held preferences; each form also carries an independent CSRF token. There is no login or durable account. Sessions expire after 24 hours of HTTP inactivity and are capped at 1,000 (oldest is evicted); an expired session on SSE asks the browser to reload. An already-connected stream retains its reader until disconnect. Clearing every checkbox intentionally produces an empty briefing.

Use this as a single-process example. Durable storage, authenticated readers, connection limits, and shared state across instances are future decisions. For deployment behind a proxy, enable streaming and disable response buffering for `/events/`; the app sends `X-Accel-Buffering: no` and `Cache-Control: no-store`. HTTP/2 termination can be supplied by the proxy. Configure trusted proxy handling and secure cookies appropriately if TLS terminates there.

Composition with explicit coroutines/Flow dependencies and using SSE for one-way updates.
