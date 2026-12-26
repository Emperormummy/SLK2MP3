package com.emperormummy.silk.ui.components

import android.util.Log
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import top.yukonga.miuix.kmp.material.RuntimeShader
import top.yukonga.miuix.kmp.material.asBrush
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Miuix 官方示例里的动态流光背景（HyperOS 3 的 "bgEffect"）。
 *
 * 做法：一个 AGSL RuntimeShader 在屏幕空间里混合 4 个缓慢漂移的色点，再叠一层
 * Perlin 噪声做明暗起伏；颜色本身还会在 3 组调色板之间循环渐变，所以整体是
 * "大块柔光在缓慢流动"，而不是简单的线性渐变。
 *
 * 移植自 compose-miuix-ui 官方示例
 * `example/shared/src/commonMain/kotlin/component/effect/{OS3BgFrag,BgEffectPainter,BgEffectConfig}.kt`
 * （Apache-2.0）。这里只保留手机竖屏的一套参数，并把 UV 铺满整屏（原示例是按
 * "logo 区域"缩放到上半屏的）。
 *
 * 退化策略：RuntimeShader 不可用或编译失败（个别 ROM / GPU）时，自动回退到
 * 原来的极光渐变 + 三个径向光斑，保证任何设备都有背景、不会黑屏。
 */

/**
 * 环境背景动画限帧：色点漂移周期是 5~24 秒的低频运动，15fps 与 30/60fps 肉眼几乎无差，
 * 但背景每动一帧页面上所有玻璃模糊面板都要跟着重新模糊一次——把帧率减半以上能直接砍掉一半以上
 * 的着色器与模糊开销；同时生命周期不在 STARTED 之上（切后台/被完全覆盖）时暂停采样帧。
 */
private const val AMBIENT_BG_FPS = 15L

private suspend fun runAmbientClock(
    lifecycle: androidx.lifecycle.Lifecycle,
    onTime: (Float) -> Unit,
) {
    var lastEmit = 0L
    val minDeltaNanos = 1_000_000_000L / AMBIENT_BG_FPS
    while (currentCoroutineContext().isActive) {
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            delay(200L)
            continue
        }
        withFrameNanos { now ->
            if (now - lastEmit >= minDeltaNanos) {
                lastEmit = now
                onTime((now - FLOW_EPOCH_NANOS) / 1_000_000_000f)
            }
        }
    }
}

/** 暗色底色，与 `AppNav.kt` 里的 `AURORA_TOP_DARK` 同值（NavDisplay 的补缝色）。 */
private val BASE_DARK: Color = Color(0xFF070B12)

/** 亮色底色，与 `AppNav.kt` 里的 `AURORA_TOP_LIGHT` 同值。 */
private val BASE_LIGHT: Color = Color(0xFFEFF3FA)

private const val TRACE_TAG = "SilkFlowBg"

/**
 * 流光的**全局时间原点**（进程内唯一）。
 *
 * 每个页面、每个按钮如果各自用 `withFrameNanos { it }` 当起点，时钟就会各从 0 开始——
 * 于是"首页"和"解码页"的配色阶段不同，返回做交叉淡化时两页背景颜色对不上，
 * 看起来就是一层颜色在偏移（这也是之前"割裂感"的一部分）。
 *
 * 用同一个进程级原点后，同屏所有流光取到的是同一个 `now`，
 * 画出来必然是同相位的，淡化时只有内容在变、背景完全连续。
 */
private val FLOW_EPOCH_NANOS: Long = System.nanoTime()

/**
 * 是否使用动态流光背景。
 *
 * 由 `MainActivity` 按设置值提供；默认 `true`（流光），`false` 时回落到改造前的极光渐变。
 * 用 CompositionLocal 而不是逐层传参：所有页面都是通过 `GlassScaffold` 拿背景的，
 * 加参数会把 4 个屏幕的签名全部污染一遍。
 */
