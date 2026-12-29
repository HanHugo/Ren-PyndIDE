package com.renpy.mobile.core.project

import org.junit.Assert.*
import org.junit.Test

class SharedPrefsXmlCodecTest {
    @Test
    fun parsesAllSupportedTypesAndUnicode() {
        val xml = """<?xml version="1.0" encoding="utf-8" standalone="yes" ?>
<map>
    <int name="dbg_fab_icon" value="2" />
    <int name="dbg_bg_alpha" value="75" />
    <boolean name="dbg_follow_theme" value="false" />
    <long name="stamp" value="1710000000123" />
    <float name="scale" value="0.86" />
    <string name="dbg_icon_path">/data/user/0/图标.png</string>
    <string name="empty"></string>
</map>"""
        val m = SharedPrefsXmlCodec.parse(xml)
        assertEquals(2, m["dbg_fab_icon"])
        assertEquals(75, m["dbg_bg_alpha"])
        assertEquals(false, m["dbg_follow_theme"])
        assertEquals(1710000000123L, m["stamp"])
        assertEquals(0.86f, m["scale"] as Float, 0.0001f)
        assertEquals("/data/user/0/图标.png", m["dbg_icon_path"])
        assertEquals("", m["empty"])
    }

    @Test
    fun rejectsDoctypeAndHandlesEmptyInput() {
        assertTrue(SharedPrefsXmlCodec.parse("").isEmpty())
        val evil = """<?xml version="1.0"?><!DOCTYPE map [<!ENTITY xxe SYSTEM "file:///etc/passwd">]><map><string name="a">&xxe;</string></map>"""
        val res = runCatching { SharedPrefsXmlCodec.parse(evil) }
        if (res.isSuccess) assertEquals("", res.getOrThrow()["a"])
    }
}
