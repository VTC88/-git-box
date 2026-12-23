package zed.rainxch.core.domain.repository

import kotlinx.coroutines.flow.StateFlow
import zed.rainxch.core.domain.model.settings.TranslationProvider

interface CardDescriptionRepository {
    data class Options(
        val target: String,
        val provider: TranslationProvider,
        val libreEndpoint: String = "",
    )

    val options: StateFlow<Options?>

    fun cached(
        text: String,
        options: Options,
    ): String?

    suspend fun translate(
        text: String,
        options: Options,
    ): String
}
