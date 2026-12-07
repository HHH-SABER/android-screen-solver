package `fun`.kirari.hanako.platform.capture.projection

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import `fun`.kirari.hanako.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.nio.ByteBuffer

class MediaProjectionForegroundService : Service() {
    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        // Android 15 起 getMediaProjection() 要求服务已以 mediaProjection 类型处于前台；
        // Android 14 起 startForeground 又要求已有 PROJECT_MEDIA 授权。授权在弹窗确认时下发，
        // 因此本服务只能在拿到授权结果之后被启动（见 ProjectionPermissionActivity）。
        startForegroundForProjection()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                ProjectionSessionManager.stop()
                stopSelf()
            }

            ACTION_START_SESSION -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Int.MIN_VALUE)
                val resultData = intent.getParcelableExtraCompat<Intent>(EXTRA_RESULT_DATA)
                if (resultCode != Int.MIN_VALUE && resultData != null) {
                    // 服务此时已在前台（见 onCreate），可以直接换取令牌并建立虚拟显示。
                    runCatching {
                        val projection = ProjectionSessionManager.createProjectionSession(
                            this,
                            resultCode,
                            resultData
                        )
                        ProjectionSessionManager.startVirtualDisplay(this, projection)
                    }.onFailure {
                        Log.e(TAG, "启动录屏会话失败", it)
                        stopSelf()
                    }
                } else {
                    stopSelf()
                }
            }

            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startForegroundForProjection() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, buildNotification())
        }
    }

    override fun onDestroy() {
        ProjectionSessionManager.stop()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent().setClassName(packageName, "fun.kirari.hanako.app.MainActivity"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.capture_notification_title))
            .setContentText(getString(R.string.capture_notification_text))
            .setSmallIcon(R.mipmap.ic_launcher_round)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Hanako Capture",
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        const val ACTION_STOP = "fun.kirari.hanako.capture.STOP"
        const val ACTION_START_SESSION = "fun.kirari.hanako.capture.START_SESSION"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        private const val CHANNEL_ID = "capture_service"
        private const val NOTIFICATION_ID = 2001
        private const val TAG = "HanakoCapture"
    }
}

object ProjectionSessionManager {
    private val _sessionActive = MutableStateFlow(false)
    val sessionActive: StateFlow<Boolean> = _sessionActive
    @Volatile
    private var mediaProjection: MediaProjection? = null
    @Volatile
    private var imageReader: ImageReader? = null
    @Volatile
    private var virtualDisplay: VirtualDisplay? = null
    @Volatile
    private var callback: MediaProjection.Callback? = null
    @Volatile
    private var width: Int = 0
    @Volatile
    private var height: Int = 0

    /** 采样时留住的最新一帧，供紧接着的截图复用，避免采样把唯一新帧取走后截图扑空。 */
    private val cachedImageLock = Any()
    private var cachedImage: Image? = null

    fun startSession(context: Context, resultCode: Int, data: Intent) {
        val projection = createProjectionSession(context, resultCode, data)
        startVirtualDisplay(context, projection)
    }

    /** 第一步：用授权结果换取 MediaProjection 令牌（同时授予 PROJECT_MEDIA appop）。 */
    fun createProjectionSession(context: Context, resultCode: Int, data: Intent): MediaProjection {
        stop()

        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        return manager.getMediaProjection(resultCode, data)
            ?: error("无法创建屏幕捕捉会话")
    }

    /** 第二步：必须在 mediaProjection 类型前台服务进入前台之后调用。 */
    fun startVirtualDisplay(context: Context, projection: MediaProjection) {
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)

        width = metrics.widthPixels
        height = metrics.heightPixels
        val density = metrics.densityDpi
        val localReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        val localCallback = object : MediaProjection.Callback() {
            override fun onStop() {
                stop()
            }
        }
        projection.registerCallback(localCallback, Handler(Looper.getMainLooper()))
        val localDisplay = projection.createVirtualDisplay(
            "hanako-live-capture",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            localReader.surface,
            null,
            null
        )

