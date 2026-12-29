package com.liskovsoft.youtubeapi.app.potokennp2.misc

import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.Keep
import androidx.annotation.MainThread
import androidx.annotation.RequiresApi
import com.liskovsoft.sharedutils.mylogger.Log
import com.liskovsoft.youtubeapi.app.potokennp2.core.IN_BACKGROUND
import com.liskovsoft.youtubeapi.app.potokennp2.core.PoTokenException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val TAG = "WebViewUtil"

private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

internal const val potLibPrefix = "potokennp2/"

/**
 * The last WebView asked for wasn't made, the app being in the background (see checkNotInBackground): nothing was tried, and it can be
 * at once with the app in front again
 */
@Volatile
internal var isRefusedInBackground = false
    private set

/**
 * The app has nothing in front and no foreground service (e.g. a playback in the background): a WebView isn't made then. Chromium's
 * init on the main thread hung there till the system called a background ANR: electriceel 2KRA5BFN #1, TvPoTokenWebView4's WebView
 * made 3 s after the browse screen stopped. The poToken is made when a fetch asks for it with the app in front again.
 */
internal fun checkNotInBackground() {
    val importance = getBackgroundImportance()
    isRefusedInBackground = importance != null

    if (importance != null) {
        throw PoTokenException("$IN_BACKGROUND (importance $importance): no WebView made")
    }
}

/**
 * No WebView would be made now (see checkNotInBackground): what isn't waited for isn't begun
 */
internal fun isInBackground(): Boolean = getBackgroundImportance() != null

/**
 * The process' importance while it's in the background, null while it isn't, or when that isn't known (made as before then)
 */
private fun getBackgroundImportance(): Int? {
    val info = ActivityManager.RunningAppProcessInfo()

    try {
        ActivityManager.getMyMemoryState(info)
    } catch (e: RuntimeException) {
        return null
    }

    return info.importance.takeIf { it >= ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE }
}

/**
 * A low-RAM device (see ActivityManager#isLowRamDevice) whose process was last told memory is critical while it runs in front
 * (RUNNING_CRITICAL, before UI_HIDDEN): Chromium's first init on the main thread may wait on the disk for many seconds then.
 * electriceel PHWFHRH5 #1: a 907 MB TV's first launch ANR'd 47 s in, its main thread in WebViewChromium.init (state D) for the warm-up's
 * poToken, the trim level 15 given 44 s before; the next run's warm-up made it in 5.5-6.1 s. False when not known.
 */
internal fun isLowRamUnderPressure(context: Context?): Boolean {
    if (context == null) {
        return false
    }

    val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
    val info = ActivityManager.RunningAppProcessInfo()

    try {
        if (!manager.isLowRamDevice) {
            return false
        }

        ActivityManager.getMyMemoryState(info)
    } catch (e: RuntimeException) {
        return false
    }

    return info.lastTrimLevel >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
            && info.lastTrimLevel < ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
}

internal fun hasThermalServiceBug(context: Context): Boolean {
    // Only Android 10 has the issue
    if (Build.VERSION.SDK_INT != 29)
        return false

    val powerService = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false

    return !ThermalServiceApi29.isAvailable(powerService)
}

/**
 * Isolates every access to [PowerManager.OnThermalStatusChangedListener] (API 29+).
 *
 * Why this class exists: Kotlin compiles the listener lambda into its own synthetic
 * class that implements [PowerManager.OnThermalStatusChangedListener]. When that
 * lambda sits directly inside WebViewUtil.kt, ART resolves the synthetic class while
 * executing hasThermalServiceBug() - before the SDK_INT guard can return - and throws
 * NoClassDefFoundError on every device below API 29 (observed on Fire OS 6 / Android
 * 7.1). NoClassDefFoundError is an Error, not an Exception, so none of the callers
 * catch it and the whole poToken generation aborts. Without a poToken the player
 * request returns null for every client, which surfaces as an endless
 * "Can't get video info" retry loop.
 *
 * Keeping the API usage in a separate class means it is only loaded when the code is
 * actually called, i.e. on Android 10 only.
 */
@Keep
@RequiresApi(29)
private object ThermalServiceApi29 {
    fun isAvailable(powerService: PowerManager): Boolean {
        val listener = PowerManager.OnThermalStatusChangedListener {
            // NOP
        }

        return try {
            powerService.addThermalStatusListener(listener)
            powerService.removeThermalStatusListener(listener)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Thermal service check failed", e)
            false
        }
    }
}

/**
 * NOTE: You will need to declare the android.permission.USB permission in your AndroidManifest.xml
 *
 * Trying to fix: NullPointerException: 'int android.hardware.usb.UsbDevice.getInterfaceCount()' on a null object reference
 */
