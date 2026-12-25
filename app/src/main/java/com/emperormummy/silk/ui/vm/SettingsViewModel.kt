package com.emperormummy.silk.ui.vm

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import com.emperormummy.silk.ui.navigation.BackAnimationStyle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 全局设置。
 *
 * 目前有三项：1)「预测性返回」开关；2)「返回动画风格」（Miuix + AppShare 的 19 种）；
 * 3)「动态流光背景」（Miuix 官方示例的 HyperOS 3 流光着色器 / 旧版极光渐变）。
 *
 * 真实存储是 SharedPreferences，**同步**读写——「预测性返回」那个值必须在
 * `MainActivity.onCreate()` 里同步拿到（决定冷启动要不要重建窗口），
 * 所以不能换成 DataStore / Flow 这类异步通道；其余两项也共用同一个 prefs 文件。
 *
 * ViewModel 挂在 Activity 上（Compose 里 `viewModel()` 默认取 Activity 的 ViewModelStore），
 * 首页的开关和 `MainActivity` 的启动逻辑拿到的是同一份配置。
 *
 * 注意 key 变更：旧的 `predictive_back_follow_v2`（语义是「要不要让系统播动画」）已废弃，
 * 新 key 是 [KEY_FORCE_PREDICTIVE_BACK]，旧值一律不再读取。
 */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val app: Application = application

    private val _forcePredictiveBackEnabled =
        MutableStateFlow(isForcePredictiveBackEnabled(application))

    /** 默认开启：规范的机器本来就有跟手动画，用户不需要先手动打开 */
    val forcePredictiveBackEnabled: StateFlow<Boolean> = _forcePredictiveBackEnabled.asStateFlow()

    private val _backAnimationStyle =
        MutableStateFlow(readBackAnimationStyle(prefs(application)))

    /** 返回方向的动画风格；默认 [BackAnimationStyle.ChatGptFade]。 */
    val backAnimationStyle: StateFlow<BackAnimationStyle> = _backAnimationStyle.asStateFlow()

    private val _flowBackgroundEnabled = MutableStateFlow(
        prefs(application).getBoolean(KEY_FLOW_BACKGROUND, true),
    )

    /** 是否用动态流光背景；默认开启，关掉即回到旧版极光渐变。 */
    val flowBackgroundEnabled: StateFlow<Boolean> = _flowBackgroundEnabled.asStateFlow()

    /**
     * 切换开关（只落盘 + 刷新状态）。
     *
     * 真正生效需要**重建界面**，那一步由 MainActivity 的回调完成，
     * 这里不做 recreate，避免 ViewModel 反过来操作 UI。
     */
    fun setForcePredictiveBack(enabled: Boolean) {
        prefs(app).edit { putBoolean(KEY_FORCE_PREDICTIVE_BACK, enabled) }
        _forcePredictiveBackEnabled.value = enabled
    }

    /**
     * 切换返回动画风格（只落盘 + 刷新状态）。
     *
     * 风格只是换一个 `NavTransition` 实例，下一次绘制就生效，**不需要 recreate**，
     * 所以这里同样不碰 UI。
     */
    fun setBackAnimationStyle(style: BackAnimationStyle) {
        prefs(app).edit { putString(KEY_BACK_ANIMATION_STYLE, style.name) }
        _backAnimationStyle.value = style
    }

    /**
     * 切换背景：只落盘 + 刷新状态。
     *
     * 背景实现是两种 Composable，状态一变就换一棵子树，下一次绘制即生效，不需要 recreate。
     */
    fun setFlowBackgroundEnabled(enabled: Boolean) {
        prefs(app).edit { putBoolean(KEY_FLOW_BACKGROUND, enabled) }
        _flowBackgroundEnabled.value = enabled
    }

    internal companion object {

        /** 三个设置共用同一个 prefs 文件。 */
        const val PREFS_NAME: String = "silk_settings"

        /**
         * 「预测性返回」开关：是否在荣耀/华为 ROM 上启用「冷启动首帧后 recreate + configChanges 保窗口」兼容模式。
         * 旧的 `predictive_back_follow_v2` 已废弃。
         */
        const val KEY_FORCE_PREDICTIVE_BACK: String = "force_predictive_back"

        /**
         * 返回动画风格。`_v2`：默认值从 Miuix 换成 ChatGPT 渐隐，
         * 换 key 让老版本存下的旧值（当时只是默认值，用户并没有主动选过）不再生效。
         */
        const val KEY_BACK_ANIMATION_STYLE: String = "back_animation_style_v2"

        /** 动态流光背景开关，默认 true。 */
        const val KEY_FLOW_BACKGROUND: String = "flow_background_v1"

        /** 同步读开关；`MainActivity.onCreate` 用它决定冷启动行为。 */
        fun isForcePredictiveBackEnabled(context: Context): Boolean =
            prefs(context).getBoolean(KEY_FORCE_PREDICTIVE_BACK, true)

        /** 读风格：任何异常值 / 老数据都回退到 [BackAnimationStyle.Miuix]。 */
        fun readBackAnimationStyle(prefs: SharedPreferences): BackAnimationStyle =
            BackAnimationStyle.fromName(prefs.getString(KEY_BACK_ANIMATION_STYLE, null))

        fun prefs(context: Context): SharedPreferences =
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
}
