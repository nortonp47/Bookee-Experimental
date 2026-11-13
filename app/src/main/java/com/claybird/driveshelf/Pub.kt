package com.claybird.driveshelf

import android.net.Uri
import android.util.Base64
import org.jsoup.Jsoup
import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.nodes.XmlDeclaration
import org.jsoup.parser.Parser
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.zip.ZipFile

class Section(val path: String, val title: String?)
class TocItem(val title: String, val path: String, val frag: String?, val depth: Int)
class Res(val bytes: ByteArray, val mime: String)

class UnsupportedBook(message: String) : Exception(message)

/** A book in a form the reader can show: chapters as HTML plus whatever files they point at. */
class Publication(
    val title: String,
    val author: String?,
    val sections: List<Section>,
    val toc: List<TocItem>,
    val comic: Boolean,
    private val loader: (String) -> Res?,
    private val cover: () -> ByteArray?,
    private val closer: () -> Unit = {},
) {
    private val index: Map<String, Int> = sections.mapIndexed { i, s -> s.path to i }.toMap()

    fun resource(path: String): Res? = loader(PubUtil.norm(path))
    fun sectionIndex(path: String): Int = index[PubUtil.norm(path)] ?: -1
    fun coverBytes(): ByteArray? = runCatching { cover() }.getOrNull()
    fun html(i: Int): String = resource(sections[i].path)?.bytes?.let { PubUtil.decode(it) } ?: ""
    fun close() = runCatching { closer() }

    /** Title for the chapter at [i]: the table of contents entry that points at it, else its own title. */
    fun titleOf(i: Int): String {
        val p = sections.getOrNull(i)?.path ?: return ""
        return toc.firstOrNull { it.path == p }?.title ?: sections[i].title ?: "Section ${i + 1}"
    }
}

object PubUtil {
    fun norm(path: String): String {
        val parts = ArrayList<String>()
        for (seg in path.replace('\\', '/').split('/')) {
            when (seg) {
                "", "." -> {}
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts += seg
            }
        }
        return parts.joinToString("/")
    }

    fun resolve(baseDir: String, href: String): String {
        val clean = Uri.decode(href.substringBefore('#').substringBefore('?'))
        return norm(if (clean.startsWith("/")) clean else "$baseDir/$clean")
    }

    fun dirOf(path: String) = path.substringBeforeLast('/', "")

    fun mimeOf(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "html", "htm", "xhtml" -> "text/html"
        "css" -> "text/css"
        "js" -> "application/javascript"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "svg" -> "image/svg+xml"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        "ttf" -> "font/ttf"
        "otf" -> "font/otf"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "xml", "ncx", "opf" -> "application/xml"
        else -> "application/octet-stream"
    }

    fun sniffImage(b: ByteArray): String? = when {
        b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte() -> "image/jpeg"
        b.size > 4 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte() -> "image/png"
        b.size > 4 && b[0] == 'G'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte() && b[3] == '8'.code.toByte() -> "image/gif"
        b.size > 12 && b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() && b[8] == 'W'.code.toByte() && b[9] == 'E'.code.toByte() -> "image/webp"
        else -> null
    }

    fun isImagePath(name: String) = name.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp")

    /** UTF-8 when it is valid, else whatever the file declares, else Windows-1252. */
    fun decode(b: ByteArray): String {
        if (b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()) return String(b, 3, b.size - 3, Charsets.UTF_8)
        if (b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16LE)
        if (b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) return String(b, 2, b.size - 2, Charsets.UTF_16BE)
        try {
            return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString()
        } catch (_: Exception) {}
        val head = String(b, 0, minOf(b.size, 1024), Charsets.ISO_8859_1)
        val declared = Regex("""(?:encoding|charset)\s*=\s*["']?([A-Za-z0-9_\-]+)""", RegexOption.IGNORE_CASE).find(head)?.groupValues?.get(1)
        val cs = runCatching { java.nio.charset.Charset.forName(declared ?: "windows-1252") }.getOrDefault(Charsets.ISO_8859_1)
        return String(b, cs)
    }

    fun naturalCompare(a: String, b: String): Int {
        val ra = Regex("\\d+|\\D+").findAll(a.lowercase()).map { it.value }.toList()
        val rb = Regex("\\d+|\\D+").findAll(b.lowercase()).map { it.value }.toList()
        for (k in 0 until minOf(ra.size, rb.size)) {
            val x = ra[k]; val y = rb[k]
            val c = if (x[0].isDigit() && y[0].isDigit())
                x.toBigInteger().compareTo(y.toBigInteger()).takeIf { it != 0 } ?: x.length.compareTo(y.length)
            else x.compareTo(y)
            if (c != 0) return c
        }
        return ra.size.compareTo(rb.size)
    }

    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    fun page(body: String, title: String = "") =
        "<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>${esc(title)}</title></head><body>$body</body></html>"

    /** Parses chapter HTML. XHTML is read as XML first so self-closing tags like <div/> mean what the author meant. */
    fun parseHtml(raw: String): Document {
        val head = raw.take(3000)
        val looksXml = raw.trimStart().startsWith("<?xml") || Regex("<html[^>]*xmlns", RegexOption.IGNORE_CASE).containsMatchIn(head)
        if (looksXml) {
            runCatching {
                val d = Jsoup.parse(raw, "", Parser.xmlParser())
                if (d.selectFirst("html") != null && d.selectFirst("body") != null) {
                    d.childNodes().filterIsInstance<XmlDeclaration>().forEach { it.remove() }
                    for (el in d.select("script, style")) {
                        val t = el.wholeText()
                        el.empty()
                        el.appendChild(DataNode(t))
                    }
                    d.outputSettings().syntax(Document.OutputSettings.Syntax.html).escapeMode(Entities.EscapeMode.xhtml).charset("UTF-8")
                    return d
                }
            }
        }
        return Jsoup.parse(raw)
    }

    /** The visible text of a document, in the same order the reader walks it (used for length, search and offsets). */
    fun bodyText(doc: Document): String {
        val sb = StringBuilder()
        fun walk(n: Node) {
            for (c in n.childNodes()) {
                when (c) {
                    is TextNode -> sb.append(c.wholeText)
                    is Element -> if (c.normalName() != "script" && c.normalName() != "style") walk(c)
                    else -> {}
                }
            }
        }
        (doc.selectFirst("body") ?: doc).let { walk(it) }
        return sb.toString()
    }

    fun bodyText(raw: String): String = bodyText(parseHtml(raw))

    fun firstHeading(raw: String): String? {
        val d = parseHtml(raw)
        return d.selectFirst("h1, h2, h3")?.text()?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
    }

