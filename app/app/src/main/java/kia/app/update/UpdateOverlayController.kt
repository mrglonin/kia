package kia.app.update

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inspector.WindowInspector
import android.widget.LinearLayout
import android.widget.TextView
import kia.app.R
import kia.app.core.StateStore
import kia.app.core.settings.AppSettings
import kia.app.navigation.domain.NavigationFeature
import kia.app.protocol.adapter.AdapterGateway
import kia.app.tpms.TpmsWarningOverlayController
import kia.app.ui.KiaTextRole
import kia.app.ui.KiaTypography
import kotlin.math.roundToInt

/** A passive application overlay. Never requests focus, intercepts taps, or starts an activity. */
internal object UpdateOverlayController {
    private const val TYPE = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    private const val CHANNEL = "kia_updates"
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var foreground = false
    private var external = false
    private var view: View? = null
    private var manager: WindowManager? = null
    private var receiver: BroadcastReceiver? = null
    private var owner: Context? = null
    private var since = 0L
    private var updateToken: String? = null
    private var lastDialogToken = ""
    private var lastDialogAt = -1L

    private fun ui(block: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block) }
    fun setForeground(context: Context, visible: Boolean) = ui {
        foreground = visible
        if (visible) { external = false; remove() }
    }
    fun suppressForSystemTransition(context: Context) = ui { external = true; remove() }
    fun dismiss(context: Context) = ui { remove() }
    fun cancelUpdate(context: Context) = ui { if (updateToken != null) remove() }

    fun offerDialog(context: Context, label: String, token: String) = ui {
        val ctx = context.applicationContext
        val now = SystemClock.elapsedRealtime()
        if (token.isNotBlank() && !(lastDialogToken == token && lastDialogAt >= 0 && now-lastDialogAt < 60_000L) &&
            display(ctx, UpdateOverlayPolicy.title(label), "Продолжите в приложении Kia", null)) {
            lastDialogToken = token.take(128); lastDialogAt=now
        }
    }

    fun showWhenEligible(context: Context, token: String) = ui {
        val app = context.applicationContext
        if (token.isNotEmpty() && currentToken(app) == token)
            display(app, "Доступно обновление", "Подробности в уведомлениях Kia", token)
    }

    private fun currentToken(app: Context): String? {
        val s = StateStore.updates()
        val includeNav = AppSettings.navSourceMode(app) != AppSettings.NAV_SOURCE_MVITE
        if (s.appChecking || s.navigatorInstalling || s.appDownloading || s.navigatorDownloading ||
            (includeNav && s.navigatorChecking) || (!s.appAvailable && !(includeNav && s.navigatorAvailable))) return null
        return UpdateNotificationController.visibleToken(app, s).takeIf { it.isNotEmpty() }
    }
    private fun permitted(ctx: Context): Boolean = try {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val notif = nm != null && nm.areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            nm.getNotificationChannel(CHANNEL)?.importance?.let { it != NotificationManager.IMPORTANCE_NONE } == true
        val state = StateStore.updates()
        val power = ctx.getSystemService(PowerManager::class.java)
        val key = ctx.getSystemService(KeyguardManager::class.java)
        // Android combines obscuring opacity for overlapping windows from the same app.
        // WindowInspector only exposes views attached to this process.
        val anotherOverlay = WindowInspector.getGlobalWindowViews().any { root ->
            root !== view && root.isShown && (root.layoutParams as? WindowManager.LayoutParams)?.type == TYPE
        }
        val warnings = anotherOverlay || StateStore.rcta().active() || StateStore.call().active ||
            TpmsWarningOverlayController.get(ctx).isShowing() || state.firmwareFlashing || state.exclusiveUsbMode || state.navigatorInstalling
        UpdateOverlayPolicy.allows(UpdateOverlayPolicy.Conditions(
            AppSettings.updateOverlayEnabled(ctx),Settings.canDrawOverlays(ctx),notif,
            power?.isInteractive == true,key != null && !key.isKeyguardLocked && !key.isDeviceLocked,foreground,external,
            StateStore.navigation().active,warnings,AdapterGateway.get(ctx).usbReady(),
            NavigationFeature.get(ctx).freshMotionState(0)))
    } catch (_: RuntimeException) { false }

    private val guard = object : Runnable {
        override fun run() {
            val app = owner ?: return
            if (!UpdateOverlayPolicy.active(SystemClock.elapsedRealtime(), since) || !permitted(app) ||
                (updateToken != null && currentToken(app) != updateToken)) remove()
            else main.postDelayed(this, 250L)
        }
    }
    private fun display(app: Context, title: String, body: String, token: String?): Boolean {
        if (view != null || !permitted(app)) return false
        return try {
            val display=app.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY) ?: return false
            val dc=app.createDisplayContext(display)
            val wc=if (Build.VERSION.SDK_INT >= 30) dc.createWindowContext(TYPE,null) else dc
            val wm=wc.getSystemService(WindowManager::class.java) ?: return false
            val den=wc.resources.displayMetrics.density
            fun dp(n:Int)=(den*n).roundToInt().coerceAtLeast(1)
            val card=LinearLayout(wc).apply {
                orientation=LinearLayout.VERTICAL;isClickable=false;isFocusable=false
                setPadding(dp(14),dp(8),dp(14),dp(9))
                background=GradientDrawable().apply { setColor(wc.getColor(R.color.kia_popup_surface));cornerRadius=dp(12).toFloat()
                    setStroke(dp(1),wc.getColor(R.color.kia_popup_line)) }
            }
            fun row(text:String, role:KiaTextRole, color:Int)=TextView(wc).apply {
                setText(text);setTextColor(color);maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
                KiaTypography.apply(this,role,true)
            }
            card.addView(row(title,KiaTextRole.CARD,wc.getColor(R.color.kia_popup_ink)));card.addView(row(body,KiaTextRole.BADGE,wc.getColor(R.color.kia_popup_muted)))
            val flags=WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            val lp=WindowManager.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                TYPE,flags,PixelFormat.TRANSLUCENT).apply {
                    gravity=Gravity.TOP or Gravity.END;x=dp(12);y=dp(10);alpha=.78f
                    if(Build.VERSION.SDK_INT>=31) {
                        // Keep touches through the window deliverable under Android's overlay opacity rule.
                        val maxOpacity=wc.getSystemService(android.hardware.input.InputManager::class.java)
                            ?.maximumObscuringOpacityForTouch ?: 0f
                        alpha=kotlin.math.min(alpha,maxOpacity)
                    }
                    setTitle("Kia reminder")
                }
            if (lp.alpha <= 0f) return false
            wm.addView(card,lp);view=card;manager=wm;owner=app;since=SystemClock.elapsedRealtime();updateToken=token
            val r=object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) { if(intent?.action==Intent.ACTION_SCREEN_OFF) remove() }
            }
            if(Build.VERSION.SDK_INT>=33) app.registerReceiver(r,IntentFilter(Intent.ACTION_SCREEN_OFF),Context.RECEIVER_NOT_EXPORTED)
            else app.registerReceiver(r,IntentFilter(Intent.ACTION_SCREEN_OFF))
            receiver=r;main.postDelayed(guard,250L);true
        } catch (_:RuntimeException) { remove(); false }
    }
    private fun remove() {
        main.removeCallbacks(guard)
        receiver?.let { try{owner?.unregisterReceiver(it)}catch (_:RuntimeException){} };receiver=null
        view?.let { try{manager?.removeViewImmediate(it)}catch (_:RuntimeException){} }
        view=null; manager=null; owner=null; updateToken=null
    }
}
