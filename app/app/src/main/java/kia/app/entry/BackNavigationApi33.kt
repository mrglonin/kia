package kia.app.entry

import android.annotation.TargetApi
import android.app.Activity
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

/** Isolate API 33 framework classes so that MainActivity can be loaded on Android 10–12. */
@TargetApi(33)
internal object BackNavigationApi33 {
    fun register(activity: Activity, onBack: Runnable): Runnable {
        val dispatcher = activity.onBackInvokedDispatcher
        val callback = OnBackInvokedCallback { onBack.run() }
        dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        return Runnable { dispatcher.unregisterOnBackInvokedCallback(callback) }
    }
}
