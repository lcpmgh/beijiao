package app.jiaobei.widget

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 杯筊的全部绘制：背景、两块新月形杯筊（带翻转/弹跳/阴影）、右上角结果徽章、连续结果文字。
 * 小部件（离屏 Bitmap）和 App 里的 View 共用这一份代码。
 * 每个调用方（线程）各自 new 一个实例，内部的 Paint/Path 不做线程同步。
 *
 * t: 0..1 的动画进度；t = 1 表示已落定的静止画面。
 */
class JiaobeiRenderer {

    companion object {
        const val DURATION_MS = 1900L

        private val NAME = arrayOf("圣杯", "笑杯", "阴杯")
        private val SUB = arrayOf("神明应允", "神意未明", "神明不允")
        private val BIG = arrayOf("神明连声应允", "神意未明 · 换个问法", "神明连声否定")
        private val NUM = arrayOf("", "一", "二", "三", "四", "五", "六", "七", "八", "九", "十")
        private val TAU = (2.0 * PI).toFloat()
        private val PI_F = PI.toFloat()
    }

    // ---------- 单位坐标下的杯筊轮廓（长度 -1..1，新月形） ----------
    private val bodyUnit = Path().apply {
        moveTo(-1f, .50f)
        cubicTo(-.85f, -.85f, .85f, -.85f, 1f, .50f)
        cubicTo(.60f, .15f, -.60f, .15f, -1f, .50f)
        close()
    }
    private val hi1Unit = Path().apply {
        moveTo(-.74f, .30f)
        cubicTo(-.60f, -.64f, .60f, -.64f, .74f, .30f)
    }
    private val hi2Unit = Path().apply {
        moveTo(-.50f, -.30f)
        cubicTo(-.30f, -.44f, .20f, -.44f, .42f, -.36f)
    }
    private val grainUnit: List<Path> = listOf(.28f, .52f, .76f).map { f ->
        val ax = lerp(-.85f, -.60f, f)
        val ay = lerp(-.85f, .15f, f)
        val bx = lerp(.85f, .60f, f)
        val by = lerp(-.85f, .15f, f)
        Path().apply {
            moveTo(-.96f, .50f)
            cubicTo(ax, ay, bx, by, .96f, .50f)
        }
    }

    // ---------- 画笔 ----------
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val tmpPath = Path()
    private val tmpPath2 = Path()
    private val bounds = RectF()
    private val rect = RectF()

    private class BlockParams(
        val xf: Float, val yf: Float, val thetaEnd: Float, val spin: Float,
        val phiEnd: Float, val delta1: Float, val x0: Float, val y0: Float, val roll: Float,
    )

    private class Pose {
        var gx = 0f; var gy = 0f; var lift = 0f; var phi = 0f; var theta = 0f
        var bx = 0f; var by = 0f
    }

