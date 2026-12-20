// SPDX-FileCopyrightText: 2026 Oleg Ekhlakov <o.ekhlakov@protonmail.com>
// SPDX-License-Identifier: GPL-3.0-only

package kalita.sync

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.net.URLDecoder
import java.net.URLEncoder
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException

internal object NextcloudDavXml {
    fun normalizePath(path: String): String = if (path.startsWith("/")) path else "/$path"

    fun encodeDavPath(path: String): String =
        path
            .split('/')
            .joinToString("/") { segment ->
                if (segment.isEmpty()) {
                    ""
                } else {
                    URLEncoder.encode(segment, Charsets.UTF_8).replace("+", "%20")
                }
            }

    fun unquote(etag: String): String =
        etag
            .trim()
            .removePrefix("W/")
            .removePrefix("\"")
            .removeSuffix("\"")

    fun quote(etag: String): String {
        val clean = etag.trim().removePrefix("\"").removeSuffix("\"")
        return "\"$clean\""
    }

    fun parseListResponse(
        xml: String,
        folderPath: String,
        loginName: String,
    ): List<NextcloudEntry> {
        val doc = parseXml(xml)
        val responses = doc.getElementsByTagNameNS("*", "response")
        val selfPath = folderPath.trim('/')
        return (0 until responses.length).mapNotNull { i ->
            parseEntry(responses.item(i) as Element, selfPath, loginName)
        }
    }

    fun parseStatInfo(xml: String): NextcloudFileInfo? {
        val doc = parseXml(xml)
        val size = firstText(doc, "getcontentlength")?.toLongOrNull() ?: 0
        return firstText(doc, "getetag")?.let(::unquote)?.let { NextcloudFileInfo(it, size) }
    }

    private fun parseEntry(
        node: Element,
        selfPath: String,
        loginName: String,
    ): NextcloudEntry? =
        firstText(node, "href")?.let { href ->
            val relPath =
                URLDecoder
                    .decode(href, Charsets.UTF_8)
                    .substringAfter("/remote.php/dav/files/$loginName")
                    .trim('/')
            if (relPath == selfPath) {
                null
            } else {
                val isFolder = node.getElementsByTagNameNS("*", "collection").length > 0
                val etag = firstText(node, "getetag")?.let(::unquote)
                val size = firstText(node, "getcontentlength")?.toLongOrNull()
                NextcloudEntry(relPath, isFolder, etag, size)
            }
        }

    private fun parseXml(text: String): Document {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        setFeatureIfSupported(factory, "http://apache.org/xml/features/disallow-doctype-decl", true)
        setFeatureIfSupported(factory, "http://xml.org/sax/features/external-general-entities", false)
        setFeatureIfSupported(factory, "http://xml.org/sax/features/external-parameter-entities", false)
        setFeatureIfSupported(factory, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false)
        factory.isExpandEntityReferences = false
        return factory.newDocumentBuilder().parse(text.byteInputStream())
    }

    private fun setFeatureIfSupported(
        factory: DocumentBuilderFactory,
        feature: String,
        value: Boolean,
    ) {
        try {
            factory.setFeature(feature, value)
        } catch (_: ParserConfigurationException) {
            // Not recognized by this JAXP implementation — nothing to harden with it here.
        }
    }

    private fun firstText(
        scope: Node,
        localName: String,
    ): String? {
        val list =
            when (scope) {
                is Document -> scope.getElementsByTagNameNS("*", localName)
                is Element -> scope.getElementsByTagNameNS("*", localName)
                else -> return null
            }
        return if (list.length > 0) (list.item(0) as Element).textContent else null
    }
}
