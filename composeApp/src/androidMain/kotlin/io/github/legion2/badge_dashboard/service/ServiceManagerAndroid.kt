package io.github.legion2.badge_dashboard.service

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import kotlinx.coroutines.flow.MutableStateFlow
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

class ServiceManagerAndroid: Service, KoinComponent {
    private val conntext: Context by inject()

    private val service = MutableStateFlow<ForegroundService?>(null)
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(className: ComponentName, serviceBinder: IBinder) {
            val binder = serviceBinder as ForegroundService.ServiceBinder
            service.value = binder.getService()
        }

        override fun onServiceDisconnected(arg0: ComponentName) {
            service.value = null
        }
    }

    override fun startService() {
        val intent = Intent(conntext, ForegroundService::class.java)
        conntext.startForegroundService(intent)
            ?: throw IllegalStateException("Could not start service")
        val isBound = conntext.bindService(
            intent, connection, Context.BIND_AUTO_CREATE
        )
        if (!isBound) {
            throw IllegalStateException("Could not bind service")
        }
    }
}