    // ======================================================================
    fun draw(c: Canvas, w: Float, h: Float, t: Float, st: ThrowState, corner: Float = h * 0.11f) {
        val u = h / 100f
        val res = st.result
        val streak = if (st.hasThrown) st.streak else 0
        val special = st.hasThrown && streak >= 3
        val landed = clamp((t - 0.93f) / 0.07f, 0f, 1f)
        val showUi = st.hasThrown && landed > 0f

        val base = c.save()
        val clip = Path().apply { addRoundRect(RectF(0f, 0f, w, h), corner, corner, Path.Direction.CW) }
        c.clipPath(clip)
        drawBackground(c, w, h, u)

        // 标题
        text.isFakeBoldText = false
        text.textAlign = Paint.Align.LEFT
        text.color = Color.argb(158, 232, 200, 140)
        text.textSize = 7.2f * u
        c.drawText(if (st.hasThrown) "杯筊 · 第${st.throwCount}掷" else "杯筊", 5.2f * u, 11f * u, text)
        text.textAlign = Paint.Align.CENTER

        // 杯筊
        val s = min(h * 0.29f, w * 0.125f)
        val params = arrayOf(
            blockParams(st.seed, 0, w, h, st.flatA),
            blockParams(st.seed, 1, w, h, st.flatB),
        )
        val poses = Array(2) { i ->
            val pp = if (st.hasThrown) clamp((t - 0.035f * i) / (1f - 0.035f), 0f, 1f) else 1f
            pose(pp, params[i], h)
        }

        // 特殊结果：右上角光晕
        if (special && showUi) {
            val col = when (res) {
                ThrowState.RESULT_HOLY -> intArrayOf(255, 205, 110)
                ThrowState.RESULT_LAUGH -> intArrayOf(90, 200, 180)
                else -> intArrayOf(140, 150, 200)
            }
            val gx = w - 26f * u
            val gy = 20f * u
            fill.shader = RadialGradient(
                gx, gy, 38f * u,
                Color.argb((108 * landed).roundToInt(), col[0], col[1], col[2]),
                Color.argb(0, col[0], col[1], col[2]),
                Shader.TileMode.CLAMP,
            )
            c.drawRect(0f, 0f, w, h, fill)
            fill.shader = null
        }

        for (pz in poses) drawBlock(c, s, pz)

        // 圣杯三连及以上：闪光
        if (special && res == ThrowState.RESULT_HOLY && showUi) {
            val r = Random(st.seed xor 0x5bd1e995L)
            for (i in 0 until 9) {
                val x = w * (0.10f + r.nextFloat() * 0.62f)
                val y = h * (0.28f + r.nextFloat() * 0.5f)
                val rr = (1.4f + r.nextFloat() * 2.2f) * u
                val a = (0.35f + 0.4f * r.nextFloat()) * landed
                sparkle(c, x, y, rr, a)
            }
        }

        // 右上角结果徽章
        if (showUi) {
            val alpha = (landed * 255f).roundToInt()
            val layer = if (alpha < 255) c.saveLayerAlpha(0f, 0f, w, h, alpha) else -1
            val bw = 44f * u
            val bh = 25f * u
            val bx = w - 5f * u - bw
            val by = 5.5f * u
            val k = max(easeOutBack(landed), 0.01f)
            val cx = bx + bw / 2f
            val cy = by + bh / 2f
            val fillC = when (res) {
                ThrowState.RESULT_HOLY -> Color.rgb(0xE0, 0xB0, 0x4C)
                ThrowState.RESULT_LAUGH -> Color.rgb(0x3F, 0x9C, 0x8C)
                else -> Color.rgb(0x5D, 0x62, 0x83)
            }
            val textC = if (res == ThrowState.RESULT_HOLY) Color.rgb(0x3A, 0x1C, 0x00) else Color.WHITE

            c.save()
            c.translate(cx, cy)
            c.scale(k, k)
            rect.set(-bw / 2f, -bh / 2f, bw / 2f, bh / 2f)
            fill.color = Color.argb(89, 0, 0, 0)
            c.save(); c.translate(0f, .8f * u); c.drawRoundRect(rect, 7f * u, 7f * u, fill); c.restore()
            fill.color = fillC
            c.drawRoundRect(rect, 7f * u, 7f * u, fill)
            stroke.color = Color.argb(89, 255, 255, 255)
            stroke.strokeWidth = .5f * u
            c.drawRoundRect(rect, 7f * u, 7f * u, stroke)
            text.isFakeBoldText = true
            text.color = textC
            text.textSize = 16f * u
            val fm = text.fontMetrics
            c.drawText(NAME[res], 0f, -(fm.ascent + fm.descent) / 2f + .6f * u, text)
            c.restore()

            text.isFakeBoldText = true
            text.color = Color.argb(209, 240, 226, 206)
            text.textSize = 6.4f * u
            c.drawText(SUB[res], cx, by + bh + 7.6f * u, text)
            if (layer >= 0) c.restoreToCount(layer)
        }

        // 底部文字：特殊结果 / 连续 / 提示
        val baseY = 94f * u
        if (!st.hasThrown) {
            text.isFakeBoldText = false
            text.color = Color.argb(158, 240, 226, 206)
            val msg = "轻点掷杯 · 默念所问之事"
            text.textSize = 7.4f * u
            fitTo(msg, w * .9f)
            c.drawText(msg, w / 2f, baseY, text)
        } else if (showUi) {
            val alpha = (landed * 255f).roundToInt()
            val layer = if (alpha < 255) c.saveLayerAlpha(0f, 0f, w, h, alpha) else -1
            if (special) {
                val label = "${numStr(streak)}连${NAME[res]}"
                val msg = "$label · ${BIG[res]}"
                val col = when (res) {
                    ThrowState.RESULT_HOLY -> Color.rgb(0xFF, 0xD7, 0x7A)
                    ThrowState.RESULT_LAUGH -> Color.rgb(0x7F, 0xE0, 0xCC)
                    else -> Color.rgb(0xAA, 0xB4, 0xE8)
                }
                text.isFakeBoldText = true
                text.textSize = 8.2f * u
                fitTo(msg, w * .92f)
                text.color = Color.argb(140, 0, 0, 0)
                c.drawText(msg, w / 2f + .35f * u, baseY + .45f * u, text)
                text.color = col
                c.drawText(msg, w / 2f, baseY, text)
            } else if (streak == 2) {
                val msg = "二连${NAME[res]}"
                text.isFakeBoldText = true
                text.textSize = 7.2f * u
                fitTo(msg, w * .9f)
                text.color = Color.argb(199, 240, 226, 206)
                c.drawText(msg, w / 2f, baseY, text)
            } else {
                val msg = "轻点再掷"
                text.isFakeBoldText = false
                text.textSize = 6.8f * u
                fitTo(msg, w * .9f)
                text.color = Color.argb(107, 240, 226, 206)
                c.drawText(msg, w / 2f, baseY, text)
            }
            if (layer >= 0) c.restoreToCount(layer)
        }
        c.restoreToCount(base)

        // 边缘细线
        rect.set(.5f, .5f, w - .5f, h - .5f)
        stroke.color = Color.argb(51, 232, 190, 120)
        stroke.strokeWidth = max(1f, .45f * u)
        c.drawRoundRect(rect, corner, corner, stroke)
    }