    /** Builds a Publication from chapters held in memory (text, Markdown, FB2, DOCX, MOBI ...). */
    fun memory(
        title: String,
        author: String?,
        chapters: List<Pair<String?, String>>,
        files: Map<String, Res>,
        coverBytes: () -> ByteArray?,
        closer: () -> Unit = {},
    ): Publication {
        val secs = ArrayList<Section>()
        val htmls = HashMap<String, Res>()
        val toc = ArrayList<TocItem>()
        chapters.forEachIndexed { i, (t, html) ->
            val path = "s$i.html"
            secs += Section(path, t)
            htmls[path] = Res(html.toByteArray(Charsets.UTF_8), "text/html")
            if (t != null) toc += TocItem(t, path, null, 0)
        }
        if (secs.isEmpty()) {
            secs += Section("s0.html", null)
            htmls["s0.html"] = Res(page("<p></p>").toByteArray(), "text/html")
        }
        return Publication(title, author, secs, toc, false, { p -> htmls[p] ?: files[p] }, coverBytes, closer)
    }
}

object BookReaders {
    fun open(file: File, format: String, fallbackTitle: String): Publication = when (format) {
        "epub" -> EpubReader.open(file, fallbackTitle)
        "cbz" -> ComicReader.openCbz(file, fallbackTitle)
        "cbr" -> ComicReader.openCbr(file, fallbackTitle)
        "fb2" -> Fb2Reader.open(file.readBytes(), fallbackTitle)
        "fbz" -> Fb2Reader.openZip(file, fallbackTitle)
        "mobi", "azw", "azw3", "prc" -> MobiReader.open(file, fallbackTitle)
        "docx" -> OfficeReader.openDocx(file, fallbackTitle)
        "odt" -> OfficeReader.openOdt(file, fallbackTitle)
        "txt" -> TextReader.openTxt(file.readBytes(), fallbackTitle)
        "md", "markdown" -> TextReader.openMarkdown(file.readBytes(), fallbackTitle)
        "rtf" -> TextReader.openRtf(file.readBytes(), fallbackTitle)
        "html", "htm", "xhtml" -> TextReader.openHtml(file.readBytes(), fallbackTitle)
        else -> throw UnsupportedBook("Bookee can't open .$format files yet.")
    }
}

// ============================ EPUB ============================

object EpubReader {
    fun open(file: File, fallbackTitle: String): Publication {
        val zip = ZipFile(file)
        val lower = HashMap<String, String>()
        for (e in zip.entries()) if (!e.isDirectory) lower[e.name.lowercase()] = e.name

        fun entryName(path: String): String? = if (zip.getEntry(path) != null) path else lower[path.lowercase()]
        fun read(path: String): ByteArray? {
            val n = entryName(path) ?: return null
            return zip.getInputStream(zip.getEntry(n)).use { it.readBytes() }
        }

        // Encrypted content: fonts obfuscated per the EPUB spec are fine; anything else is DRM.
        val obfuscated = HashSet<String>()
        read("META-INF/encryption.xml")?.let { bytes ->
            val enc = Jsoup.parse(String(bytes, Charsets.UTF_8), "", Parser.xmlParser())
            for (d in enc.getElementsByTag("EncryptedData")) {
                val algo = d.getElementsByTag("EncryptionMethod").firstOrNull()?.attr("Algorithm") ?: ""
                val uri = d.getElementsByTag("CipherReference").firstOrNull()?.attr("URI") ?: ""
                if (algo == "http://www.idpf.org/2008/embedding") obfuscated += PubUtil.norm(Uri.decode(uri))
                else if (algo != "http://ns.adobe.com/pdf/enc#RC") throw UnsupportedBook("This book is DRM-protected, so Bookee can't open it.")
            }
        }

        val container = read("META-INF/container.xml") ?: throw UnsupportedBook("Not a valid EPUB (no container.xml).")
        val opfPath = Jsoup.parse(String(container, Charsets.UTF_8), "", Parser.xmlParser())
            .getElementsByTag("rootfile").firstOrNull()?.attr("full-path")
            ?: throw UnsupportedBook("Not a valid EPUB (no package file).")
        val opfDir = PubUtil.dirOf(opfPath)
        val opf = Jsoup.parse(String(read(opfPath) ?: throw UnsupportedBook("Missing package file."), Charsets.UTF_8), "", Parser.xmlParser())

        class Item(val id: String, val path: String, val mime: String, val props: String)
        val items = LinkedHashMap<String, Item>()
        for (it in opf.getElementsByTag("item")) {
            val id = it.attr("id"); val href = it.attr("href")
            if (id.isEmpty() || href.isEmpty()) continue
            items[id] = Item(id, PubUtil.resolve(opfDir, href), it.attr("media-type"), it.attr("properties"))
        }

        val title = opf.getElementsByTag("dc:title").firstOrNull()?.text()?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackTitle
        val author = opf.getElementsByTag("dc:creator").map { it.text().trim() }.filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { null }

        val sections = ArrayList<Section>()
        for (ref in opf.getElementsByTag("itemref")) {
            val item = items[ref.attr("idref")] ?: continue
            if (!(item.mime.contains("html") || item.mime.contains("xml") || item.path.substringAfterLast('.').lowercase() in setOf("html", "xhtml", "htm"))) continue
            sections += Section(item.path, null)
        }
        if (sections.isEmpty()) throw UnsupportedBook("This EPUB has no readable chapters.")

        // Table of contents: EPUB 3 nav document, else the NCX.
        val toc = ArrayList<TocItem>()
        val navItem = items.values.firstOrNull { " ${it.props} ".contains(" nav ") }
        if (navItem != null) {
            runCatching {
                val nd = Jsoup.parse(String(read(navItem.path) ?: ByteArray(0), Charsets.UTF_8))
                val nav = nd.select("nav").firstOrNull { it.attr("epub:type").contains("toc") } ?: nd.selectFirst("nav")
                val navDir = PubUtil.dirOf(navItem.path)
                fun walk(ol: Element, depth: Int) {
                    for (li in ol.children().filter { it.normalName() == "li" }) {
                        val a = li.children().firstOrNull { it.normalName() == "a" || it.normalName() == "span" }
                        val label = a?.text()?.trim().orEmpty()
                        val href = a?.takeIf { it.normalName() == "a" }?.attr("href").orEmpty()
                        if (label.isNotEmpty() && href.isNotEmpty()) {
                            toc += TocItem(label, PubUtil.resolve(navDir, href), href.substringAfter('#', "").ifEmpty { null }, depth)
                        }
                        li.children().firstOrNull { it.normalName() == "ol" }?.let { walk(it, depth + 1) }
                    }
                }
                nav?.selectFirst("ol")?.let { walk(it, 0) }
            }
        }
        if (toc.isEmpty()) {
            val ncxId = opf.selectFirst("spine")?.attr("toc").orEmpty()
            val ncx = items[ncxId] ?: items.values.firstOrNull { it.mime == "application/x-dtbncx+xml" }
            if (ncx != null) runCatching {
                val nd = Jsoup.parse(String(read(ncx.path) ?: ByteArray(0), Charsets.UTF_8), "", Parser.xmlParser())
                val ncxDir = PubUtil.dirOf(ncx.path)
                fun walk(parent: Element, depth: Int) {
                    for (np in parent.children().filter { it.normalName() == "navpoint" }) {
                        val label = np.getElementsByTag("navLabel").firstOrNull()?.text()?.trim().orEmpty()
                        val src = np.getElementsByTag("content").firstOrNull()?.attr("src").orEmpty()
                        if (label.isNotEmpty() && src.isNotEmpty()) {
                            toc += TocItem(label, PubUtil.resolve(ncxDir, src), src.substringAfter('#', "").ifEmpty { null }, depth)
                        }
                        walk(np, depth + 1)
                    }
                }
                nd.getElementsByTag("navMap").firstOrNull()?.let { walk(it, 0) }
            }
        }

        val manifestMime = items.values.associate { it.path to it.mime }
        val coverItem = items.values.firstOrNull { " ${it.props} ".contains(" cover-image ") }
            ?: opf.getElementsByTag("meta").firstOrNull { it.attr("name") == "cover" }?.attr("content")?.let { items[it] }
            ?: items.values.firstOrNull { it.mime.startsWith("image/") && it.id.lowercase().contains("cover") }

        // Fonts obfuscated with the publication's identifier (IDPF algorithm).
        val deobKey: ByteArray? = if (obfuscated.isEmpty()) null else runCatching {
            val uidRef = opf.selectFirst("package")?.attr("unique-identifier").orEmpty()
            val ident = opf.getElementsByTag("dc:identifier").firstOrNull { it.id() == uidRef } ?: opf.getElementsByTag("dc:identifier").first()
            MessageDigest.getInstance("SHA-1").digest(ident!!.text().replace(Regex("\\s"), "").toByteArray(Charsets.UTF_8))
        }.getOrNull()

        val loader: (String) -> Res? = loader@{ path ->
            var bytes = read(path) ?: return@loader null
            if (deobKey != null && path in obfuscated) {
                for (i in 0 until minOf(1040, bytes.size)) bytes[i] = (bytes[i].toInt() xor deobKey[i % deobKey.size].toInt()).toByte()
            }
            Res(bytes, manifestMime[path]?.takeIf { it.isNotEmpty() && it != "application/xhtml+xml" } ?: PubUtil.mimeOf(path))
        }
        // Fixed-layout (pre-paginated) books are pictures of pages with text pinned to them; they must be shown
        // one page at a time, scaled to fit, never reflowed into columns.
        val fixedLayout = opf.getElementsByTag("meta").any { it.attr("property") == "rendition:layout" && it.text().trim() == "pre-paginated" }
        return Publication(title, author, sections, toc, fixedLayout, loader, { coverItem?.let { read(it.path) } }, { zip.close() })
    }
}