val LocalFlowBackgroundEnabled = compositionLocalOf { true }

/**
 * 动态流光背景。
 *
 * @param backdrop 交给 `miuix-blur` 录制的背景图层，[GlassPanel] 的模糊取的就是这一层
 * @param dark 是否深色主题（决定调色板与底色）
 */
@Composable
fun MiuixFlowLightBackground(
    backdrop: LayerBackdrop,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    val preset = remember(dark) { FlowPreset.os3Phone(dark) }
    val renderer = remember { FlowRenderer() }
    val shaderSupported = remember { isRuntimeShaderSupported() }

    // 用普通状态 + 逐帧写：只有 Canvas 的 draw 阶段读它，所以每帧只触发重绘、不触发重组
    var timeSec by remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (shaderSupported) {
        LaunchedEffect(lifecycle) {
            runAmbientClock(lifecycle) { t -> timeSec = t }
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .layerBackdrop(backdrop),
    ) {
        drawRect(if (dark) BASE_DARK else BASE_LIGHT)
        val rendered = shaderSupported && renderer.draw(this, preset, timeSec)
        // 着色器不可用时回退：用同一个时钟驱动，10 秒一个来回
        if (!rendered) drawAuroraFallback(dark = dark, phase = (sin(timeSec / 5f) + 1f) / 2f)
    }
}

/* -------------------------------------------------------------------------------------------
 * AGSL：HyperOS 3 背景流光
 * ----------------------------------------------------------------------------------------- */

private const val OS3_BG_FRAG = """
    uniform vec2 uResolution;
    uniform float uAnimTime;
    uniform vec4 uBound;
    uniform float uTranslateY;
    uniform vec3 uPoints[4];
    uniform vec2 uPointsAnim[4];
    uniform vec4 uColors[4];
    uniform float uAlphaMulti;
    uniform float uNoiseScale;
    uniform float uPointRadiusMulti;
    uniform float uSaturateOffset;
    uniform float uLightOffset;
    // 饱和度倍率：背景用 1.0（保持原样），按钮用 1.7~1.9 让"流光"更明显
    uniform float uSaturateBoost;

    vec3 rgb2hsv(vec3 c) {
        vec4 K = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
        vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
        vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
        float d = q.x - min(q.w, q.y);
        float e = 1.0e-10;
        return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);
    }

    vec3 hsv2rgb(vec3 c) {
        vec4 K = vec4(1.0, 2.0 / 3.0, 1.0 / 3.0, 3.0);
        vec3 p = abs(fract(c.xxx + K.xyz) * 6.0 - K.www);
        return c.z * mix(K.xxx, clamp(p - K.xxx, 0.0, 1.0), c.y);
    }

    float hash(vec2 p) {
        vec3 p3 = fract(vec3(p.xyx) * 0.13);
        p3 += dot(p3, p3.yzx + 3.333);
        return fract((p3.x + p3.y) * p3.z);
    }

    float perlin(vec2 x) {
        vec2 i = floor(x); vec2 f = fract(x);

        float a = hash(i); float b = hash(i + vec2(1.0, 0.0));
        float c = hash(i + vec2(0.0, 1.0)); float d = hash(i + vec2(1.0, 1.0));

        vec2 u = f * f * (3.0 - 2.0 * f);
        return mix(a, b, u.x) + (c - a) * u.y * (1.0 - u.x) + (d - b) * u.x * u.y;
    }

    float gradientNoise(in vec2 uv) {
        return fract(52.9829189 * fract(dot(uv, vec2(0.06711056, 0.00583715))));
    }

    vec4 main(vec2 fragCoord){
        vec2 vUv = fragCoord/uResolution;
        vUv.y = 1.0-vUv.y;
        vec2 uv = vUv;
        uv -= vec2(0., uTranslateY);
        uv.xy -= uBound.xy;
        uv.xy /= uBound.zw;

        vec4 color = vec4(0.0);
        float noiseValue = perlin(vUv * uNoiseScale + vec2(-uAnimTime, -uAnimTime));

        for (int i = 0; i < 4; i++){
            vec4 pointColor = uColors[i];
            pointColor.rgb *= pointColor.a;
            vec2 point = uPointsAnim[i];
            float rad = uPoints[i].z * uPointRadiusMulti;

            float d = distance(uv, point);
            float pct = smoothstep(rad, 0., d);
            color.rgb = mix(color.rgb, pointColor.rgb, pct);
            color.a = mix(color.a, pointColor.a, pct);
        }

        float oppositeNoise = smoothstep(0., 1., noiseValue);
        color.rgb /= color.a;
        vec3 hsv = rgb2hsv(color.rgb);
        hsv.y = clamp(hsv.y * uSaturateBoost, 0.0, 1.0);
        hsv.y = mix(hsv.y, 0.0, oppositeNoise * uSaturateOffset);
        color.rgb = hsv2rgb(hsv);
        color.rgb += oppositeNoise * uLightOffset;

        color.a = clamp(color.a, 0., 1.);
        color.a *= uAlphaMulti;

        color += (10.0 / 255.0) * gradientNoise(fragCoord.xy) - (5.0 / 255.0);
        return vec4(color.rgb * color.a, color.a);
    }
"""

/* -------------------------------------------------------------------------------------------
 * 参数与调色板（HyperOS 3 手机竖屏）
 * ----------------------------------------------------------------------------------------- */

/**
 * 一套流光参数。
 *
 * - [points]：4 个色点，每 3 个 float 一组 `(x, y, radius)`，坐标是 0..1 的屏幕归一化坐标；
 * - [colors1] / [colors2] / [colors3]：三组调色板，每组 4 个 `vec4(r, g, b, a)`；
 * - [colorInterpPeriod]：调色板切换周期（秒 × 0.5，与官方示例一致）；
 * - [pointOffset]：色点漂移幅度；
 * - [lightOffset] / [saturateOffset]：噪声带来的提亮 / 去饱和幅度。
 */
private class FlowPreset(
    val points: FloatArray,
    val colors1: FloatArray,
    val colors2: FloatArray,
    val colors3: FloatArray,
    val colorInterpPeriod: Float,
    val lightOffset: Float,
    val saturateOffset: Float,
    val pointOffset: Float,
) {
    /** 官方示例的循环顺序：colors2 → colors1 → colors2 → colors3 → colors2 … */
    fun colorsForCycleIndex(index: Int): FloatArray = when (((index % 4) + 4) % 4) {
        1 -> colors1
        3 -> colors3
        else -> colors2
    }

    companion object {
        fun os3Phone(dark: Boolean): FlowPreset = if (dark) OS3_PHONE_DARK else OS3_PHONE_LIGHT

        private val OS3_PHONE_LIGHT = FlowPreset(
            points = floatArrayOf(
                0.8f, 0.2f, 1.0f,
                0.8f, 0.9f, 1.0f,
                0.2f, 0.9f, 1.0f,
                0.2f, 0.2f, 1.0f,
            ),
            colors1 = floatArrayOf(
                1.0f, 0.9f, 0.94f, 1.0f,
                1.0f, 0.84f, 0.89f, 1.0f,
                0.97f, 0.73f, 0.82f, 1.0f,
                0.64f, 0.65f, 0.98f, 1.0f,
            ),
            colors2 = floatArrayOf(
                0.58f, 0.74f, 1.0f, 1.0f,
                1.0f, 0.9f, 0.93f, 1.0f,
                0.74f, 0.76f, 1.0f, 1.0f,
                0.97f, 0.77f, 0.84f, 1.0f,
            ),
            colors3 = floatArrayOf(
                0.98f, 0.86f, 0.9f, 1.0f,
                0.6f, 0.73f, 0.98f, 1.0f,
                0.92f, 0.93f, 1.0f, 1.0f,
                0.56f, 0.69f, 1.0f, 1.0f,
            ),
            colorInterpPeriod = 5.0f,
            lightOffset = 0.1f,
            saturateOffset = 0.2f,
            pointOffset = 0.2f,
        )

        private val OS3_PHONE_DARK = FlowPreset(
            points = floatArrayOf(
                0.8f, 0.2f, 1.0f,
                0.8f, 0.9f, 1.0f,
                0.2f, 0.9f, 1.0f,
                0.2f, 0.2f, 1.0f,
            ),
            colors1 = floatArrayOf(
                0.2f, 0.06f, 0.88f, 0.4f,
                0.3f, 0.14f, 0.55f, 0.5f,
                0.0f, 0.64f, 0.96f, 0.5f,
                0.11f, 0.16f, 0.83f, 0.4f,
            ),
            colors2 = floatArrayOf(
                0.07f, 0.15f, 0.79f, 0.5f,
                0.62f, 0.21f, 0.67f, 0.5f,
                0.06f, 0.25f, 0.84f, 0.5f,
                0.0f, 0.2f, 0.78f, 0.5f,
            ),
            colors3 = floatArrayOf(
                0.58f, 0.3f, 0.74f, 0.4f,
                0.27f, 0.18f, 0.6f, 0.5f,
                0.66f, 0.26f, 0.62f, 0.5f,
                0.12f, 0.16f, 0.7f, 0.6f,
            ),
            colorInterpPeriod = 8.0f,
            lightOffset = 0.0f,
            saturateOffset = 0.17f,
            pointOffset = 0.4f,
        )
    }
}

/* -------------------------------------------------------------------------------------------
 * 着色器渲染器
 * ----------------------------------------------------------------------------------------- */

private class FlowRenderer(
    /** 色点透明度的整体倍率：深色主题的调色板本身偏透，按钮上要乘大一点才够艳 */
    private val alphaMulti: Float = 1f,
    /** 饱和度倍率：背景保持 1.0，按钮传 1.25~1.8 让四团色光更分明 */
    private val saturateBoost: Float = 1f,
) {

    private var shader: RuntimeShader? = null
    private var brush: ShaderBrush? = null
    private var failed = false
    private var appliedPreset: FlowPreset? = null

    private val resolution = FloatArray(2)
    private val pointsAnim = FloatArray(8)
    private val colorsBuffer = FloatArray(16)

    /**
     * 画一帧。返回 false 表示着色器不可用，调用方应回退到渐变背景。
     *
     * 整帧包在 runCatching 里：uniform 名字/长度不匹配、ROM 的 AGSL 实现有差异等，
     * 都会在**绘制时**才抛（构造时不抛），不兜住就会每帧崩一次。
     */
    fun draw(scope: DrawScope, preset: FlowPreset, timeSec: Float): Boolean {
        if (failed) return false
        return runCatching { drawFrame(scope, preset, timeSec) }.getOrElse { error ->
            Log.w(TRACE_TAG, "流光着色器绘制失败，回退到极光渐变", error)
            failed = true
            false
        }
    }

    private fun drawFrame(scope: DrawScope, preset: FlowPreset, timeSec: Float): Boolean {
        val shader = ensureShader() ?: return false
        val brush = brush ?: return false

        resolution[0] = scope.size.width
        resolution[1] = scope.size.height
        shader.setFloatUniform("uResolution", resolution)
        shader.setFloatUniform("uAnimTime", timeSec)

        // 调色板 / 色点 / 噪声系数只在主题切换时变，不必每帧重设
        if (appliedPreset !== preset) {
            shader.setFloatUniform("uPoints", preset.points)
            shader.setFloatUniform("uLightOffset", preset.lightOffset)
            shader.setFloatUniform("uSaturateOffset", preset.saturateOffset)
            appliedPreset = preset
        }

        // 4 个色点随时间做低频漂移（与官方示例同一公式）
        val offset = preset.pointOffset
        for (i in 0 until 4) {
            val srcX = preset.points[i * 3]
            val srcY = preset.points[i * 3 + 1]
            val animX = srcX + sin(timeSec + srcY) * offset
            val animY = srcY + cos(timeSec + animX) * offset
            pointsAnim[i * 2] = animX
            pointsAnim[i * 2 + 1] = animY
        }
        shader.setFloatUniform("uPointsAnim", pointsAnim)

        // 三组调色板之间循环渐变：官方用 spring 逐段收敛，这里用 smoothstep 近似
        val stage = timeSec / (preset.colorInterpPeriod * 0.5f)
        val base = floor(stage).toInt()
        val raw = (stage - base).coerceIn(0f, 1f)
        val fraction = raw * raw * (3f - 2f * raw)
        val start = preset.colorsForCycleIndex(base)
        val end = preset.colorsForCycleIndex(base + 1)
        for (i in 0 until 16) {
            colorsBuffer[i] = start[i] + (end[i] - start[i]) * fraction
        }
        shader.setFloatUniform("uColors", colorsBuffer)

        scope.drawRect(brush)
        return true
    }

    /**
     * 提前把着色器编译好。
     *
     * `android.graphics.RuntimeShader` 的首次编译发生在第一次 draw 里；对页面背景来说那只是
     * 进入页面，而对「补背景」来说正好卡在返回手势的第一帧，会掉一帧。调用方在页面空闲时先
     * 预热一下即可，失败也无所谓（[ensureShader] 会记住 failed 并回退）。
     */
    fun warmUp() {
        if (!failed) ensureShader()
    }

    private fun ensureShader(): RuntimeShader? {
        shader?.let { return it }
        if (failed) return null
        return runCatching {
            RuntimeShader(OS3_BG_FRAG).also { shader ->
                // 铺满整屏：不做偏移、不缩放；其余是官方示例里的固定值
                shader.setFloatUniform("uBound", floatArrayOf(0f, 0f, 1f, 1f))
                shader.setFloatUniform("uTranslateY", 0f)
                shader.setFloatUniform("uNoiseScale", 1.5f)
                shader.setFloatUniform("uPointRadiusMulti", 1f)
                shader.setFloatUniform("uAlphaMulti", alphaMulti)
                shader.setFloatUniform("uSaturateBoost", saturateBoost)
                this.shader = shader
                brush = shader.asBrush()
            }
        }.getOrElse { error ->
            // 个别 ROM / GPU 编译 AGSL 失败：静默降级，不崩、不黑屏
            Log.w(TRACE_TAG, "RuntimeShader 不可用，回退到极光渐变", error)
            failed = true
            null
        }
    }
}

/**
 * 把同一套流光铺进**任意尺寸的矩形**（开始解码/编码按钮、徽标等），
 * 可选再套一圈彩虹渐变描边。
 *
 * 和背景共用同一个 AGSL 着色器与调色板，但为了"看得出来是流光"，这里对同一份调色板
 * 做了两处加强（背景仍然是原样，不受影响）：
 * - `alphaMulti`：深色主题的色点本身是 0.4~0.6 透明度，乘 1.9 后接近不透明才够艳；
 * - `saturateBoost`：把 HSV 的饱和度乘上去（浅色主题 1.75 / 深色 1.25），
 *   否则浅色主题那套粉彩色压在按钮上几乎和白底一样。
 *
 * 其它细节：
 * - 时钟用 `withFrameNanos` 限到 30fps，且只写一个 `mutableFloatStateOf`；
 *   `drawWithContent` 里读它 → 每帧只失效绘制，不触发重组。
 * - 节点尺寸变化（横屏等）不用重建着色器：`uResolution` 每帧都按当前 `size` 重新写。
 * - 着色器不可用（AGSL 编译失败 / 老 ROM）时自动回落到静态极光渐变，按钮不会变空白。
 *
 * @param dark 深色主题用深色调色板，浅色用粉彩（和页面背景同一套）
 * @param enabled 传 false 时完全不挂载（例如按钮禁用态），连时钟都不跑
 * @param highlightBorder 是否画一圈彩虹渐变描边（选完文件后给主操作加个"可以点了"的提示）
 */
@Composable
fun Modifier.flowLightSurface(
    dark: Boolean,
    enabled: Boolean = true,
    highlightBorder: Boolean = false,
    /** 描边圆角，必须和外面 `clip()` 用的圆角一致，否则会被裁掉四个角 */
    borderCornerRadius: Dp = 16.dp,
): Modifier {
    if (!enabled) return this

    val preset = remember(dark) { FlowPreset.os3Phone(dark) }
    // 按钮用的渲染器：同一份调色板，透明度和饱和度都往上提，避免"看不出是流光"
    val renderer = remember(dark) {
        FlowRenderer(
            alphaMulti = if (dark) 1.9f else 1f,
            saturateBoost = if (dark) 1.25f else 1.75f,
        )
    }
    val shaderSupported = remember { isRuntimeShaderSupported() }

    var timeSec by remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (shaderSupported) {
        LaunchedEffect(lifecycle) {
            runAmbientClock(lifecycle) { t -> timeSec = t }
        }
    }

    return this.drawWithContent {
        // ① 背景：流光（或兜底渐变）
        drawRect(if (dark) BASE_DARK else BASE_LIGHT)
        val rendered = shaderSupported && renderer.draw(this, preset, timeSec)
        if (!rendered) drawAuroraFallback(dark = dark, phase = (sin(timeSec / 5f) + 1f) / 2f)

        // ② 内容（文字、按压水波纹）
        drawContent()

        // ③ 彩虹描边：和背景同一个时钟，约 6 秒转一圈。
        //
        // 注意不能包一层 `rotate(deg) { }`——那是旋转整块画布，矩形会跟着歪掉。
        // 这里改成在色环上按相位重新采样（相当于把渐变本身转过去），
        // 几何始终是正的圆角矩形。
        if (highlightBorder) {
            val strokePx = 2.dp.toPx()
            val inset = strokePx / 2f
            drawRoundRect(
                brush = Brush.sweepGradient(rainbowRing(phase = (timeSec * 0.16f) % 1f)),
                topLeft = Offset(inset, inset),
                size = Size(
                    (size.width - strokePx).coerceAtLeast(0f),
                    (size.height - strokePx).coerceAtLeast(0f),
                ),
                cornerRadius = CornerRadius(
                    (borderCornerRadius.toPx() - inset).coerceAtLeast(0f),
                ),
                style = Stroke(width = strokePx),
            )
        }
    }
}

/**
 * 在彩虹色环上等距采样 [stops] 个颜色，并整体转过 [phase]（0..1 = 一整圈）。
 *
 * sweep 渐变本身没有"旋转"参数，所以只能把色环按相位重新采样一遍——
 * 这样画出来的几何仍是正的圆角矩形，只有颜色在流动。
 */
private fun rainbowRing(phase: Float, stops: Int = 32): List<Color> {
    val palette = RAINBOW_COLORS
    val segments = palette.size - 1 // 首尾同色，实际有效段数少一
    return List(stops) { i ->
        val p = ((i.toFloat() / stops) + phase) % 1f
        val pos = p * segments
        val index = pos.toInt().coerceAtMost(segments - 1)
        lerp(palette[index], palette[index + 1], pos - index)
    }
}

/** 彩虹描边的色环：首尾同色，sweep 渐变才接得上。 */
private val RAINBOW_COLORS: List<Color> = listOf(
    Color(0xFFFF5E7A),
    Color(0xFFFFB74D),
    Color(0xFFFFE066),
    Color(0xFF6EE7B7),
    Color(0xFF4FC3F7),
    Color(0xFF8B7CFF),
    Color(0xFFFF5E7A),
)

/* -------------------------------------------------------------------------------------------
 * 兜底：改造前的极光渐变（着色器不可用时才会画到）
 * ----------------------------------------------------------------------------------------- */

private fun DrawScope.drawAuroraFallback(dark: Boolean, phase: Float) {
    val top = if (dark) Color(0xFF070B12) else Color(0xFFEFF3FA)
    val bottom = if (dark) Color(0xFF0B1220) else Color(0xFFF9FBFF)
    val blobA = if (dark) Color(0xFF1C4FD8) else Color(0xFF7FA8FF)
    val blobB = if (dark) Color(0xFF6E2BF2) else Color(0xFFC2A6FF)
    val blobC = if (dark) Color(0xFF0E7C86) else Color(0xFF7FE3DA)

    drawRect(Brush.verticalGradient(listOf(top, bottom)))

    val w = size.width
    val h = size.height

    fun blob(center: Offset, radius: Float, color: Color, alpha: Float) {
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(color.copy(alpha = alpha), Color.Transparent),
                center = center,
                radius = radius,
            ),
            radius = radius,
            center = center,
        )
    }

    blob(
        center = Offset(w * (0.18f + 0.12f * phase), h * (0.12f + 0.05f * phase)),
        radius = w * 0.85f,
        color = blobA,
        alpha = if (dark) 0.55f else 0.45f,
    )
    blob(
        center = Offset(w * (0.92f - 0.18f * phase), h * (0.34f + 0.08f * phase)),
        radius = w * 0.75f,
        color = blobB,
        alpha = if (dark) 0.42f else 0.35f,
    )
    blob(
        center = Offset(w * (0.35f + 0.22f * phase), h * (0.86f - 0.06f * phase)),
        radius = w * 0.9f,
        color = blobC,
        alpha = if (dark) 0.30f else 0.28f,
    )
}

