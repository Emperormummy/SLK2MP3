package com.emperormummy.silk.ui.navigation

/**
 * 侧滑「预测性返回」的动画风格。
 *
 * 前两项是本项目自己的（Miuix 默认 + 之前按 ChatGPT 规格做的渐隐），
 * 其余 19 项对齐 AppShare 5.1.5（`NavAnimationType` 枚举）里的自定义预测返回效果：
 * 名称与说明取自它的设置页，几何按每条说明在 [top.yukonga.miuix.kmp.nav.transition.NavTransition]
 * 里重新实现（AppShare 的代码被 R8 混淆，无法直接移植它的字节码）。
 *
 * 所有风格**只作用于返回方向**，前进（push）统一沿用 Miuix 默认的横滑，
 * 这样切换风格不会改变进入页面的观感。
 *
 * @param label 二级菜单里显示的名字
 * @param description 二级菜单里显示的一句话说明
 */
enum class BackAnimationStyle(
    val label: String,
    val description: String,
) {

    /** miuix 预设：整屏横滑 + 下层 1/4 屏视差 + 10% 压暗 + 系统圆角。 */
    Miuix("Miuix 默认", "整屏滑出，下层视差压暗"),

    /**
     * 侧滑返回：二级页跟着手指往侧面滑出，同时溶进背景（约 1/3 屏处完全看不见）；
     * 中间那块是**和背景同一套、同相位的流光**（不是黑屏），
     * 一级页再从这块流光里浮现出来。
     */
    ChatGptFade("ChatGPT 渐隐", "二级页侧移并溶进流光，一级页再从流光里浮现"),

    /** 经典左右滑动：两页一起走，整屏宽。 */
    SlideHorizontal("水平滑动", "经典左右滑动效果"),

    /** 上下滑动：纵向整屏。 */
    SlideVertical("垂直滑动", "上下滑动效果"),

    /** 纯淡入淡出，没有位移。 */
    Fade("渐隐渐现", "纯淡入淡出效果"),

    /** Material fade through：旧页放大淡出，新页从 0.92 放大淡入。 */
    FadeThrough("淡穿", "Material Design 淡穿效果"),

    /** 缩放进 / 放大出：旧页缩小淡出，新页从 0.8 放大到 1。 */
    Scale("缩放", "缩小进入/放大退出"),

    /** 缩放 + 淡入淡出：旧页轻微缩小淡出，新页从 1.1 缩回 1。 */
    ScaleFade("缩放渐隐", "缩放配合淡入淡出"),

    /** 滑动 + 淡入淡出：小幅滑动 + 交叉淡化。 */
    SlideFade("滑动渐隐", "滑动配合淡入淡出"),

    /** 滑动 + 轻微缩放。 */
    SlideScale("滑动缩放", "滑动配合轻微缩放"),

    /** 水平滑动 + 欠阻尼弹簧，松手后带一次回弹。 */
    Elastic("弹性", "带弹性回弹效果"),

    /** 滑动缩放 + 更明显的弹簧回弹。 */
    Bounce("弹跳", "弹跳进入效果"),

    /** Material shared axis X：两页各偏移 30% 屏宽 + 交叉淡化。 */
    SharedAxisX("共享X轴", "Material 共享X轴动画"),

    /** Material shared axis Y：纵向 30% 屏高 + 交叉淡化。 */
    SharedAxisY("共享Y轴", "Material 共享Y轴动画"),

    /** Material shared axis Z：旧页放大淡出，新页从 0.8 放大淡入。 */
    SharedAxisZ("共享Z轴", "Material 共享Z轴（缩放+淡入）"),

    /** 旧页慢、 新页快：离场页只走 30%，揭开页整屏从左侧追上来。 */
    Parallax("视差滑动", "旧页面慢速移出，新页面快速进入"),

    /** 旧页缩小后退并压暗，新页从放大状态回到正常。 */
    Depth("深度缩放", "旧页面缩小后退，新页面从大到正常"),

    /** 抽屉：离场页整屏滑走，下层保持不动。 */
    Drawer("抽屉式", "新页面覆盖滑入，旧页面不动"),

    /** iOS：离场页整屏滑走，下层 30% 视差跟进并轻微压暗。 */
    IosStyle("iOS 风格", "仿 iOS 原生导航动画"),

    /** 3D 翻转：绕 Y 轴翻走 / 翻入。 */
    Flip("翻转", "3D 翻转效果"),

    /** 无过渡：拖动时画面不动，松手后直接切换。 */
    None("无动画", "立即切换，无过渡效果"),
    ;

    companion object {

        /** 兼容旧版本存下来的名字；任何非法值都回退到 [Miuix]。 */
        /** 默认 [ChatGptFade]：没存过 / 存的名字已经不认识了都落回它。 */
        fun fromName(name: String?): BackAnimationStyle =
            if (name == null) {
                ChatGptFade
            } else {
                runCatching { valueOf(name) }.getOrDefault(ChatGptFade)
            }
    }
}