// ============================ Comics ============================

object ComicReader {
    private fun build(title: String, names: List<String>, read: (String) -> ByteArray?, closer: () -> Unit): Publication {
        val pages = names.sortedWith { a, b -> PubUtil.naturalCompare(a, b) }
        if (pages.isEmpty()) throw UnsupportedBook("No pages found in this comic archive.")
        val sections = pages.mapIndexed { i, _ -> Section("p$i.html", "Page ${i + 1}") }
        val loader: (String) -> Res? = loader@{ path ->
            val m = Regex("""p(\d+)\.html""").matchEntire(path)
            if (m != null) {
                val i = m.groupValues[1].toInt()
                val src = pages.getOrNull(i) ?: return@loader null
                val html = "<!DOCTYPE html><html><head><meta charset=\"utf-8\"></head><body class=\"bk-comic\"><img src=\"/" +
                    Uri.encode(src, "/") + "\"></body></html>"
                Res(html.toByteArray(), "text/html")
            } else {
                read(path)?.let { Res(it, PubUtil.sniffImage(it) ?: PubUtil.mimeOf(path)) }
            }
        }
        val toc = pages.indices.filter { it % 10 == 0 }.map { TocItem("Page ${it + 1}", "p$it.html", null, 0) }
        return Publication(title, null, sections, toc, true, loader, { read(pages[0]) }, closer)
    }

    fun openCbz(file: File, fallbackTitle: String): Publication {
        val zip = ZipFile(file)
        val names = zip.entries().toList().filter { !it.isDirectory && PubUtil.isImagePath(it.name) && !it.name.contains("__MACOSX") }.map { it.name }
        val byNorm = names.associateBy { PubUtil.norm(it) }
        return build(fallbackTitle, names.map { PubUtil.norm(it) }, { p -> byNorm[p]?.let { n -> zip.getInputStream(zip.getEntry(n)).use { it.readBytes() } } }, { zip.close() })
    }

    fun openCbr(file: File, fallbackTitle: String): Publication {
        val dir = File(file.parentFile, file.nameWithoutExtension + "_cbr").also { it.mkdirs() }
        val names = ArrayList<String>()
        com.github.junrar.Archive(file).use { arc ->
            for (h in arc.fileHeaders) {
                if (h.isDirectory) continue
                val name = h.fileName.replace('\\', '/')
                if (!PubUtil.isImagePath(name)) continue
                val out = File(dir, PubUtil.norm(name))
                out.parentFile?.mkdirs()
                if (!out.exists()) out.outputStream().use { arc.extractFile(h, it) }
                names += PubUtil.norm(name)
            }
        }
        return build(fallbackTitle, names, { p -> File(dir, p).takeIf { it.exists() }?.readBytes() }, {})
    }
}

// ============================ FB2 ============================

object Fb2Reader {
    fun openZip(file: File, fallbackTitle: String): Publication {
        ZipFile(file).use { z ->
            val e = z.entries().toList().firstOrNull { it.name.lowercase().endsWith(".fb2") } ?: throw UnsupportedBook("No FB2 file inside.")
            return open(z.getInputStream(e).use { it.readBytes() }, fallbackTitle)
        }
    }

