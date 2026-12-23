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

    // Resolve disabled/loading settings before entering the inline Compose key group.
    val options = repository.options.collectAsStateWithLifecycle().value ?: return source
    // Restart both the holder and its coroutine when a recycled card or its language/service changes.
    return key(repository, source, options) {
        val result =
            remember(repository, source, options) {
                flow { emit(repository.translate(source, options)) }
            }
        val text by result.collectAsStateWithLifecycle(
            initialValue = repository.cached(source, options) ?: source,
        )
        text
    }
}
