package io.github.legion2.badge_dashboard.data

import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSUserDefaults

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.*
import platform.Foundation.*

class NSUserDefaultsPersistentConfig(coroutineScope: CoroutineScope) : PersistentConfig {
    private val nsUserDefaults = NSUserDefaults.standardUserDefaults()
    private val lastChangedAt = NSNotificationCenter.defaultCenter.observerAsFlow(
        name = NSUserDefaultsDidChangeNotification,
        objectRef = nsUserDefaults,
    ).stateIn(coroutineScope, SharingStarted.WhileSubscribed(), null)

    override suspend fun setConfig(key: String, value: String) {
        nsUserDefaults.setObject(value, key)
    }

    override fun getConfig(key: String): String? {
        return nsUserDefaults.stringForKey(key)
    }

    override fun getConfigAsFlow(key: String): Flow<String?> {
        return lastChangedAt.map { getConfig(key) }.conflate().distinctUntilChanged()
    }

    override suspend fun unsetConfig(key: String) {
        nsUserDefaults.removeObjectForKey(key)
    }

    override suspend fun reset() {
        // inspired by https://github.com/russhwolf/multiplatform-settings/blob/95bcdca9fc549e3f348a3481a1d705eef240a0f8/multiplatform-settings/src/appleMain/kotlin/com/russhwolf/settings/AppleSettings.kt#L95
        for (key in nsUserDefaults.dictionaryRepresentation().keys) {
            nsUserDefaults.removeObjectForKey(key as String)
        }
    }
}