    // ---------------------------------------------------------------- 背景
    private fun drawBackground(c: Canvas, w: Float, h: Float, u: Float) {
        fill.shader = LinearGradient(
            0f, 0f, 0f, h,
            Color.rgb(52, 32, 26), Color.rgb(20, 10, 7), Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, w, h, fill)
        fill.shader = null

        // 木纹
        val r = Random(11)
        for (i in 0 until 30) {
            val y = r.nextFloat() * h
            val a = 0.025f + r.nextFloat() * 0.05f
            val amp = (r.nextFloat() - .5f) * 3f * u
            val th = (0.15f + r.nextFloat() * 0.5f) * u
            stroke.color = if (i % 3 == 0) argbF(a, 255, 200, 150) else argbF(min(a * 2.2f, 1f), 0, 0, 0)
            stroke.strokeWidth = th
            tmpPath.reset()
            tmpPath.moveTo(0f, y)
            tmpPath.cubicTo(w * .3f, y + amp, w * .65f, y - amp, w, y + amp * .5f)
            c.drawPath(tmpPath, stroke)
        }

        // 暖光
        fill.shader = RadialGradient(
            w * .42f, h * .45f, w * .62f,
            Color.argb(51, 255, 176, 112), Color.argb(0, 255, 176, 112), Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, w, h, fill)
        // 暗角
        fill.shader = RadialGradient(
            w / 2f, h / 2f, w * .62f,
            intArrayOf(Color.argb(0, 0, 0, 0), Color.argb(0, 0, 0, 0), Color.argb(128, 0, 0, 0)),
            floatArrayOf(0f, (h * .35f) / (w * .62f), 1f),
            Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, w, h, fill)
        fill.shader = null
    }

    private fun sparkle(c: Canvas, x: Float, y: Float, r: Float, a: Float) {
        tmpPath.reset()
        tmpPath.moveTo(x, y - r)
        tmpPath.quadTo(x, y, x + r, y)
        tmpPath.quadTo(x, y, x, y + r)
        tmpPath.quadTo(x, y, x - r, y)
        tmpPath.quadTo(x, y, x, y - r)
        fill.color = argbF(a, 255, 230, 160)
        c.drawPath(tmpPath, fill)
    }

