package com.personal.invoicerenamer

import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.Normalizer

const val DEFAULT_USAGE = "misc"

// ============================================================================
// TEXT HELPERS
// ============================================================================

fun removeDiacritics(text: String): String {
    val decomposed = Normalizer.normalize(text, Normalizer.Form.NFKD)
    val sb = StringBuilder()
    for (c in decomposed) {
        if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) sb.append(c)
    }
    return sb.toString()
}

fun cleanUsage(usage: String?): String {
    val cleaned = (usage ?: "").replace(Regex("[\\\\/:*?\"<>|\\s]+"), "")
    return if (cleaned.isEmpty()) DEFAULT_USAGE else cleaned
}

/** Unify odd spaces and line breaks coming out of the PDF text extractor. */
fun normalizeText(s: String): String =
    s.replace('\u00A0', ' ').replace('\u202F', ' ')
        .replace("\r\n", "\n").replace('\r', '\n')

// ============================================================================
// CONFIG (company -> category), stored in the app's private folder
// ============================================================================

class ConfigManager(private val file: File) {
    private val mappings = LinkedHashMap<String, String>()

    init {
        load()
    }

    @Synchronized
    fun load() {
        mappings.clear()
        if (!file.exists()) return
        for (raw in file.readLines(Charsets.UTF_8)) {
            val line = raw.replace("\uFEFF", "").trim()
            val idx = line.indexOf(',')
            if (idx > 0) {
                val company = line.substring(0, idx).trim()
                val usage = line.substring(idx + 1).trim()
                if (company.isNotEmpty()) {
                    mappings[company] = if (usage.isEmpty()) DEFAULT_USAGE else usage
                }
            }
        }
    }

    @Synchronized
    fun save() {
        val sb = StringBuilder()
        for ((company, usage) in mappings.toSortedMap()) {
            sb.append(company).append(',').append(usage).append('\n')
        }
        file.writeText(sb.toString(), Charsets.UTF_8)
    }

    /** Category for a company; unknown companies are added as 'misc'. */
    @Synchronized
    fun getUsage(company: String): String {
        val existing = mappings[company]
        if (existing != null) return existing
        mappings[company] = DEFAULT_USAGE
        save()
        return DEFAULT_USAGE
    }

    @Synchronized
    fun setUsage(company: String, usage: String) {
        mappings[company] = cleanUsage(usage)
        save()
    }

    @Synchronized
    fun snapshot(): Map<String, String> = LinkedHashMap(mappings)

    @Synchronized
    fun usages(): List<String> = (mappings.values + DEFAULT_USAGE).toSortedSet().toList()
}

// ============================================================================
// PARSING
// ============================================================================

private val OPTS = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)

