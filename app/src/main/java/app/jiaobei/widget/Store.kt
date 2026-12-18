package app.jiaobei.widget

import android.content.Context
import java.security.SecureRandom

/** 保存最近一次投掷、连续次数、历史记录。小部件和 App 共用。 */
object Store {
    private const val PREF = "jiaobei"

    /**
     * 距上一次投掷超过这个时间，小部件/界面自动恢复成初始状态
     * （结果、连续次数、「第N掷」清零；累计统计和历史记录保留）。
     */
    const val IDLE_RESET_MS = 1 * 60 * 1000L

    private fun sp(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun load(ctx: Context): ThrowState {
        val p = sp(ctx)
        // 闲置超时：恢复初始显示
        if (p.getBoolean("has", false) &&
            System.currentTimeMillis() - p.getLong("time", 0L) > IDLE_RESET_MS
        ) {
            p.edit()
                .putBoolean("has", false)
                .putInt("streak", 0)
                .putInt("count", 0)
                .putLong("seed", 20240101L)
                .putBoolean("flatA", true)
                .putBoolean("flatB", false)
                .apply()
        }
        return ThrowState(
            seed = p.getLong("seed", 20240101L),
            flatA = p.getBoolean("flatA", true),
            flatB = p.getBoolean("flatB", false),
            hasThrown = p.getBoolean("has", false),
            streak = p.getInt("streak", 0),
            throwCount = p.getInt("count", 0),
        )
    }

    /** 真正的投掷：两块杯筊各自独立 50%。结果立即落盘，动画被打断也不会丢。 */
    @Synchronized
    fun throwNew(ctx: Context): ThrowState {
        val p = sp(ctx)
        val prev = load(ctx)
        val rnd = SecureRandom()
        val a = rnd.nextBoolean()
        val b = rnd.nextBoolean()
        val seed = rnd.nextLong()
        val now = System.currentTimeMillis()

        val tmp = ThrowState(seed, a, b, true, 1, prev.throwCount + 1)
        val res = tmp.result
        val lastTime = p.getLong("time", 0L)
        val streak =
            if (prev.hasThrown && prev.result == res && now - lastTime <= IDLE_RESET_MS) prev.streak + 1 else 1
        val st = tmp.copy(streak = streak)

        val hist = ((p.getString("hist", "") ?: "") + res).takeLast(200)
        p.edit()
            .putLong("seed", seed)
            .putBoolean("flatA", a)
            .putBoolean("flatB", b)
            .putBoolean("has", true)
            .putInt("streak", streak)
            .putInt("count", st.throwCount)
            .putLong("time", now)
            .putInt("c$res", p.getInt("c$res", 0) + 1)
            .putString("hist", hist)
            .apply()
        try { JiaobeiWidget.scheduleReset(ctx) } catch (_: Throwable) {}
        return st
    }

    fun counts(ctx: Context): IntArray {
        val p = sp(ctx)
        return intArrayOf(p.getInt("c0", 0), p.getInt("c1", 0), p.getInt("c2", 0))
    }

    /** 最近的结果，旧的在前。每个元素是 0/1/2（圣/笑/阴）。 */
    fun history(ctx: Context): List<Int> =
        (sp(ctx).getString("hist", "") ?: "").map { it - '0' }

    fun clear(ctx: Context) {
        sp(ctx).edit().clear().apply()
    }
}