/**
 * 改造前的极光渐变背景（设置里关掉「动态流光背景」时用）。
 *
 * 视觉与 0.9.5 之前完全一致：竖向渐变 + 三个缓慢漂移的径向光斑，24 秒一个来回。
 */
@Composable
fun LegacyAuroraBackground(
    backdrop: LayerBackdrop,
    dark: Boolean,
    modifier: Modifier = Modifier,
) {
    var timeSec by remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // 原来这里是每帧都写 timeSec（高刷屏 90/120fps 全屏径向渐变重绘！），统一收敛到环境时钟限帧
    LaunchedEffect(lifecycle) {
        runAmbientClock(lifecycle) { t -> timeSec = t }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .layerBackdrop(backdrop),
    ) {
        // 三角波：0 → 1 → 0，对应原来的 RepeatMode.Reverse
        val cycle = timeSec / 24f
        val phase = abs(2f * (cycle - floor(cycle + 0.5f)))
        drawAuroraFallback(dark = dark, phase = phase)
    }
}

/* -------------------------------------------------------------------------------------------
 * 转场用的「补背景」：把一整屏背景画进任意 DrawScope
 * ----------------------------------------------------------------------------------------- */

/**
 * 补背景专用渲染器（单例）。
 *
 * 只在返回手势期间用，没必要每个 entry 一份；`lazy` 保证着色器只编译一次。
 */
