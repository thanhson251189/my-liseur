package com.chmouel.liseur.myhyllm

/**
 * The languages this fork offers through Hy-MT3, mapped from the app's
 * tags to the full English names the model card's prompts use, and the
 * prompt builder itself. Pure, so the pairing is unit-testable.
 */
internal object HyLanguages {
    /** App tag to the model's language name. Add rows to widen the offer. */
    private val NAMES: Map<String, String> = mapOf(
        "vi" to "Vietnamese",
        "en" to "English",
        "zh" to "Chinese",
        "zh-Hans" to "Chinese",
        "zh-Hant" to "Traditional Chinese",
        "fr" to "French",
        "es" to "Spanish",
        "de" to "German",
        "it" to "Italian",
        "ru" to "Russian",
        "pt" to "Portuguese",
        "cs" to "Czech",
        "pl" to "Polish",
        "nl" to "Dutch",
        "ja" to "Japanese",
        "ko" to "Korean",
        "th" to "Thai",
        "id" to "Indonesian",
        "ar" to "Arabic",
        "tr" to "Turkish",
        "uk" to "Ukrainian",
        "hi" to "Hindi",
    )

    /** The tags offered as translation targets. */
    val targets: Set<String> get() = NAMES.keys

    fun nameFor(tag: String): String? = NAMES[tag]

    /**
     * The model card's default-translation prompt: name the target, demand
     * only the answer, then the passage. With [xianxia] and a Vietnamese
     * target it switches to the card's style-instruction form, measured on
     * the reader's texts to yield the web-novel register (Kiếm Trủng,
     * Trúc Cơ, mật cảnh, hắn/ta…) instead of modern prose.
     */
    fun prompt(langName: String, passage: String, xianxia: Boolean = false): String =
        if (xianxia && langName == "Vietnamese") {
            "将以下文本翻译为 `Vietnamese`。注意翻译的风格要严格符合" +
                "【网络小说仙侠/修真文风：术语、人名、地名用汉越音（例如 筑基=Trúc Cơ、" +
                "秘境=mật cảnh、灵石=linh thạch、剑冢=Kiếm Trủng），" +
                "人物称呼用古风口吻（你=ngươi、我=ta、他=hắn、她=nàng），" +
                "只输出翻译后的结果，不要额外解释】：\n\n" + passage
        } else {
            "Translate the following text into $langName. Note that you should " +
                "**only output the translated result without any additional explanation**:\n\n" +
                passage
        }
}
