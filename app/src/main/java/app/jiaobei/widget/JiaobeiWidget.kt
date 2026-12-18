package app.jiaobei.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.widget.RemoteViews
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * 桌面小部件：点击 -> 广播 ACTION_THROW -> 在后台线程里逐帧画出投掷动画，
 * 每帧用 partiallyUpdateAppWidget 把 Bitmap 推给桌面；最后一帧是静止的结果画面。
 */
class JiaobeiWidget : AppWidgetProvider() {

    companion object {
        const val ACTION_THROW = "app.jiaobei.widget.ACTION_THROW"
        const val ACTION_RESET = "app.jiaobei.widget.ACTION_RESET"

        /** 推帧间隔。想更流畅可调小（如 33），桌面撑不住时会自动掉帧；想省电可调大。 */
        private const val FRAME_MS = 50L

        /** 位图最大宽度（像素）。越大越清晰，但每帧传输越慢。 */
        private const val MAX_BITMAP_W = 760f

        private val busy = AtomicBoolean(false)

        fun refreshAll(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, JiaobeiWidget::class.java))
            if (ids.isEmpty()) return
            val st = Store.load(ctx)
            val r = JiaobeiRenderer()
            for (id in ids) pushFrame(ctx, mgr, id, r, st, 1f, full = true)
        }

        /** 投掷后 5 分钟，让小部件自动恢复初始状态。再次投掷会覆盖上一次的闹钟。 */
        fun scheduleReset(ctx: Context) {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val i = Intent(ctx, JiaobeiWidget::class.java).setAction(ACTION_RESET)
            val pi = PendingIntent.getBroadcast(
                ctx, 1, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val at = SystemClock.elapsedRealtime() + Store.IDLE_RESET_MS + 1000L
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME, at, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME, at, pi)   // 未授权：不精确，可能延后
            }
        }

        private fun clickIntent(ctx: Context): PendingIntent {
            val i = Intent(ctx, JiaobeiWidget::class.java).setAction(ACTION_THROW)
            return PendingIntent.getBroadcast(
                ctx, 0, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun sizeFor(ctx: Context, mgr: AppWidgetManager, id: Int): IntArray {
            val o = mgr.getAppWidgetOptions(id)
            val d = ctx.resources.displayMetrics.density
            val land = ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            var wDp = if (land) o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0)
            else o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
            var hDp = if (land) o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
            else o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
            if (wDp <= 0 || hDp <= 0) { wDp = 300; hDp = 150 }
            var wPx = wDp * d
            var hPx = hDp * d
            if (wPx > MAX_BITMAP_W) {
                val k = MAX_BITMAP_W / wPx
                wPx *= k; hPx *= k
            }
            return intArrayOf(wPx.roundToInt().coerceAtLeast(160), hPx.roundToInt().coerceAtLeast(80))
        }

        private fun pushFrame(
            ctx: Context, mgr: AppWidgetManager, id: Int,
            r: JiaobeiRenderer, st: ThrowState, t: Float, full: Boolean,
            reuse: Bitmap? = null,
        ) {
            val dim = sizeFor(ctx, mgr, id)
            val bmp = reuse ?: Bitmap.createBitmap(dim[0], dim[1], Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.TRANSPARENT)
            r.draw(Canvas(bmp), bmp.width.toFloat(), bmp.height.toFloat(), t, st)
            val rv = RemoteViews(ctx.packageName, R.layout.widget_jiaobei)
            rv.setImageViewBitmap(R.id.img, bmp)
            if (full) {
                rv.setOnClickPendingIntent(R.id.root, clickIntent(ctx))
                rv.setOnClickPendingIntent(R.id.img, clickIntent(ctx))
                mgr.updateAppWidget(id, rv)
            } else {
                mgr.partiallyUpdateAppWidget(id, rv)
            }
        }
    }

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        val st = Store.load(ctx)
        val r = JiaobeiRenderer()
        for (id in ids) pushFrame(ctx, mgr, id, r, st, 1f, full = true)
    }

    override fun onAppWidgetOptionsChanged(
        ctx: Context, mgr: AppWidgetManager, id: Int, newOptions: android.os.Bundle,
    ) {
        pushFrame(ctx, mgr, id, JiaobeiRenderer(), Store.load(ctx), 1f, full = true)
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == ACTION_RESET) {
            refreshAll(ctx.applicationContext)   // load() 会发现已闲置超时并复位
            return
        }
        if (intent.action != ACTION_THROW) return
        if (!busy.compareAndSet(false, true)) return   // 动画进行中，忽略重复点击
        val pending = goAsync()
        val app = ctx.applicationContext
        Thread {
            try {
                animate(app)
            } catch (e: Throwable) {
                // 动画出问题时，至少把最终结果画出来
                try { refreshAll(app) } catch (_: Throwable) {}
            } finally {
                busy.set(false)
                pending.finish()
            }
        }.start()
    }

    private fun animate(ctx: Context) {
        val mgr = AppWidgetManager.getInstance(ctx)
        val ids = mgr.getAppWidgetIds(ComponentName(ctx, JiaobeiWidget::class.java))
        if (ids.isEmpty()) return

        val st = Store.throwNew(ctx)
        val r = JiaobeiRenderer()
        val bitmaps = ids.map { id ->
            val d = sizeFor(ctx, mgr, id)
            Bitmap.createBitmap(d[0], d[1], Bitmap.Config.ARGB_8888)
        }

        val t0 = SystemClock.uptimeMillis()
        while (true) {
            val frameStart = SystemClock.uptimeMillis()
            val t = ((frameStart - t0).toFloat() / JiaobeiRenderer.DURATION_MS).coerceAtMost(1f)
            val last = t >= 1f
            ids.forEachIndexed { i, id -> pushFrame(ctx, mgr, id, r, st, t, full = last, reuse = bitmaps[i]) }
            if (last) break
            val cost = SystemClock.uptimeMillis() - frameStart
            if (cost < FRAME_MS) Thread.sleep(FRAME_MS - cost)
        }
    }
}
