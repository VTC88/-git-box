package zed.rainxch.details.data.translation

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import zed.rainxch.core.data.services.LocalizationManager
import zed.rainxch.core.domain.model.settings.TranslationProvider
import zed.rainxch.core.domain.repository.CardDescriptionRepository.Options
import zed.rainxch.core.domain.repository.TweaksRepository

internal fun cardTranslationOptions(
    tweaks: TweaksRepository,
    locale: LocalizationManager,
): Flow<Options?> =
    combine(
        tweaks.getAutoTranslateDescriptions(),
        tweaks.getAutoTranslateTargetLang(),
        tweaks.getAppLanguage(),
        tweaks.getTranslationProvider(),
        tweaks.getLibreTranslateBaseUrl(),
    ) { enabled, target, app, provider, endpoint ->
        if (!enabled) {
            null
        } else {
            Options(
                target = descriptionTarget(target, app, locale.getCurrentLanguageCode()),
                provider = provider,
                libreEndpoint = if (provider == TranslationProvider.LIBRE_TRANSLATE) endpoint.trim() else "",
            )
        }
    }
