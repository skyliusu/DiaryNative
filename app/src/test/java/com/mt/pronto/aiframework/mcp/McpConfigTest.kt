package com.mt.pronto.aiframework.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * McpConfig 契约测试：融合自独立工程的 ServerConfig 语义。
 *
 * 保留下来的两条核心约定正是这里守的东西——
 * 1) 分层覆盖：设置项作底，调试参数只覆盖显式给出的键；
 * 2) 取值校验：非法端口在构造期就抛，不留到绑定 socket 时才炸。
 */
class McpConfigTest {

    @Test
    fun defaultsMatchAppSettingsPage() {
        val config = McpConfig()
        assertEquals(8711, config.httpPort)
        assertEquals("/mcp", config.httpPath)
        assertEquals("127.0.0.1", config.httpHost)
        assertNull(config.lanEndpoint)
        assertTrue(config.instructions.isNotBlank())
    }

    @Test
    fun allowLanSwitchesHostAndExposesLanEndpoint() {
        val config = McpConfig(allowLan = true)
        assertEquals("0.0.0.0", config.httpHost)
        assertTrue(config.lanEndpoint!!.endsWith(":8711/mcp"))
        assertEquals("http://127.0.0.1:8711/mcp", config.loopbackEndpoint)
    }

    @Test
    fun parseArgsSupportsBothForms() {
        val args = McpConfig.parseArgs(arrayOf("--port=9000", "--path", "/custom", "--allow-lan"))
        assertEquals("9000", args["port"])
        assertEquals("/custom", args["path"])
        assertEquals("true", args["allow-lan"])
    }

    @Test
    fun argsOnlyOverrideKeysActuallyProvided() {
        val base = McpConfig(httpPort = 8711, httpPath = "/mcp", serverName = "from-settings")
        val merged = McpConfig.of(base, mapOf("port" to "9100"))
        assertEquals(9100, merged.httpPort)
        // 未出现的键必须保持设置页的值，不能被默认值冲掉
        assertEquals("/mcp", merged.httpPath)
        assertEquals("from-settings", merged.serverName)
    }

    @Test
    fun unknownArgsAreIgnored() {
        val merged = McpConfig.fromArgs(arrayOf("--bogus=1", "--port=9200"))
        assertEquals(9200, merged.httpPort)
        assertEquals(McpConfig.DEFAULT_SERVER_NAME, merged.serverName)
    }

    @Test
    fun invalidPortIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            McpConfig.of(McpConfig(), mapOf("port" to "70000"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            McpConfig.of(McpConfig(), mapOf("port" to "not-a-number"))
        }
    }

    @Test
    fun normalizedClampsPortAndFixesPath() {
        assertEquals(1024, McpConfig(httpPort = 80).normalized().httpPort)
        assertEquals(65535, McpConfig(httpPort = 99_999).normalized().httpPort)
        assertEquals("/mcp", McpConfig(httpPath = "mcp").normalized().httpPath)
        assertEquals("/mcp", McpConfig(httpPath = "/mcp/").normalized().httpPath)
        assertEquals("/", McpConfig(httpPath = "/").normalized().httpPath)
    }

    @Test
    fun blankNameFallsBackToDefault() {
        assertEquals(McpConfig.DEFAULT_SERVER_NAME, McpConfig(serverName = "  ").normalized().serverName)
    }

    @Test
    fun logLevelParsingIsCaseInsensitiveWithWarnFallback() {
        assertEquals(McpConfig.LogLevel.DEBUG, McpConfig.logLevelOf("DEBUG"))
        assertEquals(McpConfig.LogLevel.INFO, McpConfig.logLevelOf(" info "))
        assertEquals(McpConfig.LogLevel.OFF, McpConfig.logLevelOf("off"))
        assertEquals(McpConfig.LogLevel.WARN, McpConfig.logLevelOf("noise"))
    }
}
