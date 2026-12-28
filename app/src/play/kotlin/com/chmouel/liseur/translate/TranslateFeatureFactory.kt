package com.chmouel.liseur.translate

import android.content.Context
import com.chmouel.liseur.AppContainer
import com.chmouel.liseur.myenmt.EnMtTranslationService
import com.chmouel.liseur.mymoxhimt.MoxhiTranslationService
import com.chmouel.liseur.myqt.QtTranslationService

/**
 * The Play build translates with the phone's own translator, Google's
 * ML Kit on the phone, Gemini on the reader's key, or a listed server.
 * The phone's is the default; the others are chosen explicitly.
 */
object TranslateFeatureFactory {
    fun create(context: Context, container: AppContainer): TranslateFeature = ServiceTranslate(
        settings = container.appSettings,
        database = container.database,
        connections = container.serverConnections,
        accounts = container.serviceAccounts,
        saved = lazy { container.savedTranslations },
        accountClears = container.accountTranslationClears,
        requestFullSync = container::requestFullSync,
        offersSetup = true,
        beginPassage = { container.usageReporting.passageReporter() },
        services = listOf(
            DeviceTranslationService(context.applicationContext),
            // Fork hook (MY_CHANGES.md): on-device MoxhiMT, QT Translator & OPUS-MT (zh/vi→en).
            MoxhiTranslationService(context.applicationContext, savedTranslations = lazy { container.savedTranslations }),
            QtTranslationService(context.applicationContext),
            EnMtTranslationService(context.applicationContext),
            MlKitTranslationService(context.applicationContext),
            GeminiTranslationService(container.serviceAccounts.gemini, container.appSettings),
            ServerTranslationService(container.serverConnections, container.appSettings),
        ),
    )
}
