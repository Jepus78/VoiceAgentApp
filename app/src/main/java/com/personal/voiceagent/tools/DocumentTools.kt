package com.personal.voiceagent.tools

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Environment
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object DocumentTools {

    private fun resolvePath(ruta: String, defaultExtension: String): File {
        var cleaned = ruta.trim()
        val root = Environment.getExternalStorageDirectory()
        if (cleaned.isEmpty()) {
            cleaned = "Documents/archivo_${System.currentTimeMillis()}.$defaultExtension"
        }
        if (!cleaned.lowercase().endsWith(".$defaultExtension")) {
            cleaned = "$cleaned.$defaultExtension"
        }
        val candidate = File(cleaned)
        return if (candidate.isAbsolute) candidate else File(root, cleaned)
    }

    private fun resolveRawPath(ruta: String): File {
        val cleaned = ruta.trim()
        val root = Environment.getExternalStorageDirectory()
        if (cleaned.isEmpty() || cleaned == "/" || cleaned == ".") return root
        val candidate = File(cleaned)
        return if (candidate.isAbsolute) candidate else File(root, cleaned)
    }

    fun crearPdf(ruta: String, titulo: String, contenido: String): JsonObject {
        return try {
            val file = resolvePath(ruta, "pdf")
            file.parentFile?.mkdirs()

            val pageWidth = 595   // A4 width in points (72 dpi)
            val pageHeight = 842  // A4 height in points
            val marginX = 48f
            val marginTop = 52f
            val marginBottom = 52f
            val contentWidth = (pageWidth - marginX * 2).toInt()

            val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#0F172A")
                textSize = 18f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#1E293B")
                textSize = 11.5f
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            }
            val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#64748B")
                textSize = 9f
            }

            val document = PdfDocument()
            var pageNumber = 1
            var page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
            var canvas = page.canvas
            var cursorY = marginTop

            if (titulo.isNotBlank()) {
                val titleLayout = StaticLayout.Builder
                    .obtain(titulo.trim(), 0, titulo.trim().length, titlePaint, contentWidth)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(2f, 1.1f)
                    .build()
                canvas.save()
                canvas.translate(marginX, cursorY)
                titleLayout.draw(canvas)
                canvas.restore()
                cursorY += titleLayout.height + 16f
            }

            val paragraphs = contenido.replace("\r\n", "\n").split("\n")
            for (para in paragraphs) {
                val textLine = para.ifEmpty { " " }
                val layout = StaticLayout.Builder
                    .obtain(textLine, 0, textLine.length, bodyPaint, contentWidth)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setLineSpacing(3f, 1.15f)
                    .build()

                if (cursorY + layout.height > pageHeight - marginBottom) {
                    canvas.drawText("Página $pageNumber", pageWidth - marginX - 48f, pageHeight - 24f, footerPaint)
                    document.finishPage(page)
                    pageNumber++
                    page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
                    canvas = page.canvas
                    cursorY = marginTop
                }

                canvas.save()
                canvas.translate(marginX, cursorY)
                layout.draw(canvas)
                canvas.restore()
                cursorY += layout.height + 6f
            }

            canvas.drawText("Página $pageNumber", pageWidth - marginX - 48f, pageHeight - 24f, footerPaint)
            document.finishPage(page)

            FileOutputStream(file).use { out ->
                document.writeTo(out)
            }
            document.close()

            buildJsonObject {
                put("ok", true)
                put("ruta", file.absolutePath)
                put("paginas", pageNumber)
                put("bytes", file.length())
            }
        } catch (e: Exception) {
            buildJsonObject {
                put("ok", false)
                put("error", e.message ?: "Error creando PDF")
            }
        }
    }

    fun crearDocx(ruta: String, titulo: String, contenido: String): JsonObject {
        return try {
            val file = resolvePath(ruta, "docx")
            file.parentFile?.mkdirs()

            val bodyXml = StringBuilder()
            if (titulo.isNotBlank()) {
                bodyXml.append(
                    """<w:p><w:pPr><w:spacing w:after="200"/></w:pPr><w:r><w:rPr><w:b/><w:sz w:val="32"/></w:rPr><w:t xml:space="preserve">${xmlEscape(titulo.trim())}</w:t></w:r></w:p>"""
                )
            }

            val lines = contenido.replace("\r\n", "\n").split("\n")
            for (line in lines) {
                val trimmed = line.trim()
                val isHeading = trimmed.startsWith("# ") || trimmed.startsWith("## ")
                val cleanText = when {
                    trimmed.startsWith("## ") -> trimmed.removePrefix("## ").trim()
                    trimmed.startsWith("# ") -> trimmed.removePrefix("# ").trim()
                    else -> line
                }
                if (isHeading) {
                    bodyXml.append(
                        """<w:p><w:pPr><w:spacing w:before="160" w:after="100"/></w:pPr><w:r><w:rPr><w:b/><w:sz w:val="26"/></w:rPr><w:t xml:space="preserve">${xmlEscape(cleanText)}</w:t></w:r></w:p>"""
                    )
                } else {
                    bodyXml.append(
                        """<w:p><w:pPr><w:spacing w:after="120"/></w:pPr><w:r><w:rPr><w:sz w:val="22"/></w:rPr><w:t xml:space="preserve">${xmlEscape(cleanText)}</w:t></w:r></w:p>"""
                    )
                }
            }

            val contentTypesXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
</Types>"""

            val relsXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""

            val documentXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:body>
    $bodyXml
    <w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/></w:sectPr>
  </w:body>
</w:document>"""

            ZipOutputStream(FileOutputStream(file)).use { zos ->
                writeZipString(zos, "[Content_Types].xml", contentTypesXml)
                writeZipString(zos, "_rels/.rels", relsXml)
                writeZipString(zos, "word/document.xml", documentXml)
            }

            buildJsonObject {
                put("ok", true)
                put("ruta", file.absolutePath)
                put("bytes", file.length())
            }
        } catch (e: Exception) {
            buildJsonObject {
                put("ok", false)
                put("error", e.message ?: "Error creando DOCX")
            }
        }
    }

    fun crearXlsx(ruta: String, nombreHoja: String, filasCsv: String): JsonObject {
        return try {
            val file = resolvePath(ruta, "xlsx")
            file.parentFile?.mkdirs()

            val sheetTitle = nombreHoja.trim().ifBlank { "Hoja1" }.take(31)
                .replace(Regex("[\\\\/*?:\\[\\]]"), "_")

            val rawLines = filasCsv.replace("\r\n", "\n").split("\n").filter { it.isNotBlank() }
            val sheetDataXml = StringBuilder()

            rawLines.forEachIndexed { rowIdx, line ->
                val excelRowNum = rowIdx + 1
                val cells = parseCsvLine(line)
                sheetDataXml.append("""<row r="$excelRowNum">""")
                cells.forEachIndexed { colIdx, rawVal ->
                    val colRef = "${excelColName(colIdx)}$excelRowNum"
                    val trimmed = rawVal.trim()
                    val numVal = trimmed.toDoubleOrNull()
                    val styleAttr = if (rowIdx == 0) " s=\"1\"" else ""
                    if (numVal != null && rowIdx > 0 && !trimmed.startsWith("0") || trimmed == "0") {
                        sheetDataXml.append("""<c r="$colRef"$styleAttr><v>$trimmed</v></c>""")
                    } else {
                        sheetDataXml.append("""<c r="$colRef" t="inlineStr"$styleAttr><is><t>${xmlEscape(trimmed)}</t></is></c>""")
                    }
                }
                sheetDataXml.append("</row>")
            }

            val contentTypesXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
</Types>"""

            val relsXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>"""

            val wbRelsXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>"""

            val workbookXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets>
    <sheet name="${xmlEscape(sheetTitle)}" sheetId="1" r:id="rId1"/>
  </sheets>
</workbook>"""

            val stylesXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="2">
    <font><sz val="11"/><name val="Calibri"/></font>
    <font><b/><sz val="11"/><name val="Calibri"/></font>
  </fonts>
  <fills count="1"><fill><patternFill patternType="none"/></fill></fills>
  <borders count="1"><border/></borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="2">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
    <xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/>
  </cellXfs>
</styleSheet>"""

            val sheetXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <sheetData>$sheetDataXml</sheetData>
</worksheet>"""

            ZipOutputStream(FileOutputStream(file)).use { zos ->
                writeZipString(zos, "[Content_Types].xml", contentTypesXml)
                writeZipString(zos, "_rels/.rels", relsXml)
                writeZipString(zos, "xl/_rels/workbook.xml.rels", wbRelsXml)
                writeZipString(zos, "xl/workbook.xml", workbookXml)
                writeZipString(zos, "xl/styles.xml", stylesXml)
                writeZipString(zos, "xl/worksheets/sheet1.xml", sheetXml)
            }

            buildJsonObject {
                put("ok", true)
                put("ruta", file.absolutePath)
                put("filas", rawLines.size)
                put("bytes", file.length())
            }
        } catch (e: Exception) {
            buildJsonObject {
                put("ok", false)
                put("error", e.message ?: "Error creando XLSX")
            }
        }
    }

    fun comprimirZip(rutaOrigen: String, rutaZip: String): JsonObject {
        return try {
            val source = resolveRawPath(rutaOrigen)
            if (!source.exists()) {
                return buildJsonObject {
                    put("ok", false)
                    put("error", "No existe la ruta origen: ${source.absolutePath}")
                }
            }
            val destZip = resolvePath(rutaZip, "zip")
            destZip.parentFile?.mkdirs()

            var filesAdded = 0
            ZipOutputStream(FileOutputStream(destZip)).use { zos ->
                fun addRecursive(file: File, basePrefix: String) {
                    if (file.canonicalPath == destZip.canonicalPath) return
                    val entryName = if (basePrefix.isEmpty()) file.name else "$basePrefix/${file.name}"
                    if (file.isDirectory) {
                        val children = file.listFiles().orEmpty()
                        for (child in children) {
                            addRecursive(child, entryName)
                        }
                    } else {
                        zos.putNextEntry(ZipEntry(entryName))
                        BufferedInputStream(FileInputStream(file)).use { bis ->
                            bis.copyTo(zos)
                        }
                        zos.closeEntry()
                        filesAdded++
                    }
                }
                addRecursive(source, "")
            }

            buildJsonObject {
                put("ok", true)
                put("ruta_zip", destZip.absolutePath)
                put("archivos_comprimidos", filesAdded)
                put("bytes", destZip.length())
            }
        } catch (e: Exception) {
            buildJsonObject {
                put("ok", false)
                put("error", e.message ?: "Error comprimiendo ZIP")
            }
        }
    }

    private fun writeZipString(zos: ZipOutputStream, entryName: String, content: String) {
        zos.putNextEntry(ZipEntry(entryName))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun xmlEscape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun excelColName(indexZeroBased: Int): String {
        var n = indexZeroBased
        val sb = StringBuilder()
        while (n >= 0) {
            sb.append(('A'.code + (n % 26)).toChar())
            n = (n / 26) - 1
        }
        return sb.reverse().toString()
    }

    private fun parseCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        current.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                c == ',' && !inQuotes -> {
                    result.add(current.toString())
                    current.clear()
                }
                else -> current.append(c)
            }
            i++
        }
        result.add(current.toString())
        return result
    }
}
