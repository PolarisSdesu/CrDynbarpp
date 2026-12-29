package com.polariss.crdynbarpp

import android.app.Application
import android.content.SharedPreferences
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.concurrent.CopyOnWriteArrayList

class DynbarApp : Application(), XposedServiceHelper.OnServiceListener {

    @Volatile
    var xposedService: XposedService? = null
        private set

    private val listeners = CopyOnWriteArrayList<(XposedService?) -> Unit>()

    override fun onCreate() {
        super.onCreate()
        instance = this
        XposedServiceHelper.registerListener(this)
    }

    override fun onServiceBind(service: XposedService) {
        xposedService = service
        listeners.forEach { it(service) }
    }

    override fun onServiceDied(service: XposedService) {
        if (xposedService == service) {
            xposedService = null
            listeners.forEach { it(null) }
        }
    }

    fun addServiceListener(listener: (XposedService?) -> Unit) {
        listeners.add(listener)
        listener(xposedService)
    }

    fun removeServiceListener(listener: (XposedService?) -> Unit) {
        listeners.remove(listener)
    }

    data class Settings(
        val prefs: SharedPreferences,
        val config: DynbarConfig,
        val remote: Boolean,
    )

    fun readSettings(): Settings {
        val remote = runCatching {
            xposedService?.getRemotePreferences(Prefs.GROUP_NAME)?.let {
                Settings(it, Prefs.load(it), remote = true)
            }
        }.getOrNull()
        if (remote != null) return remote

        val local = getSharedPreferences(Prefs.GROUP_NAME, MODE_PRIVATE)
        return Settings(local, Prefs.load(local), remote = false)
    }

    companion object {
        lateinit var instance: DynbarApp
            private set
    }
}
