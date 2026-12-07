package com.mt.pronto.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [NativeBridge] 的契约测试（跑在桌面 JVM 上）。
 *
 * 桌面 JVM 没有 `libpronto_core.so`，所以这里验证的是**降级路径**：
 * 加载失败必须静默，调用方拿到 null 而不是 UnsatisfiedLinkError。
 * 真正的 JNI 往返在真机/模拟器上验证（P0 验收项，见 docs/rust/PLAN.md §6）。
 */
class NativeBridgeTest {

    @Test
    fun `library is unavailable on desktop jvm and never throws`() {
        assertFalse("桌面 JVM 上不应加载到 Android 版 .so", NativeBridge.available)
        assertNull(NativeBridge.pingOrNull("desktop"))
        // 幂等：未加载时也允许调用，不能抛
        NativeBridge.ensureLogging()
    }
}