    // ---------------------------------------------------------------- 运动
    private fun blockParams(seed: Long, i: Int, w: Float, h: Float, flat: Boolean): BlockParams {
        val r = Random(seed * 7919L + i * 104729L)
        val dir = if (r.nextFloat() < .5f) -1f else 1f
        val xf = w * (if (i == 0) 0.25f else 0.54f) + (r.nextFloat() - .5f) * w * .04f
        val yf = h * (if (i == 0) 0.58f else 0.63f) + (r.nextFloat() - .5f) * h * .08f
        val thetaEnd = (r.nextFloat() - .5f) * 1.3f
        val spin = (if (r.nextFloat() < .5f) -1f else 1f) * TAU * (0.7f + r.nextFloat() * 0.7f)
        val m = 2 + r.nextInt(2)
        val phiEnd = TAU * m + (if (flat) 0f else PI_F)
        val delta1 = (if (r.nextFloat() < .5f) -1f else 1f) * (0.55f + r.nextFloat() * 0.35f)
        val x0 = w * (0.36f + 0.2f * i + (r.nextFloat() - .5f) * .1f)
        val y0 = h * 1.12f
        val roll = dir * w * .03f
        return BlockParams(xf, yf, thetaEnd, spin, phiEnd, delta1, x0, y0, roll)
    }

    private fun pose(pp: Float, p: BlockParams, h: Float): Pose {
        val f = 0.60f
        val hh = 0.52f * h
        val o = Pose()
        val xl = p.xf - p.roll
        val yl = p.yf
        if (pp < f) {
            val q = pp / f
            o.gx = lerp(p.x0, xl, q)
            o.gy = lerp(p.y0, yl, q)
            o.lift = 4f * q * (1f - q)
            o.phi = (p.phiEnd - p.delta1) * easeOut(q, 2.2f)
        } else {
            val bq = (pp - f) / (1f - f)
            o.gx = lerp(xl, p.xf, easeOut(bq, 2f))
            o.gy = yl
            o.lift = when {
                pp < 0.78f -> { val q = (pp - f) / 0.18f; 0.16f * 4f * q * (1f - q) }
                pp < 0.90f -> { val q = (pp - 0.78f) / 0.12f; 0.05f * 4f * q * (1f - q) }
                else -> 0f
            }
            o.phi = p.phiEnd - p.delta1 * (1f - bq).pow(2f) * cos(2.5f * PI_F * bq)
        }
        o.theta = p.thetaEnd + p.spin * (1f - easeOut(pp / 0.85f, 3f))
        o.bx = o.gx
        o.by = o.gy - o.lift * hh
        return o
    }

    // ---------------------------------------------------------------- 杯筊本体
    private fun matrix(cx: Float, cy: Float, scx: Float, scy: Float, thetaDeg: Float): Matrix {
        val m = Matrix()
        m.postScale(scx, scy)
        m.postRotate(thetaDeg)
        m.postTranslate(cx, cy)
        return m
    }