private fun isValidDate(y: Int, m: Int, d: Int): Boolean {
    if (y < 1 || m < 1 || m > 12 || d < 1) return false
    val leap = (y % 4 == 0 && y % 100 != 0) || y % 400 == 0
    val days = intArrayOf(31, if (leap) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
    return d <= days[m - 1]
}

/** "Datum a cas: DD.MM.YYYY" (also without spaces) -> "YYYYMMDD" or null. */
fun parseDate(text: String): String? {
    val patterns = listOf(
        "D\u00E1tum a \u010Das:\\s*(\\d{2})\\.(\\d{2})\\.(\\d{4})",
        "D\u00E1tum\u010Das:\\s*(\\d{2})\\.(\\d{2})\\.(\\d{4})",
        "D[a\u00E1]tum.{0,20}?\u010Das.{0,20}?(\\d{2})\\.(\\d{2})\\.(\\d{4})"
    )
    for (p in patterns) {
        val m = Regex(p, OPTS).find(text) ?: continue
        val (day, month, year) = m.destructured
        if (isValidDate(year.toInt(), month.toInt(), day.toInt())) return "$year$month$day"
    }
    return null
}

private fun amountToCents(raw: String): String? {
    val cleaned = raw.replace(" ", "").replace("\u00A0", "").replace(",", ".")
    return try {
        BigDecimal(cleaned).multiply(BigDecimal(100)).setScale(0, RoundingMode.HALF_EVEN).toPlainString()
    } catch (e: NumberFormatException) {
        null
    }
}

/** "NA UHRADU EUR 12,50" (also without spaces) -> "1250" (cents) or null. */
fun parseSum(text: String): String? {
    val number = "(\\d[\\d \\u00A0]*(?:[.,]\\d+)?)"
    val patterns = listOf(
        "NA \u00DAHRADU EUR[ \\t\\u00A0]*$number",
        "NA\u00DAHRADUEUR[ \\t\\u00A0]*$number",
        "NA.{0,10}?\u00DAHRADU.{0,10}?EUR\\s*$number"
    )
    for (p in patterns) {
        val m = Regex(p, OPTS).find(text) ?: continue
        val cents = amountToCents(m.groupValues[1])
        if (cents != null) return cents
    }
    return null
}

// Everything from the first of these onwards is dropped from the company name
private val COMPANY_CUT = Regex(
    ",|\\\\|/|s\\.\\s*r\\.\\s*o\\.?|spol\\.|a\\.\\s*s\\.|v\\.\\s*o\\.\\s*s\\.",
    RegexOption.IGNORE_CASE
)

/** First line of the invoice -> CamelCase company name without diacritics. */
fun parseCompany(text: String): String? {
    val lines = text.trim().split("\n")
    if (lines.isEmpty()) return null

    var companyRaw = lines[0].trim()
    val cut = COMPANY_CUT.find(companyRaw)
    if (cut != null) companyRaw = companyRaw.substring(0, cut.range.first)

    val clean = removeDiacritics(companyRaw).trim()
    if (clean.isEmpty()) return null

    var words: List<String>
    if (clean.contains(' ')) {
        words = clean.split(Regex("\\s+"))
    } else {
        // no spaces: split on capital letters (CamelCase input)
        words = Regex("[A-Z]?[a-z]+|[A-Z]+(?=[A-Z][a-z]|\\b)").findAll(clean).map { it.value }.toList()
        if (words.size <= 1) {
            words = clean.split(Regex("[\\d\\W]+")).filter { it.isNotEmpty() }
        }
        if (words.isEmpty()) words = listOf(clean)
    }

    val sb = StringBuilder()
    for (w in words) {
        if (w.isNotEmpty()) sb.append(w.substring(0, 1).uppercase()).append(w.substring(1).lowercase())
    }
    val camel = sb.toString().replace(Regex("[^a-zA-Z0-9]"), "")
    return if (camel.isEmpty()) null else camel
}

// ============================================================================
// ANALYSIS, NAMES
// ============================================================================

class Analysis(val stem: String?, val note: String)

fun analyseText(text: String, config: ConfigManager): Analysis {
    if (text.isBlank()) return Analysis(null, "no text in PDF")
    val date = parseDate(text) ?: return Analysis(null, "date not found")
    val sum = parseSum(text) ?: return Analysis(null, "amount not found")
    val company = parseCompany(text) ?: return Analysis(null, "company not found")
    val usage = cleanUsage(config.getUsage(company))
    return Analysis("${date}_${sum}_${company}_$usage", "")
}

/** stem.pdf, or stem_2.pdf, stem_3.pdf ... if the name is taken (case-insensitive). */
fun uniqueName(stem: String, taken: Set<String>): String {
    var candidate = "$stem.pdf"
    var n = 2
    while (taken.contains(candidate.lowercase())) {
        candidate = "${stem}_$n.pdf"
        n++
    }
    return candidate
}

/** True if the file already is stem.pdf or stem_N.pdf. */
fun isAlreadyNamed(fileStem: String, stem: String): Boolean =
    fileStem == stem || Regex(Regex.escape(stem) + "_\\d+").matches(fileStem)

// ============================================================================
// DUPLICATES: "name.pdf" and "name (1).pdf", "name (2).pdf" ...
// ============================================================================

class DupGroup(val keep: Doc, val dups: List<Doc>)

private val COPY_SUFFIX = Regex("^(.*?)(?: \\((\\d+)\\))?$")

fun findDuplicates(docs: List<Doc>): List<DupGroup> {
    class Member(val n: Int, val doc: Doc)

    val byBase = LinkedHashMap<String, MutableList<Member>>()
    for (doc in docs) {
        if (!doc.name.lowercase().endsWith(".pdf")) continue
        val stem = doc.name.substring(0, doc.name.length - 4)
        val m = COPY_SUFFIX.matchEntire(stem) ?: continue
        val n = m.groupValues[2].toIntOrNull() ?: 0
        byBase.getOrPut(m.groupValues[1].trim().lowercase()) { mutableListOf() }.add(Member(n, doc))
    }

    val groups = ArrayList<DupGroup>()
    for (members in byBase.values) {
        if (members.size < 2) continue
        val sorted = members.sortedWith(compareBy<Member>({ it.n }, { it.doc.name.lowercase() }))
        groups.add(DupGroup(sorted[0].doc, sorted.drop(1).map { it.doc }))
    }
    groups.sortBy { it.keep.name.lowercase() }
    return groups
}
