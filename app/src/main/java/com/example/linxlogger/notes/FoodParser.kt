package com.example.linxlogger.notes

import java.util.Locale

/** One food of a meal note: [name] (lower case), [amount] in [unit]; [amount] null = no amount written. */
data class FoodItem(val name: String, val amount: Double?, val unit: String) {
    /** The food's identity: name + unit ("bejgli|db"); amounts of the same key can be compared. */
    val key: String get() = "$name|$unit"
}

/** What a meal note's first line says was eaten. */
data class ParsedMeal(val items: List<FoodItem>) {
    /** Every item has an amount (only then the meal can tell anything about a food). */
    val countable: Boolean get() = items.isNotEmpty() && items.all { it.amount != null }

    /** The one item of a single-food meal with an amount, or null (mixed or uncountable). */
    val single: FoodItem? get() = items.singleOrNull()?.takeIf { it.amount != null }

    /** Identity of a repeated identical combination ("bejgli|db|2+kakaó|bögre|1"), or null unless countable with ≥ 2 items. */
    val comboKey: String? get() =
        if (countable && items.size > 1) items.map { "${it.key}|${FoodParser.amountText(it.amount!!)}" }.sorted().joinToString("+") else null
}

/**
 * M22 (2026-12-31, user): reads the foods and amounts out of a meal note's free text — no extra fields. Pure, unit-tested.
 *
 * - The **first line** is the food; later lines are comments.
 * - Items are split by "+", ",", ";", " és ", " meg ", and a last word ending in -val/-vel ("fél pizza kólával").
 * - An item = optional amount (digits, "1,5", "1/2", "2x", Hungarian number words incl. fél / másfél / negyed),
 *   optional unit ([UNITS]; none = piece "db"; dkg/kg → g, dl/cl/l → ml), then the name.
 * - The accusative -t is trimmed only where it's safe (-át/-ét, a vowel + t); other forms stay as typed.
 */
object FoodParser {
    private val WORD_NUMBERS = mapOf(
        "egy" to 1.0, "két" to 2.0, "kettő" to 2.0, "három" to 3.0, "négy" to 4.0, "öt" to 5.0, "hat" to 6.0,
        "hét" to 7.0, "nyolc" to 8.0, "kilenc" to 9.0, "tíz" to 10.0, "fél" to 0.5, "másfél" to 1.5,
        "negyed" to 0.25, "háromnegyed" to 0.75,
    )

    /** Unit words → (canonical unit, factor). */
    val UNITS: Map<String, Pair<String, Double>> = buildMap {
        for (w in listOf("db", "db.", "darab", "drb")) put(w, "db" to 1.0)
        for (w in listOf("szelet", "szel")) put(w, "szelet" to 1.0)
        for (w in listOf("g", "gr", "gr.", "gramm")) put(w, "g" to 1.0)
        put("dkg", "g" to 10.0); put("kg", "g" to 1000.0); put("kiló", "g" to 1000.0)
        put("ml", "ml" to 1.0); put("cl", "ml" to 10.0); put("dl", "ml" to 100.0)
        for (w in listOf("l", "liter")) put(w, "ml" to 1000.0)
        for (w in listOf("evőkanál", "ek", "ek.")) put(w, "evőkanál" to 1.0)
        for (w in listOf("teáskanál", "tk", "tk.")) put(w, "teáskanál" to 1.0)
        for (w in listOf("pohár", "bögre", "csésze", "tányér", "tál", "adag", "marék", "doboz", "üveg", "kanál",
            "gombóc", "csomag", "szem", "korty", "tasak", "kocka", "rúd")) put(w, w to 1.0)
    }

    private val NUMBER = Regex("""^(\d+(?:[.,]\d+)?)(?:/(\d+))?(?:x|×)?$""")
    /** "150g", "2db", "1,5dl": a number glued to a unit. */
    private val GLUED = Regex("""^(\d+(?:[.,]\d+)?)([a-záéíóöőúüű.]+)$""")
    /** "+", ";", " és ", " meg ", or a comma that isn't a decimal comma ("1,5 dl"). */
    private val SPLIT = Regex("""\s*(?:\+|;|(?<!\d),|,(?!\d)|\s+és\s+|\s+meg\s+)\s*""")

