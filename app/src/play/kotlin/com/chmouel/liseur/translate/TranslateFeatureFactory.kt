package com.chmouel.liseur.translate

import android.content.Context
import com.chmouel.liseur.AppContainer
import com.chmouel.liseur.mymoxhimt.MoxhiTranslationService
import com.chmouel.liseur.myhyllm.HyTranslationService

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
            // Fork hook (MY_CHANGES.md): on-device MoxhiMT Chinese→Vietnamese.
            MoxhiTranslationService(context.applicationContext),
            // Fork hook (MY_CHANGES.md): on-device Hy-MT3, many language pairs.
            HyTranslationService(context.applicationContext),
            MlKitTranslationService(context.applicationContext),
            GeminiTranslationService(container.serviceAccounts.gemini, container.appSettings),
            ServerTranslationService(container.serverConnections, container.appSettings),
        ),
    )
}
