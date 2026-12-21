package com.ashcrest.omni.core.transfer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 附近设备类型识别。
 *
 * 只关心「列表里显示哪个图标」；识别错误不影响安全（信任仍由 TLS 指纹核对）。
 */
class PeerDeviceKindTest {

    @Test
    fun explicitKindWins() {
        assertEquals(PeerDeviceKind.COMPUTER, classifyPeerDevice("随便什么", "computer"))
        assertEquals(PeerDeviceKind.TABLET, classifyPeerDevice("Omni Android", "tablet"))
        assertEquals(PeerDeviceKind.IPHONE, classifyPeerDevice("x", "ios"))
    }

    @Test
    fun flipPhoneIsDetectedBeforePhone() {
        // 「Fold」必须优先于普通手机判定，否则折叠屏会被当成普通手机
        assertEquals(PeerDeviceKind.FLIP_PHONE, classifyPeerDevice("Galaxy Z Flip5"))
        assertEquals(PeerDeviceKind.FLIP_PHONE, classifyPeerDevice("Xiaomi MIX Fold 3"))
        assertEquals(PeerDeviceKind.FLIP_PHONE, classifyPeerDevice("小折叠屏"))
    }

    @Test
    fun iphoneAndIpad() {
        assertEquals(PeerDeviceKind.IPHONE, classifyPeerDevice("iPhone 15 Pro"))
        assertEquals(PeerDeviceKind.TABLET, classifyPeerDevice("iPad Air"))
    }

    @Test
    fun computerNames() {
        assertEquals(PeerDeviceKind.COMPUTER, classifyPeerDevice("MacBook Pro"))
        assertEquals(PeerDeviceKind.COMPUTER, classifyPeerDevice("DESKTOP-ABCDEF"))
        assertEquals(PeerDeviceKind.COMPUTER, classifyPeerDevice("Windows PC"))
        assertEquals(PeerDeviceKind.COMPUTER, classifyPeerDevice("我的电脑"))
    }

    @Test
    fun tabletNames() {
        assertEquals(PeerDeviceKind.TABLET, classifyPeerDevice("Xiaomi Pad 6"))
        assertEquals(PeerDeviceKind.TABLET, classifyPeerDevice("Galaxy Tab S9"))
        assertEquals(PeerDeviceKind.TABLET, classifyPeerDevice("平板"))
    }

    @Test
    fun phoneNames() {
        assertEquals(PeerDeviceKind.PHONE, classifyPeerDevice("REDMI K60 Pro"))
        assertEquals(PeerDeviceKind.PHONE, classifyPeerDevice("Pixel 8"))
        assertEquals(PeerDeviceKind.PHONE, classifyPeerDevice("Omni Android"))
    }

    @Test
    fun unknownIsNotListed() {
        val kind = classifyPeerDevice("HP LaserJet 1020")
        assertEquals(PeerDeviceKind.UNKNOWN, kind)
        assertFalse(kind.isListed)
    }

    @Test
    fun knownKindsAreListed() {
        listOf(
            PeerDeviceKind.PHONE,
            PeerDeviceKind.FLIP_PHONE,
            PeerDeviceKind.IPHONE,
            PeerDeviceKind.TABLET,
            PeerDeviceKind.COMPUTER,
        ).forEach { assertTrue(it.name, it.isListed) }
    }
}
