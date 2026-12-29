package com.renpy.mobile.core.project

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * 跨进程直读 Android SharedPreferences XML 文件（替代跨进程缓存永不失效的 SharedPreferences）。
 * 禁 DOCTYPE/外部实体，防 XXE。纯 JVM，可用本地 XML 文本做单测。
 */
object SharedPrefsXmlCodec {

    fun parse(xml: String): Map<String, Any> = parse(xml.toByteArray(StandardCharsets.UTF_8))

    fun parse(bytes: ByteArray): Map<String, Any> {
        if (bytes.isEmpty()) return emptyMap()
        val dbf = DocumentBuilderFactory.newInstance()
        runCatching {
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            dbf.setFeature("http://xml.org/sax/features/external-general-entities", false)
            dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            dbf.setXIncludeAware(false)
            dbf.isExpandEntityReferences = false
        }
        val doc = dbf.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        val root = doc.documentElement ?: return emptyMap()
        val out = HashMap<String, Any>()
        val nodes = root.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n !is Element) continue
            val name = n.getAttribute("name") ?: continue
            if (name.isEmpty()) continue
            when (n.tagName) {
                "string" -> out[name] = n.textContent ?: ""
                "int" -> n.getAttribute("value").toIntOrNull()?.let { out[name] = it }
                "long" -> n.getAttribute("value").toLongOrNull()?.let { out[name] = it }
                "float" -> n.getAttribute("value").toFloatOrNull()?.let { out[name] = it }
                "boolean" -> {
                    val v = n.getAttribute("value")
                    if (v == "true" || v == "false") out[name] = v.toBoolean()
                }
            }
        }
        return out
    }
}
