package com.bhullarp.milesbook

/** Fields extracted from Omnitracs PRE PLANNED LOAD photos. All editable before save. */
data class ParsedTrip(
    var manifest: String = "",
    var loadAtCompany: String = "",
    var loadAtCity: String = "",
    var loadAtProv: String = "",
    var delToCompany: String = "",
    var delToCity: String = "",
    var delToProv: String = "",
    var pickupDate: String = "",
    var pickupTime: String = "",
    var deliveryDate: String = "",
    var deliveryTime: String = "",
    var extraStops: String = "",
    var commodity: String = "",
    var loadedMiles: String = "",
    var emptyMiles: String = "",
    var bobtailMiles: String = "",
    var trailerNumber: String = "",
    var specialInstructions: String = "",
    var rawText: String = ""
) {
    fun totalMiles(): Int =
        listOf(loadedMiles, emptyMiles, bobtailMiles).sumOf { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }

    /** Fill empty fields from [other]; never overwrite a value already found. */
    fun mergeFrom(other: ParsedTrip) {
        if (manifest.isBlank()) manifest = other.manifest
        if (loadAtCompany.isBlank()) loadAtCompany = other.loadAtCompany
        if (loadAtCity.isBlank()) loadAtCity = other.loadAtCity
        if (loadAtProv.isBlank()) loadAtProv = other.loadAtProv
        if (delToCompany.isBlank()) delToCompany = other.delToCompany
        if (delToCity.isBlank()) delToCity = other.delToCity
        if (delToProv.isBlank()) delToProv = other.delToProv
        if (pickupDate.isBlank()) pickupDate = other.pickupDate
        if (pickupTime.isBlank()) pickupTime = other.pickupTime
        if (deliveryDate.isBlank()) deliveryDate = other.deliveryDate
        if (deliveryTime.isBlank()) deliveryTime = other.deliveryTime
        if (extraStops.isBlank()) extraStops = other.extraStops
        if (commodity.isBlank()) commodity = other.commodity
        if (loadedMiles.isBlank()) loadedMiles = other.loadedMiles
        if (emptyMiles.isBlank()) emptyMiles = other.emptyMiles
        if (bobtailMiles.isBlank()) bobtailMiles = other.bobtailMiles
        if (trailerNumber.isBlank()) trailerNumber = other.trailerNumber
        if (specialInstructions.isBlank()) specialInstructions = other.specialInstructions
        rawText = listOf(rawText, other.rawText).filter { it.isNotBlank() }.joinToString("\n--- page ---\n")
    }
}

/**
 * Parses OCR text from Midland/Omnitracs preplan screens, e.g.
 *   PRE PLANNED LOAD / MANIFEST #: 3582345
 *   LOAD AT: THE NALCO COMPANY / BURLINGTON ON
 *   DEL TO: IRVING PULP & PAPER / ST JOHN NB
 *   PICK UP DATE: 06/10 TO 06/10 (MM/DD) / PICK UP TIME: 09:00 TO 09:00
 *   DELIVERY TIME: 00:01 TO 23:59 / EXTRA STOPS: P/U 00 DROPS 00
 *   COMMODITY: FRENCH FRY / LOADED MILES: 0090
 *   SPECIAL INSTRUCTIONS: 954287 LOADED IN NEW ANNAN BRING TO VERSA MONC
 * OCR is imperfect (glare, angle, rotation), so every field stays editable.
 */
object PreplanParser {
    private val PROVINCES = setOf(
        "ON", "NB", "NS", "PE", "NL", "QC", "MB", "SK", "AB", "BC", "YT", "NT", "NU",
        // US states commonly on Midland lanes
        "NY", "PA", "OH", "MI", "ME", "VT", "NH", "MA", "NJ", "IL", "IN", "WI", "MN", "IA", "MO", "KY", "TN", "VA", "WV", "MD", "DE", "CT", "RI"
    )

    fun parse(raw: String): ParsedTrip {
        val t = ParsedTrip(rawText = raw)
        // Normalise: uppercase, collapse spaces, common OCR fixes
        val lines = raw.lines().map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }
        val upper = lines.map { it.uppercase() }
        val joined = upper.joinToString("\n")

        fun afterLabel(label: Regex): String? {
            for (line in upper) {
                val m = label.find(line) ?: continue
                val rest = line.substring(m.range.last + 1).trim().trim(':', '-', '_').trim()
                if (rest.isNotEmpty()) return rest
            }
            return null
        }
        fun clean(s: String?) = (s ?: "").trim().trim('_', '-', ' ').replace(Regex("_{2,}.*$"), "").trim()

        // Manifest
        t.manifest = Regex("MANIFEST\\s*#?\\s*:?\\s*(\\d{5,})").find(joined)?.groupValues?.get(1) ?: ""

