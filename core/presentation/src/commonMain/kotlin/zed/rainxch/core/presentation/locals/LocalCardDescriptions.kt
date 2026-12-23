package zed.rainxch.core.presentation.locals

import androidx.compose.runtime.staticCompositionLocalOf
import zed.rainxch.core.domain.repository.CardDescriptionRepository

val LocalCardDescriptions = staticCompositionLocalOf<CardDescriptionRepository?> { null }
