/*
 * Copyright © 2025-2026 | Shamash
 *
 * Author: @aalsanie
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */
package io.shamash.export.writers

import io.shamash.artifacts.contract.FindingSeverity
import io.shamash.artifacts.report.layout.ExportOutputLayout
import io.shamash.artifacts.report.schema.v1.ExportedFinding
import io.shamash.artifacts.report.schema.v1.ExportedReport
import io.shamash.artifacts.report.schema.v1.ProjectMetadata
import io.shamash.artifacts.report.schema.v1.ToolMetadata
import io.shamash.export.writers.html.HtmlExporter
import io.shamash.export.writers.xml.XmlExporter
import org.w3c.dom.Element
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OwnerMetadataExportTest {
    private val findings =
        listOf(
            finding("class", FindingSeverity.WARNING, "  ClassOnly  ", null, "a'b"),
            finding("member", FindingSeverity.INFO, null, "  memberOnly  ", ""),
            finding("both", FindingSeverity.ERROR, "Type", "method", "<&>"),
            finding("neither", FindingSeverity.INFO, null, null, ""),
        )

    private fun finding(
        ruleId: String,
        severity: FindingSeverity,
        classFqn: String?,
        memberName: String?,
        message: String,
    ) = ExportedFinding(
        ruleId = ruleId,
        message = message,
        filePath = "",
        severity = severity,
        classFqn = classFqn,
        memberName = memberName,
        fingerprint = ruleId,
    )

    private val report =
        ExportedReport(
            tool = ToolMetadata("tool", "1.0", "v1", 1000L),
            project = ProjectMetadata("project", "/base"),
            findings = findings,
        )

    @Test
    fun `html displays owners severities and escaped apostrophes`() {
        val output = Files.createTempDirectory("shamash-html-owners")
        try {
            HtmlExporter().export(report, output)
            val html = Files.readString(output.resolve(ExportOutputLayout.HTML_FILE_NAME))
            assertTrue(html.contains("class=\"badge badgeWarn\">WARNING</span>"))
            assertTrue(html.contains("class=\"badge badgeInfo\">INFO</span>"))
            assertTrue(html.contains("class=\"badge badgeError\">ERROR</span>"))
            assertTrue(html.contains(">ClassOnly</td>"))
            assertTrue(html.contains(">memberOnly</td>"))
            assertTrue(html.contains(">Type#method</td>"))
            assertTrue(html.contains("a&#39;b"))
            assertTrue(html.contains("&lt;&amp;&gt;"))
        } finally {
            output.toFile().deleteRecursively()
        }
    }

    @Test
    fun `xml preserves optional owner metadata and empty values`() {
        val output = Files.createTempDirectory("shamash-xml-owners")
        try {
            XmlExporter().export(report, output)
            val document =
                DocumentBuilderFactory
                    .newInstance()
                    .newDocumentBuilder()
                    .parse(output.resolve(ExportOutputLayout.XML_FILE_NAME).toFile())
            val nodes = document.getElementsByTagName("finding")
            assertEquals(4, nodes.length)
            for ((index, expected) in findings.withIndex()) {
                val element = nodes.item(index) as Element
                assertEquals(expected.ruleId, element.getAttribute("ruleId"))
                assertEquals(expected.severity.name, element.getAttribute("severity"))
                assertEquals(expected.message, element.getElementsByTagName("message").item(0).textContent)
                assertEquals("", element.getAttribute("filePath"))
                if (expected.classFqn == null) {
                    assertFalse(element.hasAttribute("classFqn"))
                } else {
                    assertEquals(expected.classFqn, element.getAttribute("classFqn"))
                }
                if (expected.memberName == null) {
                    assertFalse(element.hasAttribute("memberName"))
                } else {
                    assertEquals(expected.memberName, element.getAttribute("memberName"))
                }
            }
        } finally {
            output.toFile().deleteRecursively()
        }
    }
}
