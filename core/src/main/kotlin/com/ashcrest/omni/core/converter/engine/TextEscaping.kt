package com.ashcrest.omni.core.converter.engine

/** HTML / XML 文本转义（两份实现语义完全一致，统一在此）。 */
internal object TextEscaping {

    fun escapeXml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
