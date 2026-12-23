package zed.rainxch.details.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import zed.rainxch.core.domain.repository.CardDescriptionRepository
import zed.rainxch.core.domain.repository.CardDescriptionRepository.Options
import zed.rainxch.details.data.translation.CardDescriptionStore
import zed.rainxch.details.data.translation.alreadyInDescriptionLanguage
import zed.rainxch.details.data.translation.diskKey
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal class CardDescriptionRepositoryImpl(
    private val scope: CoroutineScope,
    optionsFlow: Flow<Options?>,
    private val store: CardDescriptionStore,
    private val request: suspend (String, Options) -> String,
    private val settleMillis: Long = 160,
    private val requestTimeoutMillis: Long = 12_000,
) : CardDescriptionRepository {
    override val options = optionsFlow.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, null)

    private data class Key(
        val text: String,
        val options: Options,
    )

    private class Lease(
        val result: Deferred<String>,
        var readers: Int = 1,
    )

    private data class Cooldown(
        val options: Options,
        val until: TimeMark,
    )

    private val guard = Mutex()
    private val leases = mutableMapOf<Key, Lease>()
    private val slots = Semaphore(2)
    private val hot = MutableStateFlow<Map<Key, String>>(emptyMap())
    private val cooldown = MutableStateFlow<Cooldown?>(null)

    override fun cached(
        text: String,
        options: Options,
    ): String? = hot.value[Key(text, options)]

    override suspend fun translate(
        text: String,
        options: Options,
    ): String {
        if (text.isBlank() || text.length > MAX_SOURCE_CHARS || options.target.isBlank()) return text
        val key = Key(text, options)
        hot.value[key]?.let { return it }
        val lease =
            guard.withLock {
                leases[key]?.also { it.readers++ } ?: Lease(scope.async { load(key) }).also { leases[key] = it }
            }
        try {
            return lease.result.await()
        } finally {
            withContext(NonCancellable) {
                guard.withLock {
                    // One card leaving must not cancel another reader of the same request.
                    if (--lease.readers == 0) {
                        leases.remove(key)
                        lease.result.cancel()
                    }
                }
            }
        }
    }

    private suspend fun load(key: Key): String {
        hot.value[key]?.let { return it }
        val (source, config) = key
        if (alreadyInDescriptionLanguage(source, config.target)) return remember(key, source)
        val diskKey = config.diskKey(source)
        diskKey?.let { id ->
            val saved = cacheOrNull { store.read(id) }
            if (!saved.isNullOrBlank()) return remember(key, saved)
        }
        // Lazy lists compose only the viewport and a small prefetch window. A fling should cost no network.
        delay(settleMillis)
        return slots.withPermit {
            if (this.options.value != config) return@withPermit source
            val block = cooldown.value
            if (block?.options == config && block.until.hasNotPassedNow()) return@withPermit source
            val translated =
                try {
                    val value = withTimeoutOrNull(requestTimeoutMillis) { request(source, config) }
                    if (value == null) {
                        cooldown.value = Cooldown(config, TimeSource.Monotonic.markNow() + 15.seconds)
                        return@withPermit source
                    }
                    value.takeIf { it.isNotBlank() } ?: return@withPermit source
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    cooldown.value = Cooldown(config, TimeSource.Monotonic.markNow() + 15.seconds)
                    return@withPermit source
                }
            if (this.options.value != config) return@withPermit source
            if (diskKey != null) cacheOrNull { store.write(diskKey, translated) }
            remember(key, translated)
        }
    }

    private fun remember(
        key: Key,
        text: String,
    ): String {
        hot.update { old ->
            (if (old.size >= MAX_HOT && key !in old) old - old.keys.first() else old) + (key to text)
        }
        return text
    }

    private suspend fun <T> cacheOrNull(block: suspend () -> T): T? =
        try {
            block()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // A disposable cache is optional even when storage is temporarily unavailable.
            null
        }

    private companion object {
        const val MAX_HOT = 192
        const val MAX_SOURCE_CHARS = 4096
    }
}
