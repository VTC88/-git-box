package zed.rainxch.details.data.translation

internal interface CardDescriptionStore {
    suspend fun read(key: String): String?

    suspend fun write(
        key: String,
        value: String,
    )
}