    fun open(bytes: ByteArray, fallbackTitle: String): Publication {
        val doc = Jsoup.parse(ByteArrayInputStream(bytes), null, "", Parser.xmlParser())
        val info = doc.getElementsByTag("title-info").firstOrNull()
        val title = info?.getElementsByTag("book-title")?.firstOrNull()?.text()?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackTitle
        val author = info?.getElementsByTag("author")?.firstOrNull()?.let { a ->
            listOf("first-name", "middle-name", "last-name").mapNotNull { a.getElementsByTag(it).firstOrNull()?.text()?.trim()?.takeIf { s -> s.isNotEmpty() } }.joinToString(" ")
        }?.ifEmpty { null }

        val bins = HashMap<String, Res>()
        for (b in doc.getElementsByTag("binary")) {
            val id = b.attr("id")
            val data = runCatching { Base64.decode(b.text().trim(), Base64.DEFAULT) }.getOrNull() ?: continue
            bins["img/$id"] = Res(data, PubUtil.sniffImage(data) ?: b.attr("content-type").ifEmpty { "image/jpeg" })
        }
        val coverId = info?.getElementsByTag("coverpage")?.firstOrNull()?.getElementsByTag("image")?.firstOrNull()
            ?.let { it.attr("l:href").ifEmpty { it.attr("xlink:href") } }?.removePrefix("#")

        fun conv(n: Node, sb: StringBuilder) {
            when (n) {
                is TextNode -> sb.append(PubUtil.esc(n.wholeText))
                is Element -> when (n.normalName()) {
                    "p" -> { sb.append("<p>"); n.childNodes().forEach { conv(it, sb) }; sb.append("</p>") }
                    "title" -> { sb.append("<h2>"); n.children().forEach { c -> c.childNodes().forEach { conv(it, sb) }; sb.append(" ") }; sb.append("</h2>") }
                    "subtitle" -> { sb.append("<h3>"); n.childNodes().forEach { conv(it, sb) }; sb.append("</h3>") }
                    "emphasis" -> { sb.append("<em>"); n.childNodes().forEach { conv(it, sb) }; sb.append("</em>") }
                    "strong" -> { sb.append("<strong>"); n.childNodes().forEach { conv(it, sb) }; sb.append("</strong>") }
                    "strikethrough" -> { sb.append("<s>"); n.childNodes().forEach { conv(it, sb) }; sb.append("</s>") }
                    "sub" -> { sb.append("<sub>"); n.childNodes().forEach { conv(it, sb) }; sb.append("</sub>") }
                    "sup" -> { sb.append("<sup>"); n.childNodes().forEach { conv(it, sb) }; sb.append("</sup>") }
                    "code" -> { sb.append("<code>"); n.childNodes().forEach { conv(it, sb) }; sb.append("</code>") }
                    "empty-line" -> sb.append("<br>")
                    "poem", "stanza" -> { sb.append("<div class=\"poem\">"); n.childNodes().forEach { conv(it, sb) }; sb.append("</div>") }
                    "v" -> { sb.append("<p class=\"verse\">"); n.childNodes().forEach { conv(it, sb) }; sb.append("</p>") }
                    "epigraph", "cite" -> { sb.append("<blockquote>"); n.childNodes().forEach { conv(it, sb) }; sb.append("</blockquote>") }
                    "text-author" -> { sb.append("<p style=\"text-align:right\"><em>"); n.childNodes().forEach { conv(it, sb) }; sb.append("</em></p>") }
                    "image" -> {
                        val href = n.attr("l:href").ifEmpty { n.attr("xlink:href") }.removePrefix("#")
                        if (href.isNotEmpty()) sb.append("<img src=\"/img/").append(Uri.encode(href)).append("\">")
                    }
                    "a" -> {
                        val href = n.attr("l:href").ifEmpty { n.attr("xlink:href") }
                        sb.append("<a href=\"").append(PubUtil.esc(href)).append("\">"); n.childNodes().forEach { conv(it, sb) }; sb.append("</a>")
                    }
                    "section" -> { sb.append("<div class=\"sec\"")
                        if (n.id().isNotEmpty()) sb.append(" id=\"").append(PubUtil.esc(n.id())).append("\"")
                        sb.append(">"); n.childNodes().forEach { conv(it, sb) }; sb.append("</div>") }
                    "table" -> sb.append("")
                    else -> n.childNodes().forEach { conv(it, sb) }
                }
                else -> {}
            }
        }

        val chapters = ArrayList<Pair<String?, String>>()
        for (body in doc.getElementsByTag("body")) {
            val isNotes = body.attr("name").equals("notes", ignoreCase = true)
            val secs = body.children().filter { it.normalName() == "section" }
            val head = StringBuilder()
            body.children().filter { it.normalName() == "title" || it.normalName() == "epigraph" || it.normalName() == "image" }.forEach { conv(it, head) }
            if (secs.isEmpty()) {
                val sb = StringBuilder(); body.childNodes().forEach { conv(it, sb) }
                chapters += (if (isNotes) "Notes" else null) to PubUtil.page(sb.toString(), title)
            } else {
                secs.forEachIndexed { i, s ->
                    val sb = StringBuilder()
                    if (i == 0) sb.append(head)
                    conv(s, sb)
                    val t = s.children().firstOrNull { it.normalName() == "title" }?.text()?.trim()?.takeIf { it.isNotEmpty() }
                        ?: if (isNotes) "Notes" else null
                    chapters += t to PubUtil.page(sb.toString(), title)
                }
            }
        }
        return PubUtil.memory(title, author, chapters, bins, { coverId?.let { bins["img/$it"]?.bytes } })
    }
}

// ============================ DOCX / ODT ============================