internal fun hasUsbServiceBug(context: Context): Boolean {
    // Only Android 12 and up has the issue
    if (Build.VERSION.SDK_INT != 31)
        return false

    val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return false

    val deviceList = manager.getDeviceList()
    if (deviceList == null || deviceList.isEmpty()) {
        return false
    }

    for (device in deviceList.values) {
        if (device == null) {
            Log.e(TAG, "Found a null USB device in the system's device list")
            return true
        }

        try {
            val interfaceCount = device.interfaceCount
            Log.d(TAG, "Device: " + device.deviceName + ", Interface Count: " + interfaceCount)

            // You could add more checks here, e.g., for specific interfaces
            // or other properties that might be null.
        } catch (e: Exception) {
            return true
        }
    }

    return false
}

/**
 * API 19+: executes JS and returns result via callback.
 *
 * API < 19: executes JS without result (callback ignored).
 */
internal fun WebView.evaluateJavascriptLegacy(script: String, resultCallback: ValueCallback<String>?) {
    if (Build.VERSION.SDK_INT >= 19) {
        evaluateJavascript(script, resultCallback)
    } else {
        // NOTE: callbacks not supported. Use jsInterface instead
        loadUrl("javascript:(function() { $script })();")
    }
}

/**
 * Tells [onGone] when this WebView's renderer dies, crashed or killed (e.g. for memory), and keeps the app alive. Unhandled, Chromium
 * takes the app down with it ("Render process's crash wasn't handled by all associated webviews, triggering application crash"): a
 * native crash, which no crash handler sees. On a Fire TV Stick 4K, a crash of the BotGuard WebView's renderer closed upstream's app
 * to the launcher within 2 s (2026-11-19, yuliskov/SmartTube#6506). [onGone] runs on the main thread, and the WebView can only be
 * destroyed after it (see destroyBotGuard). Android 7 has no such callback.
 */
internal fun WebView.onRendererGone(onGone: (didCrash: Boolean) -> Unit) {
    if (Build.VERSION.SDK_INT >= 26) {
        webViewClient = RendererGoneClient(onGone)
    }
}

@RequiresApi(26)
private class RendererGoneClient(private val onGone: (didCrash: Boolean) -> Unit) : WebViewClient() {
    // Nullable: a null from the platform would throw here, and the app would die with the renderer after all
    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
        onGone(detail?.didCrash() ?: true)

        return true
    }
}

/**
 * Releases a generator's WebView. One whose renderer is gone is only destroyed: a load would start another renderer for it.
 */
@MainThread
internal fun WebView.destroyBotGuard(isRendererGone: Boolean) {
    if (!isRendererGone) {
        clearHistory()
        // clears RAM cache and disk cache (globally for all WebViews)
        clearCache(true)

        // ensures that the WebView isn't doing anything when destroying it
        loadUrl("about:blank")

        onPause()
        removeAllViews()
    }

    destroy()
}

/**
 * Runs [runnable] on the main thread. If already on the main thread, it runs immediately
 * and synchronously; otherwise it is posted via `Handler(Looper.getMainLooper()).post()`.
 *
 * @throws PoTokenException if the `post` fails.
 */
internal fun runOnMainThread(
    runnable: Runnable
) {
    if (Looper.myLooper() == Looper.getMainLooper()) {
        runnable.run()
        return
    }
    if (!mainHandler.post(runnable)) {
        throw PoTokenException("Could not run on main thread")
    }
}

/**
 * Runs [runnable] on the main thread once it has nothing else queued (an idle handler, see MessageQueue#addIdleHandler): after the
 * input, layout and drawing waiting there. For work nobody waits for (e.g. a warm-up's WebView, see TvPoTokenWebView4): made in the
 * middle of the browse screen's start, its Chromium init held the input past the ANR limit (electriceel PHWFHRH5 #1).
 *
 * @throws PoTokenException if the `post` fails.
 */
internal fun runOnMainThreadWhenIdle(runnable: Runnable) {
    // Added from the main thread: MessageQueue#addIdleHandler of another thread's looper is API 23's
    runOnMainThread {
        Looper.myQueue().addIdleHandler {
            runnable.run()
            false
        }
    }
}

/**
 * Runs [block] on the main thread and waits up to [waitSec] seconds for it to complete.
 *
 * Exceptions thrown by [block] are logged and swallowed, not propagated. A block that
 * throws still counts as completed.
 *
 * @return `true` if [block] finished within [waitSec] seconds, `false` if the wait timed out.
 * On timeout the block may still run later.
 * @throws PoTokenException if posting to the main thread fails.
 */
internal fun runOnMainThreadSync(waitSec: Long, block: () -> Unit): Boolean {
    val latch = CountDownLatch(1)

    runOnMainThread {
        runCatching { block() }.onFailure { Log.w(TAG, "runOnMainThreadSync: block failed", it) }
        latch.countDown()
    }

    return latch.await(waitSec, TimeUnit.SECONDS)
}