private val coverRenderer: FlowRenderer by lazy(LazyThreadSafetyMode.NONE) { FlowRenderer() }

/** `isRuntimeShaderSupported()` 会读系统能力，不该每帧调一次，缓存到进程级。 */
private val coverShaderSupported: Boolean by lazy(LazyThreadSafetyMode.NONE) {
    isRuntimeShaderSupported()
}

/** saveLayer 用的 Paint，转场期间每帧复用，避免一帧一个对象。 */
private val coverLayerPaint: Paint = Paint()

/**
 * 把「和页面背景完全一致」的一整屏背景画到当前 DrawScope。
 *
 * 用途：ChatGPT 渐隐转场的中间空档。原来那里压的是一块纯黑/纯白（看着像屏幕中间夹了
 * 一块黑屏，和背后的流光断开了）；改成这块补背景之后，空档处露出来的就是同配色、
 * 同相位的流光，观感是「二级页溶进背景，一级页再从背景里浮现」。
 *
 * 三个分支必须和页面背景的绘制一一对应，否则拼缝处会「对不上」：
 * - 流光开启且着色器可用 → 同一套 AGSL 着色器、同一份调色板、同一个 [FLOW_EPOCH_NANOS]；
 * - 流光开启但着色器编译失败 → [drawAuroraFallback] + `sin(t / 5)` 相位（同
 *   [MiuixFlowLightBackground] 的兜底）；
 * - 流光关闭（极光渐变）→ [drawAuroraFallback] + 24 秒三角波相位（同 [LegacyAuroraBackground]）。
 *
 * 时钟直接取 `System.nanoTime()`：这里本来就在绘制阶段、每帧都要重画；页面那边是
 * `withFrameNanos` 且限到 30fps，两者最多差一个帧间隔，而色点漂移是秒级的，看不出来。
 *
 * @param alpha 整块的不透明度。小于 1 时走 saveLayer：只有「整块一起淡」才能让下面那页
 *   循序渐进地透出来；否则底色不透明、只有流光变淡，会变成一层灰蒙蒙的膜。
 */