object OfficeReader {
    fun openDocx(file: File, fallbackTitle: String): Publication {
        val zip = ZipFile(file)
        fun read(p: String): ByteArray? = zip.getEntry(p)?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
        val doc = Jsoup.parse(String(read("word/document.xml") ?: throw UnsupportedBook("Not a valid .docx."), Charsets.UTF_8), "", Parser.xmlParser())
        val rels = HashMap<String, String>()
        read("word/_rels/document.xml.rels")?.let {
            for (r in Jsoup.parse(String(it, Charsets.UTF_8), "", Parser.xmlParser()).getElementsByTag("Relationship")) rels[r.attr("Id")] = r.attr("Target")
        }
        val title = read("docProps/core.xml")?.let { Jsoup.parse(String(it, Charsets.UTF_8), "", Parser.xmlParser()).getElementsByTag("dc:title").firstOrNull()?.text()?.trim() }
            ?.takeIf { it.isNotEmpty() } ?: fallbackTitle

        val media = HashMap<String, Res>()
        fun run(r: Element, sb: StringBuilder) {
            val rpr = r.children().firstOrNull { it.normalName() == "w:rpr" }
            val bold = rpr?.getElementsByTag("w:b")?.firstOrNull()?.let { it.attr("w:val") != "0" && it.attr("w:val") != "false" } == true
            val ital = rpr?.getElementsByTag("w:i")?.firstOrNull()?.let { it.attr("w:val") != "0" && it.attr("w:val") != "false" } == true
            val under = rpr?.getElementsByTag("w:u")?.firstOrNull()?.let { it.attr("w:val") != "none" } == true
            val inner = StringBuilder()
            for (c in r.children()) when (c.normalName()) {
                "w:t" -> inner.append(PubUtil.esc(c.wholeText()))
                "w:tab" -> inner.append("&emsp;")
                "w:br", "w:cr" -> inner.append("<br>")
                "w:drawing", "w:pict" -> {
                    val blip = c.getElementsByTag("a:blip").firstOrNull()
                    val target = blip?.attr("r:embed")?.let { rels[it] }
                    if (target != null) {
                        val path = PubUtil.resolve("word", target)
                        read(path)?.let { b -> media[path] = Res(b, PubUtil.sniffImage(b) ?: PubUtil.mimeOf(path)); inner.append("<img src=\"/").append(Uri.encode(path, "/")).append("\">") }
                    }
                }
            }
            var s = inner.toString()
            if (under) s = "<u>$s</u>"
            if (ital) s = "<em>$s</em>"
            if (bold) s = "<strong>$s</strong>"
            sb.append(s)
        }
        fun para(p: Element, sb: StringBuilder, headings: MutableList<Pair<Int, String>>?) {
            val style = p.getElementsByTag("w:pStyle").firstOrNull()?.attr("w:val").orEmpty()
            val level = Regex("(?i)heading\\s*(\\d)").find(style)?.groupValues?.get(1)?.toIntOrNull() ?: if (style.equals("Title", true)) 1 else 0
            val inner = StringBuilder()
            for (c in p.children()) when (c.normalName()) {
                "w:r" -> run(c, inner)
                "w:hyperlink" -> c.children().filter { it.normalName() == "w:r" }.forEach { run(it, inner) }
            }
            val numbered = p.getElementsByTag("w:numpr").isNotEmpty()
            val text = p.text().trim()
            if (level in 1..6) { sb.append("<h$level>").append(inner).append("</h$level>"); headings?.add(level to text) }
            else if (inner.isNotBlank()) sb.append("<p>").append(if (numbered) "&bull;&nbsp;" else "").append(inner).append("</p>")
            else sb.append("<p>&nbsp;</p>")
        }
        val body = doc.getElementsByTag("w:body").firstOrNull() ?: throw UnsupportedBook("Empty document.")
        val chapters = ArrayList<Pair<String?, String>>()
        var cur = StringBuilder(); var curTitle: String? = null
        fun flush() { if (cur.isNotBlank()) chapters += curTitle to PubUtil.page(cur.toString(), title); cur = StringBuilder(); curTitle = null }
        for (el in body.children()) when (el.normalName()) {
            "w:p" -> {
                val hs = ArrayList<Pair<Int, String>>()
                val tmp = StringBuilder(); para(el, tmp, hs)
                if (hs.isNotEmpty() && hs[0].first == 1 && cur.length > 4000) flush()
                if (hs.isNotEmpty() && hs[0].first == 1 && curTitle == null) curTitle = hs[0].second.ifEmpty { null }
                cur.append(tmp)
                if (cur.length > 120_000) flush()
            }
            "w:tbl" -> {
                cur.append("<table border=\"1\" style=\"border-collapse:collapse\">")
                for (tr in el.getElementsByTag("w:tr")) {
                    cur.append("<tr>")
                    for (tc in tr.children().filter { it.normalName() == "w:tc" }) {
                        cur.append("<td>")
                        tc.children().filter { it.normalName() == "w:p" }.forEach { para(it, cur, null) }
                        cur.append("</td>")
                    }
                    cur.append("</tr>")
                }
                cur.append("</table>")
            }
        }
        flush()
        return PubUtil.memory(title, null, chapters, media, { media.values.firstOrNull { it.mime.startsWith("image/") }?.bytes }, { zip.close() })
    }

    fun openOdt(file: File, fallbackTitle: String): Publication {
        val zip = ZipFile(file)
        fun read(p: String): ByteArray? = zip.getEntry(p)?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
        val doc = Jsoup.parse(String(read("content.xml") ?: throw UnsupportedBook("Not a valid .odt."), Charsets.UTF_8), "", Parser.xmlParser())
        val title = read("meta.xml")?.let { Jsoup.parse(String(it, Charsets.UTF_8), "", Parser.xmlParser()).getElementsByTag("dc:title").firstOrNull()?.text()?.trim() }
            ?.takeIf { it.isNotEmpty() } ?: fallbackTitle
        val media = HashMap<String, Res>()
        fun inline(n: Node, sb: StringBuilder) {
            when (n) {
                is TextNode -> sb.append(PubUtil.esc(n.wholeText))
                is Element -> when (n.normalName()) {
                    "text:s" -> sb.append("&nbsp;".repeat(n.attr("text:c").toIntOrNull() ?: 1))
                    "text:tab" -> sb.append("&emsp;")
                    "text:line-break" -> sb.append("<br>")
                    "draw:image" -> {
                        val href = n.attr("xlink:href")
                        read(href)?.let { b -> media[href] = Res(b, PubUtil.sniffImage(b) ?: PubUtil.mimeOf(href)); sb.append("<img src=\"/").append(Uri.encode(href, "/")).append("\">") }
                    }
                    else -> n.childNodes().forEach { inline(it, sb) }
                }
                else -> {}
            }
        }
        fun block(e: Element, sb: StringBuilder, heads: MutableList<String>) {
            when (e.normalName()) {
                "text:h" -> { val lv = (e.attr("text:outline-level").toIntOrNull() ?: 1).coerceIn(1, 6); sb.append("<h$lv>"); e.childNodes().forEach { inline(it, sb) }; sb.append("</h$lv>"); if (lv == 1) heads += e.text().trim() }
                "text:p" -> { sb.append("<p>"); e.childNodes().forEach { inline(it, sb) }; sb.append("</p>") }
                "text:list" -> { sb.append("<ul>"); for (li in e.getElementsByTag("text:list-item")) { sb.append("<li>"); li.children().forEach { block(it, sb, heads) }; sb.append("</li>") }; sb.append("</ul>") }
                "table:table" -> { sb.append("<table border=\"1\" style=\"border-collapse:collapse\">")
                    for (tr in e.getElementsByTag("table:table-row")) { sb.append("<tr>"); for (tc in tr.getElementsByTag("table:table-cell")) { sb.append("<td>"); tc.children().forEach { block(it, sb, heads) }; sb.append("</td>") }; sb.append("</tr>") }
                    sb.append("</table>") }
                else -> e.children().forEach { block(it, sb, heads) }
            }
        }
        val text = doc.getElementsByTag("office:text").firstOrNull() ?: throw UnsupportedBook("Empty document.")
        val chapters = ArrayList<Pair<String?, String>>()
        var cur = StringBuilder(); var curTitle: String? = null
        fun flush() { if (cur.isNotBlank()) chapters += curTitle to PubUtil.page(cur.toString(), title); cur = StringBuilder(); curTitle = null }
        for (el in text.children()) {
            val heads = ArrayList<String>(); val tmp = StringBuilder(); block(el, tmp, heads)
            if (heads.isNotEmpty() && cur.length > 4000) flush()
            if (heads.isNotEmpty() && curTitle == null) curTitle = heads[0].ifEmpty { null }
            cur.append(tmp)
            if (cur.length > 120_000) flush()
        }
        flush()
        return PubUtil.memory(title, null, chapters, media, { media.values.firstOrNull { it.mime.startsWith("image/") }?.bytes }, { zip.close() })
    }
}

