package com.bhullarp.milesbook

/**
 * Google Drive backup = files Prem saves himself via Android share/storage
 * intents. No Firebase, no cloud account, no paid plan.
 * Backup contains extracted trip details only — never photos (deleted).
 * JSON is the restore format; CSV is for viewing in Sheets/Excel.
 * Restore accepts either file.
 */
object BackupCodec {
    const val FORMAT = "milesbook-backup"
    const val FORMAT_VERSION = 1

    val FIELDS = listOf(
        "id", "createdAt", "manifest", "trailerNumber",
        "loadAtCompany", "loadAtCity", "loadAtProv",
        "delToCompany", "delToCity", "delToProv",
        "pickupDate", "pickupTime", "deliveryDate", "deliveryTime",
        "loadedMiles", "emptyMiles", "bobtailMiles", "totalMiles",
        "commodity", "extraStops", "specialInstructions", "rawText"
    )

    private fun values(t: Trip): List<String> = listOf(
        t.id, t.createdAt.toString(), t.manifest, t.trailerNumber,
        t.loadAtCompany, t.loadAtCity, t.loadAtProv,
        t.delToCompany, t.delToCity, t.delToProv,
        t.pickupDate, t.pickupTime, t.deliveryDate, t.deliveryTime,
        t.loadedMiles.toString(), t.emptyMiles.toString(), t.bobtailMiles.toString(),
        t.totalMiles.toString(), t.commodity, t.extraStops, t.specialInstructions, t.rawText
    )

    private fun tripFrom(m: Map<String, String>): Trip? {
        val id = m["id"]?.takeIf { it.isNotBlank() } ?: return null
        fun s(k: String) = m[k] ?: ""
        fun i(k: String) = m[k]?.filter { it.isDigit() || it == '-' }?.toIntOrNull() ?: 0
        return Trip(
            id = id, createdAt = m["createdAt"]?.toLongOrNull() ?: System.currentTimeMillis(),
            manifest = s("manifest"), loadAtCompany = s("loadAtCompany"),
            loadAtCity = s("loadAtCity"), loadAtProv = s("loadAtProv"),
            delToCompany = s("delToCompany"), delToCity = s("delToCity"), delToProv = s("delToProv"),
            pickupDate = s("pickupDate"), pickupTime = s("pickupTime"),
            deliveryDate = s("deliveryDate"), deliveryTime = s("deliveryTime"),
            extraStops = s("extraStops"), commodity = s("commodity"),
            loadedMiles = i("loadedMiles"), emptyMiles = i("emptyMiles"), bobtailMiles = i("bobtailMiles"),
            trailerNumber = s("trailerNumber"), specialInstructions = s("specialInstructions"),
            rawText = s("rawText")
        )
    }

    // ---------- JSON ----------
    fun toJson(trips: List<Trip>, exportedAt: Long = System.currentTimeMillis()): String = buildString {
        append("{\n  \"format\": \"$FORMAT\",\n  \"version\": $FORMAT_VERSION,\n")
        append("  \"exportedAt\": $exportedAt,\n  \"trips\": [")
        trips.forEachIndexed { idx, t ->
            if (idx > 0) append(",")
            append("\n    {")
            FIELDS.zip(values(t)).forEachIndexed { j, (k, v) ->
                if (j > 0) append(",")
                append("\n      \"$k\": ")
                if (k in setOf("createdAt", "loadedMiles", "emptyMiles", "bobtailMiles", "totalMiles")) append(v)
                else append("\"").append(jsonEscape(v)).append("\"")
            }
            append("\n    }")
        }
        if (trips.isNotEmpty()) append("\n  ")
        append("]\n}\n")
    }

    private fun jsonEscape(s: String): String = buildString {
        for (c in s) when (c) {
            '"' -> append("\\\""); '\\' -> append("\\\\")
            '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
            else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
        }
    }

