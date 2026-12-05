package com.omegas.prohub.obd

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.omegas.prohub.service.TelemetryForegroundService

/** Liga o serviço de telemetria sem abrir a tela: depois de instalar, no boot ou por `am broadcast -a com.omegas.lab.START`. */
class AutoStart : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching { context.startForegroundService(Intent(context, TelemetryForegroundService::class.java)) }
    }
}