    fun parse(text: String): ParsedMeal {
        val first = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return ParsedMeal(emptyList())
        val cleaned = first.lowercase(Locale.ROOT).replace(Regex("""\([^)]*\)"""), " ").replace(Regex("""[!?:"„”]"""), " ")
        val items = mutableListOf<FoodItem>()
        for (part in cleaned.split(SPLIT)) {
            val words = part.trim().trimEnd('.').split(Regex("""\s+""")).filter { it.isNotEmpty() }.toMutableList()
            if (words.isEmpty()) continue
            // A last word in -val/-vel (not the only word) is a food of its own: "pizza kólával" = pizza + kóla.
            var with: String? = null
            if (words.size > 1) instrumentalStem(words.last())?.let { with = it; words.removeAt(words.lastIndex) }
            item(words)?.let { items += it }
            with?.let { items += FoodItem(it, null, "db") }
        }
        return ParsedMeal(items)
    }

    private fun item(words: MutableList<String>): FoodItem? {
        var amount: Double? = null
        var unit = "db"
        var factor = 1.0
        var i = 0
        number(words.getOrNull(0))?.let { amount = it; i = 1 } ?: GLUED.matchEntire(words[0])?.let { m ->
            val u = UNITS[m.groupValues[2]]
            if (u != null) { amount = m.groupValues[1].replace(',', '.').toDouble(); unit = u.first; factor = u.second; i = 1 }
        }
        // A unit word after a plain number: "2 szelet", "fél kiló".
        if (amount != null && i == 1 && unit == "db") {
            UNITS[words.getOrNull(1)]?.let { unit = it.first; factor = it.second; i = 2 }
        }
        val nameWords = words.drop(i)
        if (nameWords.isEmpty()) return null
        val name = nameWords.dropLast(1).plus(accusativeStem(nameWords.last())).joinToString(" ").trim()
        if (name.isBlank()) return null
        return FoodItem(name, amount?.let { it * factor }, unit)
    }

    private fun number(w: String?): Double? {
        if (w == null) return null
        WORD_NUMBERS[w]?.let { return it }
        val m = NUMBER.matchEntire(w) ?: return null
        val n = m.groupValues[1].replace(',', '.').toDouble()
        val d = m.groupValues[2].takeIf { it.isNotEmpty() }?.toDouble()
        return if (d != null && d > 0) n / d else n
    }

    private fun lengthenedBack(stem: String): String = when {
        stem.endsWith("á") -> stem.dropLast(1) + "a"
        stem.endsWith("é") -> stem.dropLast(1) + "e"
        else -> stem
    }

    /** "kólával" → "kóla", "teával" → "tea", "sajttal" → "sajt", "kenyérrel" → "kenyér"; null if not -val/-vel. */
    fun instrumentalStem(w: String): String? {
        if (w.length < 5) return null
        Regex("""^(.+?)([bcdfghjklmnprstvzy])\2[ae]l$""").matchEntire(w)?.let { return it.groupValues[1] + it.groupValues[2] }
        if (w.endsWith("val") || w.endsWith("vel")) {
            val stem = w.dropLast(3)
            if (stem.isNotEmpty() && stem.last() in "aáeéiíoóöőuúüű") return lengthenedBack(stem)
        }
        return null
    }

    /** "pizzát" → "pizza", "bejglit" → "bejgli", "kakaót" → "kakaó"; anything else unchanged. */
    fun accusativeStem(w: String): String {
        if (w.length < 4 || !w.endsWith("t")) return w
        val stem = w.dropLast(1)
        return when (stem.last()) {
            'á', 'é' -> lengthenedBack(stem)
            'i', 'í', 'ó', 'ő', 'ú', 'ű', 'ü' -> stem
            else -> w
        }
    }

    /** "2", "0,5", "1,25". */
    fun amountText(a: Double): String =
        if (a == Math.floor(a)) a.toLong().toString() else String.format(Locale.US, "%.2f", a).trimEnd('0').replace('.', ',')

    /**
     * The line under a meal note's text while typing (2026-12-31): what was understood and whether it can count for the
     * food list.
     */
    fun preview(text: String): String {
        val p = parse(text)
        return when {
            text.isBlank() -> "Első sor: az étel mennyiséggel, pl. „2 bejgli”, „150 g rizs”. A többi sor megjegyzés."
            p.items.isEmpty() -> "Nem ismertem fel ételt."
            p.single != null -> "Felismerve: ${describe(p)}"
            p.countable -> "Felismerve: ${describe(p)} — vegyes étkezés, csak ugyanilyen összeállítással vethető össze."
            else -> "Felismerve: ${describe(p)} — mennyiség nélkül nem kerül az ételek közé."
        }
    }

    /** For the note window: "2 db bejgli + 0,5 db pizza + kóla (mennyiség nélkül)". */
    fun describe(p: ParsedMeal): String = p.items.joinToString(" + ") {
        if (it.amount == null) "${it.name} (mennyiség nélkül)" else "${amountText(it.amount)} ${it.unit} ${it.name}"
    }
}
