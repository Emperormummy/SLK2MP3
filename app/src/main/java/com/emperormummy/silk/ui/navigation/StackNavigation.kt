package com.emperormummy.silk.ui.navigation

/**
 * 单实例栈导航（纯函数/纯列表操作，不依赖 Android / Miuix，便于 JVM 单测）。
 *
 * Miuix `NavDisplay` 在 reconcile 阶段强制要求 backStack 中每个 `contentKey` 唯一，
 * 重复直接抛 `IllegalArgumentException("Duplicate contentKey on the back stack...")`。
 * 因此跳转目标页时规则如下：
 * - 目标已在栈顶：什么都不做；
 * - 目标已存在于栈内（例如 `[Home, Preview, Decode]` 再跳 `Preview`）：
 *   pop 掉它上面的所有页面，回到已存在的那个实例（栈变为 `[Home, Preview]`），
 *   既不会抛重复 key 异常，返回行为也符合「回到刚才那一页」的直觉；
 * - 目标不在栈内：正常 `add` 压栈。
 *
 * 复杂度：O(栈深度)（导航栈通常只有 1~3 层）。
 */
fun <T> navigateSingleInstance(stack: MutableList<T>, target: T) {
    if (stack.isNotEmpty() && stack.last() == target) return
    val existingIndex = stack.indexOfLast { it == target }
    if (existingIndex >= 0) {
        while (stack.size - 1 > existingIndex) {
            stack.removeAt(stack.lastIndex)
        }
    } else {
        stack.add(target)
    }
}
