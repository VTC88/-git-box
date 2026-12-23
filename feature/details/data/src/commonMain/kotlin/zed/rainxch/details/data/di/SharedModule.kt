package zed.rainxch.details.data.di

import org.koin.dsl.module
import zed.rainxch.core.domain.repository.CardDescriptionRepository
import zed.rainxch.details.data.repository.CardDescriptionRepositoryImpl
import zed.rainxch.details.data.repository.DetailsRepositoryImpl
import zed.rainxch.details.data.repository.TranslationRepositoryImpl
import zed.rainxch.details.data.system.AttestationVerifierImpl
import zed.rainxch.details.data.system.InstallationManagerImpl
import zed.rainxch.details.data.translation.RoomCardDescriptionStore
import zed.rainxch.details.data.translation.cardTranslationOptions
import zed.rainxch.details.domain.repository.DetailsRepository
import zed.rainxch.details.domain.repository.TranslationRepository
import zed.rainxch.details.domain.system.AttestationVerifier
import zed.rainxch.details.domain.system.InstallationManager

val detailsModule =
    module {
        single<DetailsRepository> {
            DetailsRepositoryImpl(
                logger = get(),
                clientProvider = get(),
                backendApiClient = get(),
                localizationManager = get(),
                cacheManager = get(),
                forgejoClientRegistry = get(),
                tokenStore = get(),
            )
        }

        single {
            TranslationRepositoryImpl(
                localizationManager = get(),
                clientProvider = get(),
                tweaksRepository = get(),
            )
        }

        single<TranslationRepository> { get<TranslationRepositoryImpl>() }

        single<CardDescriptionRepository> {
            val translations = get<TranslationRepositoryImpl>()
            CardDescriptionRepositoryImpl(
                scope = get(),
                optionsFlow = cardTranslationOptions(get(), get()),
                store = RoomCardDescriptionStore(get()),
                request = { source, options ->
                    translations
                        .translateWithProvider(
                            text = source,
                            targetLanguage = options.target,
                            sourceLanguage = "auto",
                            provider = options.provider,
                            endpoint = options.libreEndpoint,
                            protectTerms = true,
                        ).translatedText
                },
            )
        }

        single<AttestationVerifier> {
            AttestationVerifierImpl(
                detailsRepository = get(),
                logger = get(),
            )
        }

        single<InstallationManager> {
            InstallationManagerImpl(
                installer = get(),
                installedAppsRepository = get(),
                favouritesRepository = get(),
                tweaksRepository = get(),
                packageMonitor = get(),
                logger = get(),
            )
        }
    }
