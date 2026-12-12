package kia.app

import android.app.Application
import android.content.Context
import kia.app.diagnostics.CrashReports

/** Ставит ловушку вылетов раньше экранов, служб и провайдеров. Больше здесь ничего быть не должно. */
class KiaApplication : Application() {
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        CrashReports.install(this)
    }
}
