package zed.rainxch.details.data.repository

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import zed.rainxch.core.domain.model.settings.TranslationProvider
import zed.rainxch.core.domain.repository.CardDescriptionRepository.Options
import zed.rainxch.details.data.translation.CardDescriptionStore
import zed.rainxch.details.data.translation.alreadyInDescriptionLanguage
import zed.rainxch.details.data.translation.descriptionTarget
import zed.rainxch.details.data.translation.diskKey
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardDescriptionRepositoryTest {
    private val zh = Options("zh-CN", TranslationProvider.GOOGLE)
    private val source = "An Android file browser for GitHub"

    private class MemoryStore : CardDescriptionStore {
        val rows = ConcurrentHashMap<String, String>()

        override suspend fun read(key: String): String? = rows[key]

        override suspend fun write(
            key: String,
            value: String,
        ) {
            rows[key] = value
        }
    }

    private fun fixture(block: suspend (CoroutineScope) -> Unit) =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                withTimeout(8_000) { block(scope) }
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun one_request_for_concurrent_cards_and_no_network_after_restart() =
        fixture { scope ->
            val disk = MemoryStore()
            val calls = AtomicInteger()
            val config = MutableStateFlow<Options?>(zh)

            fun service() =
                CardDescriptionRepositoryImpl(scope, config, disk, { _, _ ->
                    calls.incrementAndGet()
                    delay(30)
                    "用于 GitHub 的 Android 文件浏览器"
                }, 0)
            val first = service()
            first.options.first { it == zh }
            val values = coroutineScope { List(20) { async { first.translate(source, zh) } }.awaitAll() }
            assertEquals(1, values.distinct().size)
            assertEquals(1, calls.get())
            assertEquals(values.first(), first.cached(source, zh))
            val reopened = service()
            reopened.options.first { it == zh }
            assertEquals(values.first(), reopened.translate(source, zh))
            assertEquals(1, calls.get())
            assertEquals(1, disk.rows.size)
        }

    @Test
    fun source_language_provider_and_custom_endpoint_do_not_alias() =
        fixture { scope ->
            val calls = AtomicInteger()
            val state = MutableStateFlow<Options?>(zh)
            val repo =
                CardDescriptionRepositoryImpl(scope, state, MemoryStore(), { text, config ->
                    calls.incrementAndGet()
                    "${config.provider}/${config.target}/${config.libreEndpoint}/$text"
                }, 0)
            val results = mutableSetOf<String>()
            for (config in listOf(
                zh,
                zh.copy(target = "fr"),
                zh.copy(provider = TranslationProvider.DEEPL),
                Options("fr", TranslationProvider.LIBRE_TRANSLATE, "https://first.test"),
                Options("fr", TranslationProvider.LIBRE_TRANSLATE, "https://second.test"),
            )) {
                state.value = config
                repo.options.first { it == config }
                results += repo.translate(source, config)
            }
            results += repo.translate("An edited description", state.value!!)
            assertEquals(6, calls.get())
            assertEquals(6, results.size)
            assertNotEquals(zh.diskKey("FB"), zh.diskKey("Ea"))
            assertNull(Options("zh-CN", TranslationProvider.LIBRE_TRANSLATE, "https://u:pass@server/key").diskKey(source))
        }

    @Test
    fun network_is_bounded_and_fast_scroll_cancels_waiting_work() =
        fixture { scope ->
            val calls = AtomicInteger()
            val active = AtomicInteger()
            val peak = AtomicInteger()
            val gate = CompletableDeferred<Unit>()
            val repo =
                CardDescriptionRepositoryImpl(scope, MutableStateFlow(zh), MemoryStore(), { text, _ ->
                    calls.incrementAndGet()
                    peak.accumulateAndGet(active.incrementAndGet()) { a, b -> maxOf(a, b) }
                    try {
                        gate.await()
                        "译$text"
                    } finally {
                        active.decrementAndGet()
                    }
                }, 30)
            repo.options.first { it == zh }
            val visible = List(2) { i -> scope.async { repo.translate("Visible $i", zh) } }
            while (calls.get() < 2) delay(2)
            val queued = List(16) { i -> scope.async { repo.translate("Card $i", zh) } }
            delay(50)
            queued.forEach { it.cancel() }
            queued.forEach { it.join() }
            visible.forEach { it.cancelAndJoin() }
            gate.complete(Unit)
            assertEquals(2, calls.get())
            assertEquals(2, peak.get())
        }

    @Test
    fun one_reader_leaving_does_not_abort_another_or_send_twice() =
        fixture { scope ->
            val start = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val calls = AtomicInteger()
            val repo =
                CardDescriptionRepositoryImpl(scope, MutableStateFlow(zh), MemoryStore(), { _, _ ->
                    calls.incrementAndGet()
                    start.complete(Unit)
                    finish.await()
                    "译文"
                }, 0)
            repo.options.first { it == zh }
            coroutineScope {
                val a = async { repo.translate(source, zh) }
                start.await()
                val b = async { repo.translate(source, zh) }
                yield()
                a.cancelAndJoin()
                finish.complete(Unit)
                assertEquals("译文", b.await())
            }
            assertEquals(1, calls.get())
        }

    @Test
    fun failure_is_raw_and_not_cached_and_backoff_protects_provider() =
        fixture { scope ->
            val count = AtomicInteger()
            val disk = MemoryStore()
            val repo =
                CardDescriptionRepositoryImpl(scope, MutableStateFlow(zh), disk, { _, _ ->
                    count.incrementAndGet()
                    error("offline")
                }, 0)
            repo.options.first { it == zh }
            assertEquals(source, repo.translate(source, zh))
            assertEquals("Different", repo.translate("Different", zh))
            assertEquals(1, count.get())
            assertTrue(disk.rows.isEmpty())
            assertNull(repo.cached(source, zh))
        }

    @Test
    fun hanging_service_frees_the_slot_and_does_not_poison_another_provider() =
        fixture { scope ->
            val config = MutableStateFlow<Options?>(zh)
            val disk = MemoryStore()
            val repo =
                CardDescriptionRepositoryImpl(
                    scope,
                    config,
                    disk,
                    { _, options -> if (options == zh) awaitCancellation() else "译文" },
                    settleMillis = 0,
                    requestTimeoutMillis = 50,
                )
            repo.options.first { it == zh }
            assertEquals(source, repo.translate(source, zh))
            assertTrue(disk.rows.isEmpty())
            val other = zh.copy(provider = TranslationProvider.DEEPL)
            config.value = other
            repo.options.first { it == other }
            assertEquals("译文", repo.translate(source, other))
        }

    @Test
    fun disabling_during_request_never_applies_a_late_translation() =
        fixture { scope ->
            val config = MutableStateFlow<Options?>(zh)
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val repo =
                CardDescriptionRepositoryImpl(scope, config, MemoryStore(), { _, _ ->
                    started.complete(Unit)
                    finish.await()
                    "旧语言"
                }, 0)
            repo.options.first { it == zh }
            val pending = scope.async { repo.translate(source, zh) }
            started.await()
            config.value = null
            repo.options.first { it == null }
            finish.complete(Unit)
            assertEquals(source, pending.await())
            assertNull(repo.cached(source, zh))
        }

    @Test
    fun warm_memory_has_a_fixed_capacity_and_failures_on_disk_are_nonfatal() =
        fixture { scope ->
            val damaged =
                object : CardDescriptionStore {
                    override suspend fun read(key: String): String? = error("bad row")

                    override suspend fun write(
                        key: String,
                        value: String,
                    ) = error("disk full")
                }
            val repo = CardDescriptionRepositoryImpl(scope, MutableStateFlow(zh), damaged, { text, _ -> "译$text" }, 0)
            repo.options.first { it == zh }
            repeat(210) { index -> assertEquals("译Card $index", repo.translate("Card $index", zh)) }
            assertNull(repo.cached("Card 0", zh))
            assertEquals("译Card 209", repo.cached("Card 209", zh))
        }

    @Test
    fun blank_and_matching_text_are_not_submitted() =
        fixture { scope ->
            val repo = CardDescriptionRepositoryImpl(scope, MutableStateFlow(zh), MemoryStore(), { _, _ -> error("unexpected") }, 0)
            repo.options.first { it == zh }
            assertEquals(" ", repo.translate(" ", zh))
            val text = "支持 Android 和 GitHub 的开源应用"
            assertEquals(text, repo.translate(text, zh))
            assertEquals(text, repo.cached(text, zh))
            assertFalse(alreadyInDescriptionLanguage("日本語の開発ツール", "zh-CN"))
            assertFalse(alreadyInDescriptionLanguage("開源應用軟體", "zh-CN"))
            assertFalse(alreadyInDescriptionLanguage("open source app", "es"))
            assertFalse(alreadyInDescriptionLanguage("An Android utility for exporting 项目 to a text file", "zh-CN"))
            assertEquals("zh-CN", descriptionTarget(null, null, "zh"))
            assertEquals("zh-TW", descriptionTarget(null, "zh-Hant-HK", "en-US"))
            assertEquals("fr", descriptionTarget("fr-FR", "zh", "en"))
        }
}