fun DrawScope.drawSilkBackgroundCover(
    dark: Boolean,
    flowEnabled: Boolean,
    alpha: Float,
) {
    if (alpha <= 0.001f) return
    val timeSec = (System.nanoTime() - FLOW_EPOCH_NANOS) / 1_000_000_000f
    if (alpha >= 0.999f) {
        drawCoverFrame(dark = dark, flowEnabled = flowEnabled, timeSec = timeSec)
        return
    }
    coverLayerPaint.alpha = alpha
    drawIntoCanvas { canvas ->
        canvas.saveLayer(Rect(Offset.Zero, size), coverLayerPaint)
        drawCoverFrame(dark = dark, flowEnabled = flowEnabled, timeSec = timeSec)
        canvas.restore()
    }
}

/**
 * 预热「补背景」用的着色器。
 *
 * 首次编译发生在第一帧 draw 里，对页面背景来说只是进入页面，但对补背景来说正好是返回手势的
 * 第一帧（会掉帧）。转场构造时/页面空闲时先调一次即可。
 */
fun warmUpSilkBackgroundCover() {
    if (!coverShaderSupported) return
    coverRenderer.warmUp()
}

/** 真正画一帧背景（不透明）。三条路径与页面背景一一对应，见 [drawSilkBackgroundCover]。 */
private fun DrawScope.drawCoverFrame(dark: Boolean, flowEnabled: Boolean, timeSec: Float) {
    /*
     * 和页面背景（MiuixFlowLightBackground）一样，**先铺一层不透明底色**再叠着色器。
     *
     * 这一步不能省：着色器输出的 alpha 就是色点的 alpha，深色调色板只有 0.4~0.6，
     * 少了底色这块补背景就是半透明的——夜间模式会把一级页直接透出来（白天调色板 alpha
     * 是 1.0，所以只有夜间才看得出来）。
     */
    drawRect(if (dark) BASE_DARK else BASE_LIGHT)
    if (flowEnabled &&
        coverShaderSupported &&
        coverRenderer.draw(this, FlowPreset.os3Phone(dark), timeSec)
    ) {
        return
    }
    val phase = if (flowEnabled) {
        // 与 MiuixFlowLightBackground 的兜底同相位
        (sin(timeSec / 5f) + 1f) / 2f
    } else {
        // 与 LegacyAuroraBackground 同相位：24 秒三角波
        val cycle = timeSec / 24f
        abs(2f * (cycle - floor(cycle + 0.5f)))
    }
    drawAuroraFallback(dark = dark, phase = phase)
}
