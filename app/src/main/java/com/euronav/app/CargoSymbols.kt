package com.euronav.app

/** A rakományhoz illő jel; ismeretlen árunál doboz. A szavak elejét nézi, a „!” végű csak teljes szóra illik. */
fun cargoSymbol(cargo: String): String {
    val words = cargo.lowercase().split(' ', '-', ',', '(', ')', '/').filter { it.isNotEmpty() }
    fun fits(key: String) = if (key.endsWith("!")) key.dropLast(1) in words else words.any { it.startsWith(key) }
    return CARGO_SYMBOLS.firstOrNull { (keys, _) -> keys.any(::fits) }?.second ?: "📦"
}

private val CARGO_SYMBOLS = listOf(
    listOf("traktor", "kombájn", "mezőgazdasági") to "🚜",
    listOf("rönk", "farönk", "fűrész", "faáru", "faanyag", "deszka", "gerenda", "faforgács", "erdészeti", "tűzifa") to "🪵",
    listOf("benzin", "dízel", "gázolaj", "üzemanyag", "kerozin", "lpg", "olaj") to "🛢",
    listOf("robban", "vegyi", "sav!", "kénsav", "sósav", "mérg", "klór", "cianid", "hexán", "nitro", "peszticid") to "☣",
    listOf("hal!", "halfilé", "lazac", "kaviár", "garnéla") to "🐟",
    listOf("hús", "marha", "sertés", "sonka", "kolbász", "csirke") to "🥩",
    listOf("tej", "joghurt", "vaj!") to "🥛",
    listOf("sajt") to "🧀",
    listOf("alma", "körte", "gyümölcs", "narancs", "őszibarack", "szőlő") to "🍎",
    listOf("zöldség", "répa", "burgonya", "krumpli", "paradicsom", "hagyma", "saláta") to "🥕",
    listOf("gabona", "búza", "liszt", "kukorica", "árpa", "szalma", "széna") to "🌾",
    listOf("bor!", "borok!", "sör", "ital", "víz!", "ásványvíz", "üdítő") to "🍾",
    listOf("autó", "jármű", "kocsi", "furgon") to "🚗",
    listOf("dózer", "kotró", "daru", "markoló", "rakodógép", "úthenger") to "🏗",
    listOf("gép", "motor", "turbina", "generátor", "transzformátor", "szivattyú") to "⚙",
    listOf("tégla", "cement", "beton", "homok", "kavics", "kő!", "kövek", "márvány", "cserép") to "🧱",
    listOf("acél", "fém", "vas!", "vascső", "cső", "alumínium", "réz!", "ócskavas") to "🔩",
    listOf("bútor") to "🛋",
    listOf("ruha", "textil", "cipő") to "👕",
    listOf("gyógyszer", "orvosi", "vakcina", "kórházi") to "💊",
    listOf("elektronik", "számítógép", "televízió") to "💻",
    listOf("virág", "növény", "palánta") to "🌱",
    listOf("papír", "könyv", "újság") to "📄",
)
