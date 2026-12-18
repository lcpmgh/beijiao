package app.jiaobei.widget

import android.app.Activity
import android.app.AlarmManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.View
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** 主界面：可以直接在这里投掷，看统计；并提供「添加到桌面」。真正的主力是桌面小部件。 */
class MainActivity : Activity() {

    private lateinit var view: JiaobeiView
    private lateinit var stats: TextView
    private lateinit var history: TextView
    private lateinit var exactBtn: Button

    private val resColor = intArrayOf(
        Color.rgb(0xE0, 0xB0, 0x4C), // 圣
        Color.rgb(0x5F, 0xC4, 0xB0), // 笑
        Color.rgb(0x8E, 0x95, 0xC4), // 阴
    )
    private val resName = arrayOf("圣", "笑", "阴")

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(0x12, 0x0D, 0x0B)
        window.navigationBarColor = Color.rgb(0x12, 0x0D, 0x0B)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }

        col.addView(TextView(this).apply {
            text = "杯筊"
            setTextColor(Color.rgb(0xE8, 0xD9, 0xC4))
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            setPadding(dp(2), dp(4), 0, dp(10))
        })

        view = JiaobeiView(this)
        col.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        stats = TextView(this).apply {
            setTextColor(Color.rgb(0xB9, 0xAD, 0xA2))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(4))
        }
        col.addView(stats)

        history = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(14))
        }
        col.addView(history)

        col.addView(Button(this).apply {
            text = "添加到桌面"
            setOnClickListener { pinWidget() }
        })

        exactBtn = Button(this).apply {
            text = "允许精确定时（让自动清空准时生效）"
            visibility = View.GONE
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    Toast.makeText(this@MainActivity, "请在 系统设置 → 应用 → 杯筊 → 闹钟和提醒 中允许", Toast.LENGTH_LONG).show()
                }
            }
        }
        col.addView(exactBtn)

        col.addView(TextView(this).apply {
            text = "也可以手动添加：长按桌面空白处 → 小组件 → 找到「杯筊」→ 拖到桌面。\n" +
                "添加后直接点小部件即可投掷，不用再打开 App。\n\n" +
                "规则：两块杯筊各自 50% 平面/凸面朝上。\n" +
                "一平一凸 = 圣杯（50%）；两平面 = 笑杯（25%）；两凸面 = 阴杯（25%）。\n" +
                "连续 3 次及以上相同结果会有特殊提示。\n投掷后 ${idleText()}没再投，小部件会自动恢复初始状态（统计记录保留）。"
            setTextColor(Color.rgb(0x8F, 0x85, 0x7C))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setLineSpacing(0f, 1.25f)
            setPadding(dp(2), dp(14), dp(2), dp(10))
        })

        col.addView(Button(this).apply {
            text = "清空记录"
            setOnClickListener {
                Store.clear(this@MainActivity)
                view.reload()
                JiaobeiWidget.refreshAll(this@MainActivity)
                refreshStats()
            }
        })

        view.onThrown = { refreshStats() }

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.rgb(0x12, 0x0D, 0x0B))
            fitsSystemWindows = true
            addView(col)
        })
        refreshStats()
    }

    override fun onResume() {
        super.onResume()
        // 在桌面上投掷后回到 App，界面和统计同步
        view.reload()
        refreshStats()
        val am = getSystemService(ALARM_SERVICE) as AlarmManager
        exactBtn.visibility =
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) View.VISIBLE else View.GONE
    }

    private fun idleText(): String {
        val ms = Store.IDLE_RESET_MS
        return if (ms % 60000L == 0L) "${ms / 60000L} 分钟" else "${ms / 1000L} 秒"
    }

    private fun refreshStats() {
        val c = Store.counts(this)
        val total = c.sum()
        stats.text = if (total == 0) "还没有投掷记录" else
            "共 $total 掷　圣杯 ${c[0]} · 笑杯 ${c[1]} · 阴杯 ${c[2]}"

        val h = Store.history(this).takeLast(24)
        val sb = SpannableStringBuilder()
        for (r in h) {
            val start = sb.length
            sb.append(resName[r]).append(' ')
            sb.setSpan(ForegroundColorSpan(resColor[r]), start, start + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        history.text = sb
    }

    private fun pinWidget() {
        val mgr = AppWidgetManager.getInstance(this)
        if (mgr.isRequestPinAppWidgetSupported) {
            mgr.requestPinAppWidget(ComponentName(this, JiaobeiWidget::class.java), null, null)
        } else {
            Toast.makeText(this, "当前桌面不支持一键添加，请长按桌面 → 小组件 → 杯筊", Toast.LENGTH_LONG).show()
        }
    }
}