        mediaProjection = projection
        imageReader = localReader
        virtualDisplay = localDisplay
        callback = localCallback
        _sessionActive.value = true
    }

    fun hasActiveSession(): Boolean {
        return mediaProjection != null && imageReader != null && virtualDisplay != null
    }

    fun captureLatestBitmap(): Bitmap {
        val reader = imageReader ?: error("屏幕捕捉会话未初始化")
        val image = waitForImage(reader) ?: takeCachedImage() ?: error("未获取到屏幕内容")
        image.use {
            val plane = it.planes.first()
            val buffer: ByteBuffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * width
            val bitmap = Bitmap.createBitmap(
                width + rowPadding / pixelStride,
                height,
                Bitmap.Config.ARGB_8888
            )
            bitmap.copyPixelsFromBuffer(buffer)
            return Bitmap.createBitmap(bitmap, 0, 0, width, height)
        }
    }

    /**
     * 低成本采样当前画面：把整屏按 cols×rows 网格取亮度，不创建 Bitmap。
     * 屏幕静止时 VirtualDisplay 不产出新帧，此时返回 null（等价于“画面没变”）。
     */
    fun sampleLumaGrid(cols: Int = 24, rows: Int = 32): IntArray? {
        val reader = imageReader ?: return null
        val image = try {
            reader.acquireLatestImage()
        } catch (t: Throwable) {
            null
        } ?: return null
        val w = width
        val h = height
        if (w <= 0 || h <= 0 || cols <= 0 || rows <= 0) {
            runCatching { image.close() }
            return null
        }
        try {
            val plane = image.planes.firstOrNull()
            if (plane == null) {
                runCatching { image.close() }
                return null
            }
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val grid = IntArray(cols * rows)
            val stepX = if (cols > 1) (w - 1).toFloat() / (cols - 1) else 0f
            val stepY = if (rows > 1) (h - 1).toFloat() / (rows - 1) else 0f
            val limit = buffer.limit()
            for (row in 0 until rows) {
                val rowOffset = (row * stepY).toInt() * rowStride
                for (col in 0 until cols) {
                    val offset = rowOffset + (col * stepX).toInt() * pixelStride
                    if (offset + 2 < limit) {
                        val r = buffer.get(offset).toInt() and 0xFF
                        val g = buffer.get(offset + 1).toInt() and 0xFF
                        val b = buffer.get(offset + 2).toInt() and 0xFF
                        grid[row * cols + col] = (r * 30 + g * 59 + b * 11) / 100
                    }
                }
            }
            // 不立即释放这一帧：紧接着的截图若等不到新帧，可直接复用它。
            cacheImage(image)
            return grid
        } catch (t: Throwable) {
            runCatching { image.close() }
            Log.w("HanakoCapture", "sampleLumaGrid failed", t)
            return null
        }
    }

    /** 取走采样缓存的那一帧（取走后不再持有）。 */
    private fun takeCachedImage(): Image? = synchronized(cachedImageLock) {
        val holder = cachedImage
        cachedImage = null
        holder
    }

    private fun cacheImage(image: Image) {
        val previous = synchronized(cachedImageLock) {
            val old = cachedImage
            cachedImage = image
            old
        }
        runCatching { previous?.close() }
    }

    fun stop() {
        synchronized(cachedImageLock) {
            runCatching { cachedImage?.close() }
            cachedImage = null
        }
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.close() }
        imageReader = null
        mediaProjection?.let { projection ->
            callback?.let { runCatching { projection.unregisterCallback(it) } }
            runCatching { projection.stop() }
        }
        callback = null
        mediaProjection = null
        width = 0
        height = 0
        _sessionActive.value = false
    }

    private fun waitForImage(reader: ImageReader): Image? {
        repeat(15) {
            reader.acquireLatestImage()?.let { return it }
            Thread.sleep(40)
        }
        return null
    }
}

private inline fun <reified T> Intent.getParcelableExtraCompat(name: String): T? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(name, T::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelableExtra(name)
    }
}
