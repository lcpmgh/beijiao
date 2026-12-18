package app.jiaobei.widget

/**
 * 一次投掷的结果。
 * flatA / flatB：true = 该杯筊「平面朝上」，false = 「凸面朝上」。
 *
 * 两块杯筊各自独立、各 50%：
 *   一平一凸 -> 圣杯（50%）
 *   两平面   -> 笑杯（25%）
 *   两凸面   -> 阴杯（25%）
 */
data class ThrowState(
    val seed: Long,        // 决定动画细节（落点、翻转圈数等），同一个 seed 重绘结果完全一致
    val flatA: Boolean,
    val flatB: Boolean,
    val hasThrown: Boolean,
    val streak: Int,       // 当前连续相同结果的次数
    val throwCount: Int,   // 累计投掷次数
) {
    val result: Int
        get() = when {
            flatA && flatB -> RESULT_LAUGH
            !flatA && !flatB -> RESULT_YIN
            else -> RESULT_HOLY
        }

    companion object {
        const val RESULT_HOLY = 0   // 圣杯
        const val RESULT_LAUGH = 1  // 笑杯
        const val RESULT_YIN = 2    // 阴杯
    }
}