    private fun drawBlock(c: Canvas, s: Float, pz: Pose) {
        val cs = cos(pz.phi)
        val sn = sin(pz.phi)
        val sgn = if (cs < 0f) -1f else 1f
        val ac = max(abs(cs), 0.07f) * sgn
        val sc = s * (1f + 0.38f * pz.lift)
        val thetaDeg = Math.toDegrees(pz.theta.toDouble()).toFloat()

        // 地面阴影（翻到凸面朝上时同样镜像）
        run {
            val ssc = s * (1f - 0.08f * pz.lift)
            val m = matrix(pz.gx + pz.lift * s * 0.35f, pz.gy + s * 0.14f, ssc, ssc * max(abs(cs), 0.3f) * sgn, thetaDeg)
            bodyUnit.transform(m, tmpPath)
            val a = 0.50f * (1f - 0.55f * pz.lift)
            fill.color = argbF(a, 0, 0, 0)
            c.drawPath(tmpPath, fill)
            stroke.color = argbF(a * 0.35f, 0, 0, 0)
            stroke.strokeWidth = s * 0.10f
            c.drawPath(tmpPath, stroke)
        }

        val top = matrix(pz.bx, pz.by, sc, sc * ac, thetaDeg)

        // 厚度（侧面）
        val thick = (0.05f + 0.14f * abs(sn)) * sc
        for (k in 3 downTo 1) {
            val m = Matrix(top)
            m.postTranslate(0f, thick * k / 3f)
            bodyUnit.transform(m, tmpPath)
            fill.color = when (k) {
                3 -> Color.rgb(45, 5, 4)
                2 -> Color.rgb(63, 9, 7)
                else -> Color.rgb(82, 16, 12)
            }
            c.drawPath(tmpPath, fill)
        }

        // 顶面
        val flat = cs > 0f
        val bright = 0.74f + 0.26f * abs(cs)
        val body = Path()
        bodyUnit.transform(top, body)
        body.computeBounds(bounds, true)
        val bTop = bounds.top
        val bBot = if (bounds.bottom - bounds.top < 1f) bounds.top + 1f else bounds.bottom
        val bLeft = bounds.left
        val bRight = bounds.right

        if (!flat) {
            // 凸面：高光漆面
            fill.shader = LinearGradient(
                0f, bTop, 0f, bBot,
                intArrayOf(shade(255, 138, 108, bright), shade(226, 58, 40, bright), shade(128, 18, 13, bright)),
                floatArrayOf(0f, 0.38f, 1f), Shader.TileMode.CLAMP,
            )
            c.drawPath(body, fill)
            fill.shader = null

            val save = c.save()
            c.clipPath(body)
            fill.shader = LinearGradient(
                0f, lerp(bTop, bBot, .55f), 0f, bBot,
                Color.argb(0, 60, 4, 2), Color.argb(115, 60, 4, 2), Shader.TileMode.CLAMP,
            )
            c.drawPath(body, fill)
            fill.shader = null

            hi1Unit.transform(top, tmpPath2)
            stroke.color = argbF(.40f * abs(cs) + .10f, 255, 224, 208)
            stroke.strokeWidth = max(0.8f, 0.085f * sc * abs(ac))
            c.drawPath(tmpPath2, stroke)
            hi2Unit.transform(top, tmpPath2)
            stroke.color = argbF(.80f * abs(cs), 255, 255, 255)
            stroke.strokeWidth = max(0.6f, 0.040f * sc * abs(ac))
            c.drawPath(tmpPath2, stroke)
            c.restoreToCount(save)
        } else {
            // 平面：哑光、有木纹
            fill.shader = LinearGradient(
                0f, bTop, 0f, bBot,
                shade(232, 198, 148, bright), shade(186, 142, 92, bright), Shader.TileMode.CLAMP,
            )
            c.drawPath(body, fill)
            fill.shader = null

            val save = c.save()
            c.clipPath(body)
            stroke.color = Color.argb(107, 105, 66, 30)
            stroke.strokeWidth = max(0.6f, 0.014f * sc)
            for (g in grainUnit) {
                g.transform(top, tmpPath2)
                c.drawPath(tmpPath2, stroke)
            }
            fill.shader = LinearGradient(
                bLeft, bTop, bRight, bBot,
                intArrayOf(Color.argb(36, 255, 255, 255), Color.argb(0, 255, 255, 255), Color.argb(13, 255, 255, 255)),
                floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP,
            )
            c.drawPath(body, fill)
            fill.shader = null
            stroke.color = Color.argb(140, 255, 244, 214)
            stroke.strokeWidth = max(1f, 0.05f * sc)
            c.drawPath(body, stroke)
            c.restoreToCount(save)
        }

        // 外缘
        stroke.color = Color.argb(217, 40, 3, 2)
        stroke.strokeWidth = max(0.8f, 0.028f * sc)
        c.drawPath(body, stroke)
    }

    // ---------------------------------------------------------------- 工具
    private fun fitTo(s: String, maxW: Float) {
        val m = text.measureText(s)
        if (m > maxW) text.textSize = text.textSize * maxW / m
    }

    private fun numStr(n: Int) = if (n in 1..10) NUM[n] else n.toString()

    private fun shade(r: Int, g: Int, b: Int, k: Float): Int =
        Color.rgb(
            (r * k).roundToInt().coerceIn(0, 255),
            (g * k).roundToInt().coerceIn(0, 255),
            (b * k).roundToInt().coerceIn(0, 255),
        )

    private fun argbF(a: Float, r: Int, g: Int, b: Int): Int =
        Color.argb((clamp(a, 0f, 1f) * 255f).roundToInt(), r, g, b)

    private fun clamp(x: Float, a: Float, b: Float) = min(b, max(a, x))
    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun easeOut(x: Float, p: Float) = 1f - (1f - clamp(x, 0f, 1f)).pow(p)
    private fun easeOutBack(k: Float): Float {
        val d = k - 1f
        return 1f + 2.70158f * d * d * d + 1.70158f * d * d
    }
}
