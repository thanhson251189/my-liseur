package com.chmouel.liseur.translate

import android.content.Context
import com.chmouel.liseur.AppContainer
import com.chmouel.liseur.mymoxhimt.MoxhiTranslationService

/**
 * The F-Droid build translates with the phone's own translator, which
 * sends nothing, or a server of the reader's choice, such as one they
 * host themselves.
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
        beginPassage = { container.usageReporting.passageReporter() },
        services = listOf(
            DeviceTranslationService(context.applicationContext),
            // Fork hook (MY_CHANGES.md): on-device MoxhiMT Chinese→Vietnamese; the saved
            // sentence cache so switching model set can clear it.
            MoxhiTranslationService(context.applicationContext, savedTranslations = lazy { container.savedTranslations }),
            ServerTranslationService(container.serverConnections, container.appSettings),
        ),
    )
}
