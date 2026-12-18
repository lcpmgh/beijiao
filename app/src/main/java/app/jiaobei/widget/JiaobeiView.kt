package app.jiaobei.widget

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.view.View
import android.view.animation.LinearInterpolator

/** App 主界面里的大号杯筊：和小部件用同一个 JiaobeiRenderer，点击投掷。 */
class JiaobeiView(ctx: Context) : View(ctx) {

    private val renderer = JiaobeiRenderer()
    private var state: ThrowState = Store.load(ctx)
    private var t = 1f
    private var anim: ValueAnimator? = null

    /** 一次投掷结束（动画播完）后回调，用来刷新统计。 */
    var onThrown: (() -> Unit)? = null

    init {
        isClickable = true
        setOnClickListener { throwIt() }
    }

    fun reload() {
        anim?.cancel()
        state = Store.load(context)
        t = 1f
        invalidate()
    }

    private fun throwIt() {
        if (anim?.isRunning == true) return
        state = Store.throwNew(context)
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = JiaobeiRenderer.DURATION_MS
            interpolator = LinearInterpolator()
            addUpdateListener {
                t = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    t = 1f
                    invalidate()
                    JiaobeiWidget.refreshAll(context)   // 让桌面小部件同步到最新结果
                    onThrown?.invoke()
                }
            })
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (w * 0.5f).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        renderer.draw(canvas, width.toFloat(), height.toFloat(), t, state)
    }
}
