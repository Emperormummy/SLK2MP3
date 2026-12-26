package com.emperormummy.silk.navigation

import com.emperormummy.silk.ui.navigation.Screen
import com.emperormummy.silk.ui.navigation.navigateSingleInstance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 回归测试：复现「预览 → 发送到解码 → 点击预览」重复压入 Preview 导致 NavDisplay 崩溃的问题。 */
class StackNavigationTest {

    @Test
    fun `decode to preview when preview already in stack pops back to existing preview instead of duplicating`() {
        val stack = mutableListOf(Screen.Home, Screen.Preview, Screen.Decode)
        navigateSingleInstance(stack, Screen.Preview)
        assertEquals(listOf(Screen.Home, Screen.Preview), stack)
        assertEquals(stack.size, stack.toSet().size)
    }

    @Test
    fun `preview to transcode when decode already in stack pops back to existing decode`() {
        val stack = mutableListOf(Screen.Home, Screen.Decode, Screen.Preview)
        navigateSingleInstance(stack, Screen.Decode)
        assertEquals(listOf(Screen.Home, Screen.Decode), stack)
        assertEquals(stack.size, stack.toSet().size)
    }

    @Test
    fun `repeated preview and transcode round trips never produce duplicate keys`() {
        val stack = mutableListOf(Screen.Home)
        repeat(50) {
            navigateSingleInstance(stack, Screen.Preview)
            navigateSingleInstance(stack, Screen.Decode)
            navigateSingleInstance(stack, Screen.Preview)
            navigateSingleInstance(stack, Screen.Decode)
            navigateSingleInstance(stack, Screen.Preview)
        }
        assertTrue(stack.contains(Screen.Home))
        assertEquals(stack.size, stack.toSet().size)
        assertTrue(stack.last() == Screen.Preview)
    }

    @Test
    fun `navigating to new screen pushes normally and same top target is no-op`() {
        val stack = mutableListOf(Screen.Home)
        navigateSingleInstance(stack, Screen.Encode)
        assertEquals(listOf(Screen.Home, Screen.Encode), stack)
        navigateSingleInstance(stack, Screen.Encode)
        assertEquals(listOf(Screen.Home, Screen.Encode), stack)
        navigateSingleInstance(stack, Screen.License)
        assertEquals(listOf(Screen.Home, Screen.Encode, Screen.License), stack)
    }
}
