// SPDX-License-Identifier: GPL-3.0-or-later
package dev.dsh.onetunnel

import org.junit.Assert.*
import org.junit.Test

class ActivityUpdateTest {
    private fun release(version: String) = """
        {"tag_name":"v$version","prerelease":${version.endsWith("-alpha")},"assets":[
        {"name":"OneTunnel-$version-arm64.apk","digest":"sha256:${"a".repeat(64)}","size":123,
         "browser_download_url":"https://github.com/0use-TE/OneTunnel/releases/download/v$version/OneTunnel-$version-arm64.apk"}]}
    """.trimIndent()

    @Test fun selectChannelsAndIgnoreOlder() {
        val stable = release("0.4.0")
        val preview = release("0.4.1-alpha")
        assertEquals("0.4.0", selectRelease(stable, false, "0.3.23-alpha")?.version)
        assertNull(selectRelease(preview, false, "0.4.0"))
        assertNull(selectRelease(stable, false, "0.4.0"))
        assertEquals("0.4.1-alpha", selectRelease("[$preview,$stable]", true, "0.3.0")?.version)
    }

    @Test fun rejectUnexpectedAsset() {
        val stable = release("0.4.0")
        assertThrows(IllegalArgumentException::class.java) {
            selectRelease(stable.replace("github.com", "example.org"), false, "0.3.0")
        }
        assertThrows(IllegalArgumentException::class.java) {
            selectRelease(stable.replace("a".repeat(64), "1234"), false, "0.3.0")
        }
    }

    @Test fun stablePromotesSameAlpha() {
        assertTrue(newerVersion("0.4.0", "0.4.0-alpha"))
        assertFalse(newerVersion("0.4.0-alpha", "0.4.0"))
        assertFalse(newerVersion("0.4.0", "0.4.0"))
    }
    @Test fun compareNumbersNotStrings() {
        assertTrue(newerVersion("0.10.0", "0.9.999"))
        assertTrue(newerVersion("0.4.1-alpha", "0.4.0"))
        assertFalse(newerVersion("0.3.99", "0.4.0"))
        assertFalse(newerVersion("0.4.1/other", "0.4.0"))
        assertFalse(newerVersion("99999999999999.0.0", "0.4.0"))
    }
    @Test fun classifyAdapterType() {
        assertEquals("直连", routeLabel("Direct"))
        assertEquals("代理", routeLabel("Vless"))
        assertEquals("WG", routeLabel("WireGuard"))
        assertEquals("TS", routeLabel("Tailscale"))
        assertEquals("未知", routeLabel(""))
    }
    @Test fun formatCounters() {
        assertEquals("0 B", trafficSize(0))
        assertEquals("1.5 KB", trafficSize(1536))
        assertEquals("4.0 GB", trafficSize(4294967296))
    }
}