    fun fromJson(text: String): List<Trip> {
        val root = JsonParser(text).parse() as? Map<*, *> ?: error("Not a MilesBook backup file")
        val arr = root["trips"] as? List<*> ?: error("Backup file has no trips")
        return arr.mapNotNull { item ->
            val obj = item as? Map<*, *> ?: return@mapNotNull null
            tripFrom(obj.entries.associate { (k, v) -> k.toString() to (v?.toString() ?: "") })
        }
    }

    /** Minimal JSON parser (objects/arrays/strings/numbers/booleans/null) — no library needed. */
    private class JsonParser(private val s: String) {
        private var i = 0
        fun parse(): Any? { val v = value(); ws(); return v }
        private fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
        private fun value(): Any? {
            ws(); if (i >= s.length) error("Unexpected end of backup file")
            return when (s[i]) {
                '{' -> obj(); '[' -> arr(); '"' -> str()
                't' -> { expect("true"); true }; 'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }; else -> num()
            }
        }
        private fun expect(w: String) { require(s.startsWith(w, i)) { "Bad backup file" }; i += w.length }
        private fun obj(): Map<String, Any?> {
            val m = linkedMapOf<String, Any?>(); i++; ws()
            if (i < s.length && s[i] == '}') { i++; return m }
            while (true) {
                ws(); val k = str(); ws(); require(i < s.length && s[i] == ':') { "Bad backup file" }; i++
                m[k] = value(); ws()
                if (i < s.length && s[i] == ',') { i++; continue }
                require(i < s.length && s[i] == '}') { "Bad backup file" }; i++; return m
            }
        }
        private fun arr(): List<Any?> {
            val l = mutableListOf<Any?>(); i++; ws()
            if (i < s.length && s[i] == ']') { i++; return l }
            while (true) {
                l += value(); ws()
                if (i < s.length && s[i] == ',') { i++; continue }
                require(i < s.length && s[i] == ']') { "Bad backup file" }; i++; return l
            }
        }
        private fun str(): String {
            require(i < s.length && s[i] == '"') { "Bad backup file" }; i++
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= s.length) break
                        when (val e = s[i++]) {
                            'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000C')
                            'u' -> { sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4 }
                            else -> sb.append(e)
                        }
                    }
                    else -> sb.append(c)
                }
            }
            error("Unterminated string in backup file")
        }
        private fun num(): Number {
            val start = i
            while (i < s.length && s[i] in "-+0123456789.eE") i++
            val t = s.substring(start, i)
            return t.toLongOrNull() ?: t.toDoubleOrNull() ?: error("Bad number in backup file")
        }
    }

    // ---------- CSV ----------
    fun toCsv(trips: List<Trip>): String = buildString {
        append(FIELDS.joinToString(",") { csvEscape(it) }).append("\r\n")
        for (t in trips) append(values(t).joinToString(",") { csvEscape(it) }).append("\r\n")
    }

    private fun csvEscape(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' })
            "\"" + s.replace("\"", "\"\"") + "\"" else s

    fun fromCsv(text: String): List<Trip> {
        val rows = parseCsv(text).filter { it.any { c -> c.isNotBlank() } }
        if (rows.isEmpty()) return emptyList()
        val header = rows.first().map { it.trim() }
        require("id" in header && "manifest" in header) { "Not a MilesBook CSV backup" }
        return rows.drop(1).mapNotNull { row ->
            tripFrom(header.zip(row + List(maxOf(0, header.size - row.size)) { "" }).toMap())
        }
    }

    private fun parseCsv(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>(); var row = mutableListOf<String>()
        val cell = StringBuilder(); var quoted = false; var i = 0
        fun endCell() { row += cell.toString(); cell.clear() }
        fun endRow() { endCell(); rows += row; row = mutableListOf() }
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                !quoted && c == ',' -> endCell()
                !quoted && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    endRow()
                }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
        return rows
    }

    /** Restore entry point: JSON or CSV, by content. */
    fun parseBackup(text: String): List<Trip> =
        if (text.trimStart().startsWith("{")) fromJson(text) else fromCsv(text)
}
