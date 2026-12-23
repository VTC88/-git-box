package zed.rainxch.core.presentation.components.cards

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.flow
import zed.rainxch.core.presentation.locals.LocalCardDescriptions

@Composable
internal fun translatedCardDescription(
    source: String,
    publicDescription: Boolean,
): String {
    val repository = LocalCardDescriptions.current
    if (!publicDescription || source.isBlank() || repository == null) return source

    // Restart the holder as well as the coroutine: a recycled item must never paint its predecessor's text.
    return key(repository, source) {
        val options by repository.options.collectAsStateWithLifecycle()
        val current = options ?: return@key source
        key(current) {
            val result =
                remember(repository, source, current) {
                    flow { emit(repository.translate(source, current)) }
                }
            val text by result.collectAsStateWithLifecycle(
                initialValue = repository.cached(source, current) ?: source,
            )
            text
        }
    }
}