// ============================ Plain text, Markdown, RTF, HTML ============================

object TextReader {
    private val headingRx = Regex("""^\s*((chapter|part|book|section|prologue|epilogue|preface|foreword|introduction|afterword|appendix)\b.{0,70}|[IVXLC]{1,6}\.?|\d{1,3}\.?)\s*$""", RegexOption.IGNORE_CASE)

    private fun chunkHtml(paras: List<Pair<Boolean, String>>, title: String): List<Pair<String?, String>> {
        // paras: (isHeading, text). Split into chapters at headings when there are several, else by size.
        val headingCount = paras.count { it.first }
        val chapters = ArrayList<Pair<String?, String>>()
        var cur = StringBuilder(); var curTitle: String? = null
        fun flush() { if (cur.isNotBlank()) chapters += curTitle to PubUtil.page(cur.toString(), title); cur = StringBuilder(); curTitle = null }
        for ((h, t) in paras) {
            val e = PubUtil.esc(t)
            if (h) {
                if (headingCount >= 3 && cur.length > 1500) flush()
                if (curTitle == null && headingCount >= 3) curTitle = t.trim().take(100)
                cur.append("<h2>").append(e).append("</h2>")
            } else {
                if (headingCount < 3 && cur.length > 40_000) flush()
                cur.append("<p>").append(e).append("</p>")
            }
        }
        flush()
        return chapters
    }

    fun openTxt(bytes: ByteArray, fallbackTitle: String): Publication {
        val text = PubUtil.decode(bytes).replace("\r\n", "\n").replace('\r', '\n')
        val blocks = text.split(Regex("\n\\s*\n")).map { it.trim('\n') }.filter { it.isNotBlank() }
        val multi = blocks.filter { it.contains('\n') }
        val avg = if (multi.isEmpty()) 0.0 else multi.map { b -> b.split('\n').map { it.length }.average() }.average()
        val hardWrapped = multi.isNotEmpty() && avg <= 85
        val paras = ArrayList<Pair<Boolean, String>>()
        for (b in blocks) {
            val lines = b.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.size == 1 && lines[0].length <= 80 && headingRx.matches(lines[0])) { paras += true to lines[0]; continue }
            if (hardWrapped) paras += false to lines.joinToString(" ") else lines.forEach { paras += false to it }
        }
        val chapters = chunkHtml(paras, fallbackTitle)
        return PubUtil.memory(fallbackTitle, null, chapters, emptyMap(), { null })
    }

    private fun inlineMd(s: String): String {
        var t = PubUtil.esc(s)
        t = Regex("""`([^`]+)`""").replace(t) { "<code>${it.groupValues[1]}</code>" }
        t = Regex("""\*\*([^*]+)\*\*|__([^_]+)__""").replace(t) { "<strong>${it.groupValues[1].ifEmpty { it.groupValues[2] }}</strong>" }
        t = Regex("""(?<![*\w])\*([^*\n]+)\*(?!\*)|(?<![_\w])_([^_\n]+)_(?![_\w])""").replace(t) { "<em>${it.groupValues[1].ifEmpty { it.groupValues[2] }}</em>" }
        t = Regex("""\[([^\]]+)]\(([^)\s]+)[^)]*\)""").replace(t) { "<a href=\"${it.groupValues[2]}\">${it.groupValues[1]}</a>" }
        return t
    }

    fun openMarkdown(bytes: ByteArray, fallbackTitle: String): Publication {
        val lines = PubUtil.decode(bytes).replace("\r\n", "\n").split('\n')
        val chapters = ArrayList<Pair<String?, String>>()
        var cur = StringBuilder(); var curTitle: String? = null
        var title = fallbackTitle
        val para = StringBuilder(); var inList = false; var inCode = false
        fun endPara() { if (para.isNotBlank()) cur.append("<p>").append(inlineMd(para.toString().trim())).append("</p>"); para.clear() }
        fun endList() { if (inList) { cur.append("</ul>"); inList = false } }
        fun flush() { endPara(); endList(); if (cur.isNotBlank()) chapters += curTitle to PubUtil.page(cur.toString(), title); cur = StringBuilder(); curTitle = null }
        val h1Count = lines.count { Regex("^#{1,2}\\s").containsMatchIn(it) }
        for (raw in lines) {
            if (raw.trimStart().startsWith("```")) { endPara(); endList(); if (inCode) cur.append("</pre>") else cur.append("<pre>"); inCode = !inCode; continue }
            if (inCode) { cur.append(PubUtil.esc(raw)).append('\n'); continue }
            val line = raw.trimEnd()
            val h = Regex("^(#{1,6})\\s+(.*)$").find(line)
            when {
                h != null -> {
                    endPara(); endList()
                    val lv = h.groupValues[1].length
                    if (lv <= 2 && h1Count >= 3 && cur.length > 800) flush()
                    if (lv == 1 && title == fallbackTitle && chapters.isEmpty() && cur.isEmpty()) title = h.groupValues[2].trim()
                    if (lv <= 2 && curTitle == null && h1Count >= 3) curTitle = h.groupValues[2].trim()
                    cur.append("<h$lv>").append(inlineMd(h.groupValues[2])).append("</h$lv>")
                }
                line.isBlank() -> { endPara(); endList() }
                Regex("^(-{3,}|\\*{3,}|_{3,})$").matches(line.trim()) -> { endPara(); endList(); cur.append("<hr>") }
                line.startsWith(">") -> { endPara(); endList(); cur.append("<blockquote>").append(inlineMd(line.removePrefix(">").trim())).append("</blockquote>") }
                Regex("^\\s*([-*+]|\\d+\\.)\\s+.*").matches(line) -> {
                    endPara(); if (!inList) { cur.append("<ul>"); inList = true }
                    cur.append("<li>").append(inlineMd(line.replaceFirst(Regex("^\\s*([-*+]|\\d+\\.)\\s+"), ""))).append("</li>")
                }
                else -> { endList(); if (para.isNotEmpty()) para.append(' '); para.append(line.trim()) }
            }
        }
        flush()
        if (chapters.size > 1 && h1Count < 3) {
            // not worth splitting
        }
        return PubUtil.memory(title, null, chapters, emptyMap(), { null })
    }

    fun openHtml(bytes: ByteArray, fallbackTitle: String): Publication {
        val raw = PubUtil.decode(bytes)
        val doc = PubUtil.parseHtml(raw)
        val title = doc.title().trim().ifEmpty { fallbackTitle }
        return PubUtil.memory(title, null, listOf(null to raw), emptyMap(), { null })
    }

    fun openRtf(bytes: ByteArray, fallbackTitle: String): Publication {
        val s = String(bytes, Charsets.ISO_8859_1)
        val out = StringBuilder()
        val skipDest = setOf("fonttbl", "colortbl", "stylesheet", "info", "pict", "header", "footer", "listtable", "listoverridetable", "rsidtbl", "generator", "themedata", "colorschememapping", "datastore", "latentstyles", "fldinst")
        val stack = ArrayDeque<Boolean>() // true = skipping
        var skipping = false
        var i = 0
        var ucSkip = 1
        while (i < s.length) {
            val c = s[i]
            when (c) {
                '{' -> { stack.addLast(skipping); i++ }
                '}' -> { skipping = if (stack.isEmpty()) false else stack.removeLast(); i++ }
                '\\' -> {
                    i++
                    if (i >= s.length) break
                    val n = s[i]
                    when {
                        n == '\\' || n == '{' || n == '}' -> { if (!skipping) out.append(n); i++ }
                        n == '\'' -> { val hex = s.substring(i + 1, minOf(i + 3, s.length)); if (!skipping) hex.toIntOrNull(16)?.let { out.append(String(byteArrayOf(it.toByte()), charset("windows-1252"))) }; i += 3 }
                        n == '*' -> { skipping = true; i++ }
                        n == '~' -> { if (!skipping) out.append(' '); i++ }
                        n.isLetter() -> {
                            var j = i
                            while (j < s.length && s[j].isLetter()) j++
                            val word = s.substring(i, j)
                            var k = j
                            if (k < s.length && (s[k] == '-' || s[k].isDigit())) { k++; while (k < s.length && s[k].isDigit()) k++ }
                            val param = s.substring(j, k).toIntOrNull()
                            if (k < s.length && s[k] == ' ') k++
                            when (word) {
                                "par", "line" -> if (!skipping) out.append('\n')
                                "tab" -> if (!skipping) out.append('\t')
                                "emdash" -> if (!skipping) out.append('—')
                                "endash" -> if (!skipping) out.append('–')
                                "lquote" -> if (!skipping) out.append('‘')
                                "rquote" -> if (!skipping) out.append('’')
                                "ldblquote" -> if (!skipping) out.append('“')
                                "rdblquote" -> if (!skipping) out.append('”')
                                "bullet" -> if (!skipping) out.append('•')
                                "uc" -> ucSkip = param ?: 1
                                "u" -> { if (!skipping && param != null) out.append((if (param < 0) param + 65536 else param).toChar()); k = minOf(s.length, k + ucSkip) }
                                else -> if (word in skipDest) skipping = true
                            }
                            i = k
                        }
                        else -> i++
                    }
                }
                '\r', '\n' -> i++
                else -> { if (!skipping) out.append(c); i++ }
            }
        }
        return openTxt(out.toString().toByteArray(Charsets.UTF_8), fallbackTitle)
    }
}

