package zed.rainxch.details.data.translation

import kotlinx.serialization.json.Json
import zed.rainxch.core.data.local.db.dao.CacheDao
import zed.rainxch.core.data.local.db.entities.CacheEntryEntity
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

internal class RoomCardDescriptionStore(
    private val dao: CacheDao,
) : CardDescriptionStore {
    override suspend fun read(key: String): String? =
        dao.getValid(key, Clock.System.now().toEpochMilliseconds())?.let { Json.decodeFromString<String>(it.jsonData) }

    override suspend fun write(
        key: String,
        value: String,
    ) {
        val now = Clock.System.now().toEpochMilliseconds()
        dao.put(CacheEntryEntity(key, Json.encodeToString(value), now, now + 14.days.inWholeMilliseconds))
    }
}
