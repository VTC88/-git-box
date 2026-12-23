package zed.rainxch.details.data.translation

import zed.rainxch.core.domain.repository.CardDescriptionRepository.Options

internal fun descriptionTarget(
    explicit: String?,
    application: String?,
    device: String,
): String {
    val tag =
        sequenceOf(explicit, application, device)
            .firstOrNull { !it.isNullOrBlank() }
            .orEmpty()
            .trim()
            .replace('_', '-')
    val parts = tag.lowercase().split('-')
    return when {
        parts.first() == "zh" && parts.any { it in setOf("hant", "hk", "tw", "mo") } -> "zh-TW"
        parts.first() == "zh" -> "zh-CN"
        parts.first() == "pt" && "br" in parts -> "pt-BR"
        else -> parts.first()
    }
}

private val englishWords = setOf("a", "an", "the", "your", "with", "that", "this", "for", "and", "of", "from", "to", "is")
private val word = Regex("[A-Za-z]+")
private const val SIMPLIFIED = "开软应项这简为个与编网资户务实门发读写译动图库线览页载数处统让链显选优专"
private const val TRADITIONAL = "開軟應項這簡為個與編網資戶務實門發讀寫譯動圖庫線覽頁載數處統讓鏈顯選優專"

internal fun alreadyInDescriptionLanguage(
    text: String,
    target: String,
): Boolean {
    val letters = text.filter(Char::isLetter)
    if (letters.isEmpty()) return true
    val kana = letters.any { it in '\u3041'..'\u30ff' }
    val han = letters.count { it in '\u3400'..'\u9fff' }
    return when (target) {
        "zh-CN", "zh-TW" -> {
            // Leave ambiguous Han-only text to the provider rather than suppress script conversion.
            val expected = if (target == "zh-CN") SIMPLIFIED else TRADITIONAL
            val other = if (target == "zh-CN") TRADITIONAL else SIMPLIFIED
            !kana && han >= 2 && han * 3 >= letters.length && letters.any { it in expected } && letters.none { it in other }
        }

        "ja" -> {
            kana
        }

        "ko" -> {
            letters.count { it in '\uac00'..'\ud7a3' } >= 2
        }

        "en" -> {
            letters.all { it in 'A'..'Z' || it in 'a'..'z' } &&
                word
                    .findAll(text.lowercase())
                    .map { it.value }
                    .distinct()
                    .count { it in englishWords } >= 2
        }

        else -> {
            false
        }
    }
}

internal fun Options.diskKey(source: String): String? {
    // Never persist a user-supplied endpoint containing credentials, query strings or path tokens.
    if (libreEndpoint.isNotEmpty() && !plainEndpoint.matches(libreEndpoint)) return null
    // Exact text (public descriptions only), not a truncated hash: a changed description is a new key.
    return "card-desc-v1:${provider.name}:${libreEndpoint.length}:$libreEndpoint:${target.length}:$target:$source"
}

private val plainEndpoint = Regex("""https?://[A-Za-z0-9.-]+(?::[0-9]+)?/?""")