// ============================ MOBI / AZW / AZW3 ============================

object MobiReader {
    private fun u16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)
    private fun u32(b: ByteArray, o: Int) = (u16(b, o) shl 16) or u16(b, o + 2)

    private class Grow(cap: Int) {
        var a = ByteArray(maxOf(cap, 1024)); var n = 0
        fun put(v: Int) { if (n == a.size) a = a.copyOf(a.size * 2); a[n++] = v.toByte() }
        fun bytes() = a.copyOf(n)
    }

    private fun palmDecompress(inp: ByteArray, len: Int, out: Grow) {
        var i = 0
        while (i < len) {
            val c = inp[i++].toInt() and 0xFF
            when {
                c == 0 || c in 9..0x7F -> out.put(c)
                c in 1..8 -> { var k = 0; while (k < c && i < len) { out.put(inp[i++].toInt() and 0xFF); k++ } }
                c >= 0xC0 -> { out.put(' '.code); out.put(c xor 0x80) }
                else -> {
                    if (i >= len) return
                    val d = (c shl 8) or (inp[i++].toInt() and 0xFF)
                    val dist = (d shr 3) and 0x7FF
                    val n = (d and 7) + 3
                    for (k in 0 until n) { if (out.n - dist < 0) return; out.put(out.a[out.n - dist].toInt() and 0xFF) }
                }
            }
        }
    }

    private fun trailing(rec: ByteArray, flags: Int): Int {
        var num = 0
        var f = flags shr 1
        while (f != 0) {
            if (f and 1 != 0) {
                var pos = rec.size - num
                var result = 0; var shift = 0
                while (true) {
                    pos--
                    if (pos < 0) break
                    val v = rec[pos].toInt() and 0xFF
                    result = result or ((v and 0x7F) shl shift)
                    shift += 7
                    if (v and 0x80 != 0 || shift >= 28) break
                }
                num += result
            }
            f = f shr 1
        }
        if (flags and 1 != 0) { val p = rec.size - num - 1; if (p >= 0) num += (rec[p].toInt() and 3) + 1 }
        return num
    }

    fun open(file: File, fallbackTitle: String): Publication {
        val data = file.readBytes()
        if (data.size < 80) throw UnsupportedBook("Not a valid MOBI file.")
        val nRec = u16(data, 76)
        val offs = IntArray(nRec) { u32(data, 78 + 8 * it) }
        fun rec(i: Int): ByteArray = data.copyOfRange(offs[i], if (i + 1 < nRec) offs[i + 1] else data.size)

        // Find the KF8 half of a combined file, if any.
        var base = 0
        run {
            val r0 = rec(0)
            if (r0.size > 132 && String(r0, 16, 4, Charsets.ISO_8859_1) == "MOBI") {
                val hl = u32(r0, 20)
                if (u32(r0, 128) and 0x40 != 0) {
                    var p = 16 + hl
                    if (p + 12 <= r0.size && String(r0, p, 4, Charsets.ISO_8859_1) == "EXTH") {
                        val cnt = u32(r0, p + 8); p += 12
                        for (k in 0 until cnt) {
                            if (p + 8 > r0.size) break
                            val t = u32(r0, p); val l = u32(r0, p + 4)
                            if (t == 121 && l >= 12) {
                                val b = u32(r0, p + 8)
                                for (cand in intArrayOf(b, b + 1)) {
                                    if (cand in 1 until nRec) {
                                        val r = rec(cand)
                                        if (r.size > 40 && String(r, 16, 4, Charsets.ISO_8859_1) == "MOBI" && u32(r, 36) == 8) { base = cand; break }
                                    }
                                }
                            }
                            p += l
                        }
                    }
                }
            }
        }

        val r0 = rec(base)
        if (r0.size < 24 || String(r0, 16, 4, Charsets.ISO_8859_1) != "MOBI") throw UnsupportedBook("Not a valid MOBI file.")
        val comp = u16(r0, 0)
        val textRecs = u16(r0, 8)
        val encryption = u16(r0, 12)
        val hdrLen = u32(r0, 20)
        val encoding = u32(r0, 28)
        val version = u32(r0, 36)
        val firstImage = if (r0.size >= 112) u32(r0, 108) else -1
        val exthFlags = if (r0.size >= 132) u32(r0, 128) else 0
        val extra = if (r0.size >= 244 && hdrLen >= 228) u16(r0, 242) else 0
        if (encryption != 0) throw UnsupportedBook("This book is DRM-protected, so Bookee can't open it.")
        if (comp != 1 && comp != 2) throw UnsupportedBook("This MOBI uses an unsupported compression (HUFF/CDIC).")

        var title = fallbackTitle
        var author: String? = null
        var coverOffset = -1
        if (exthFlags and 0x40 != 0) {
            var p = 16 + hdrLen
            if (p + 12 <= r0.size && String(r0, p, 4, Charsets.ISO_8859_1) == "EXTH") {
                val cnt = u32(r0, p + 8); p += 12
                for (k in 0 until cnt) {
                    if (p + 8 > r0.size) break
                    val t = u32(r0, p); val l = u32(r0, p + 4)
                    if (l < 8 || p + l > r0.size) break
                    val v = r0.copyOfRange(p + 8, p + l)
                    when (t) {
                        100 -> author = String(v, Charsets.UTF_8).trim().ifEmpty { null }
                        201 -> if (v.size >= 4) coverOffset = u32(v, 0)
                        503 -> String(v, Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }?.let { title = it }
                    }
                    p += l
                }
            }
        }
        if (title == fallbackTitle && r0.size > 92) {
            val no = u32(r0, 84); val nl = u32(r0, 88)
            if (nl in 1..500 && no >= 0 && no + nl <= r0.size) String(r0, no, nl, Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }?.let { title = it }
        }

        // Text
        val out = Grow(u32(r0, 4).coerceIn(1024, 64 shl 20))
        for (i in 1..textRecs) {
            if (base + i >= nRec) break
            val rec = rec(base + i)
            val len = rec.size - trailing(rec, extra)
            if (len <= 0) continue
            if (comp == 2) palmDecompress(rec, len, out) else for (k in 0 until len) out.put(rec[k].toInt() and 0xFF)
        }
        val textBytes = out.bytes()

        // Images: records after the text that look like pictures, counted from the first image record.
        fun isImg(i: Int): Boolean { if (i < 0 || i >= nRec) return false; val r = rec(i); return PubUtil.sniffImage(r) != null }
        var imgBase = if (firstImage in base until nRec && isImg(firstImage)) firstImage else -1
        if (imgBase < 0) { var i = base + textRecs + 1; while (i < nRec && !isImg(i)) i++; imgBase = if (i < nRec) i else -1 }
        fun image(n: Int): Res? {
            if (imgBase < 0) return null
            val idx = imgBase + n - 1
            if (idx !in 0 until nRec) return null
            val b = rec(idx)
            return PubUtil.sniffImage(b)?.let { Res(b, it) }
        }

        val enc = if (encoding == 65001) Charsets.UTF_8 else charset("windows-1252")
        val chapters = ArrayList<Pair<String?, String>>()

        if (version >= 8) {
            var text = String(textBytes, enc)
            val last = text.lastIndexOf("</html>", ignoreCase = true)
            if (last > 0) text = text.substring(0, last + 7)
            text = Regex("""kindle:embed:([0-9A-Za-z]+)(\?mime=[^"')\s]*)?""").replace(text) { m ->
                "/img/" + (m.groupValues[1].uppercase().toIntOrNull(32) ?: 0)
            }
            text = Regex("""<link[^>]*>""", RegexOption.IGNORE_CASE).replace(text, "")
            val starts = Regex("<html[\\s>]", RegexOption.IGNORE_CASE).findAll(text).map { it.range.first }.toList()
            if (starts.isEmpty()) chapters += null to PubUtil.page(text, title)
            else starts.forEachIndexed { k, s -> chapters += null to text.substring(s, if (k + 1 < starts.size) starts[k + 1] else text.length) }
        } else {
            // Old-style MOBI: positions in links are byte offsets into the text.
            var s = String(textBytes, Charsets.ISO_8859_1)
            val targets = Regex("""(?i)filepos\s*=\s*["']?0*(\d+)""").findAll(s).mapNotNull { it.groupValues[1].toIntOrNull() }.filter { it in 0..s.length }.toSortedSet()
            if (targets.isNotEmpty()) {
                val sb = StringBuilder(s.length + targets.size * 24)
                var prev = 0
                for (t in targets) { sb.append(s, prev, t); sb.append("<a id=\"fp").append(t).append("\"></a>"); prev = t }
                sb.append(s, prev, s.length)
                s = sb.toString()
            }
            s = Regex("""(?i)filepos\s*=\s*["']?0*(\d+)["']?""").replace(s) { "href=\"#fp${it.groupValues[1]}\"" }
            s = Regex("""(?i)\brecindex\s*=\s*["']?0*(\d+)["']?""").replace(s) { "src=\"/img/${it.groupValues[1]}\"" }
            val text = String(s.toByteArray(Charsets.ISO_8859_1), enc)
            val parts = text.split(Regex("(?i)<mbp:pagebreak\\s*/?>"))
            var carry = ""
            parts.forEachIndexed { k, p ->
                val visible = p.replace(Regex("<[^>]*>"), "").trim()
                if (visible.length < 30 && !p.contains("<img", ignoreCase = true) && k < parts.size - 1) { carry += p; return@forEachIndexed }
                if (visible.isNotEmpty() || p.contains("<img", ignoreCase = true)) chapters += null to ("<html><head><meta charset=\"utf-8\"></head><body>" + carry + p + "</body></html>")
                carry = ""
            }
        }
        if (chapters.isEmpty()) throw UnsupportedBook("No readable text found in this book.")

        // Table of contents from the first heading of each chapter.
        val named = chapters.map { (_, html) -> PubUtil.firstHeading(html) to html }
        val finalChapters = named.map { (h, html) -> h to html }
        val pub = PubUtil.memory(
            title, author, finalChapters,
            object : HashMap<String, Res>() {
                override fun get(key: String): Res? {
                    val m = Regex("""img/(\d+)""").matchEntire(key) ?: return null
                    return image(m.groupValues[1].toInt())
                }
            },
            {
                val c = if (coverOffset >= 0 && imgBase >= 0) image(coverOffset + 1) else image(1)
                c?.bytes
            },
        )
        return pub
    }
}