        // LOAD AT / DEL TO: company on label line, city (+prov) on next line(s)
        fun place(label: String): Triple<String, String, String> {
            val idx = upper.indexOfFirst { it.startsWith(label) }
            if (idx < 0) return Triple("", "", "")
            var company = clean(upper[idx].substringAfter(label).trimStart(':', ' '))
            var city = ""; var prov = ""
            // following lines until next known label
            val stop = listOf("DEL TO", "PICK UP", "DELIVERY", "EXTRA STOPS", "COMMODITY", "LOADED", "EMPTY", "BOBTAIL", "SPECIAL", "MANIFEST")
            for (j in idx + 1 until minOf(idx + 4, upper.size)) {
                val l = clean(upper[j])
                if (stop.any { l.startsWith(it) }) break
                val words = l.split(" ")
                when {
                    words.size == 1 && words[0] in PROVINCES -> prov = words[0]
                    words.size >= 2 && words.last() in PROVINCES && city.isBlank() -> {
                        city = words.dropLast(1).joinToString(" "); prov = words.last()
                    }
                    city.isBlank() -> city = l
                    company.isBlank() -> company = l
                }
            }
            // company sometimes wraps and city line contains prov only; keep as found
            return Triple(titleCase(company), titleCase(city), prov)
        }
        place("LOAD AT").let { t.loadAtCompany = it.first; t.loadAtCity = it.second; t.loadAtProv = it.third }
        place("DEL TO").let { t.delToCompany = it.first; t.delToCity = it.second; t.delToProv = it.third }
        if (t.delToCompany.isBlank()) place("DELIVER TO").let { t.delToCompany = it.first; t.delToCity = it.second; t.delToProv = it.third }

        // Dates / times (keep the window exactly as shown)
        t.pickupDate = clean(afterLabel(Regex("PICK\\s*UP DATE"))).replace(Regex("\\(MM/DD\\)"), "").trim()
        t.pickupTime = clean(afterLabel(Regex("PICK\\s*UP TIME"))).replace(Regex("\\(HH:MM\\)"), "").trim()
        t.deliveryDate = clean(afterLabel(Regex("DELIVERY DATE"))).replace(Regex("\\(MM/DD\\)"), "").trim()
        t.deliveryTime = clean(afterLabel(Regex("DELIVERY TIME"))).replace(Regex("\\(HH:MM\\)"), "").trim()

        t.extraStops = clean(afterLabel(Regex("EXTRA STOPS")))
        t.commodity = titleCase(clean(afterLabel(Regex("COMMODITY"))).substringBefore(" CUSTOMER").trim())

        fun miles(label: String): String {
            val v = Regex("$label\\s*(?:MILES?|MI)?\\s*:?\\s*0*(\\d{1,5})").find(joined)?.groupValues?.get(1)
            return v?.toIntOrNull()?.toString() ?: ""
        }
        t.loadedMiles = miles("LOADED")
        t.emptyMiles = miles("EMPTY")
        t.bobtailMiles = miles("BOBTAIL")
        if (t.loadedMiles.isBlank() && t.emptyMiles.isBlank() && t.bobtailMiles.isBlank()) {
            // generic "MILES: 0090" with no qualifier -> loaded (most common on preplan)
            Regex("(?<!\\w)MILES?\\s*:?\\s*0*(\\d{1,5})").find(joined)?.let {
                t.loadedMiles = it.groupValues[1].toIntOrNull()?.toString() ?: ""
            }
        }

        // Special instructions: label line + following lines until end / separator
        val siIdx = upper.indexOfFirst { it.contains("SPECIAL INSTRUCTIONS") }
        if (siIdx >= 0) {
            val parts = mutableListOf<String>()
            parts += clean(upper[siIdx].substringAfter("SPECIAL INSTRUCTIONS").trimStart(':', ' '))
            for (j in siIdx + 1 until upper.size) {
                val l = clean(upper[j])
                if (l.startsWith("___") || l.all { it == '_' || it == '-' }) break
                parts += l
            }
            t.specialInstructions = parts.filter { it.isNotBlank() }.joinToString(" ")
        }

        // Trailer number: explicit label first, else leading number in special instructions
        t.trailerNumber =
            Regex("(?:TRAILER|TRLR|TRL)\\s*(?:#|NO\\.?|NUMBER)?\\s*:?\\s*([A-Z]{0,4}\\d{4,})").find(joined)?.groupValues?.get(1)
                ?: Regex("^\\s*([A-Z]{0,4}\\d{5,})\\b").find(t.specialInstructions)?.groupValues?.get(1)
                ?: ""
        // Don't mistake the manifest itself for a trailer
        if (t.trailerNumber == t.manifest) t.trailerNumber = ""
        return t
    }

    private fun titleCase(s: String): String =
        s.lowercase().split(" ").joinToString(" ") { w ->
            w.replaceFirstChar { it.uppercase() }
        }.trim()
}
