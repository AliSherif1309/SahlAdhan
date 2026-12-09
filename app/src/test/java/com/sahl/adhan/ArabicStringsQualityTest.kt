package com.sahl.adhan

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Test

class ArabicStringsQualityTest {
    private fun read(locale: String): Map<String, String> {
        val relative = "src/main/res/$locale/strings.xml"
        val file = listOf(File(relative), File("app/$relative")).first { it.isFile }
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val nodes = factory.newDocumentBuilder().parse(file).getElementsByTagName("string")
        val result = linkedMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            val key = node.attributes.getNamedItem("name").nodeValue
            check(result.put(key, node.textContent) == null) { "Duplicate $locale key: $key" }
        }
        return result
    }

    private val format = Regex("""%(?:\d+\$)?[-#+ 0,(<]*\d*(?:\.\d+)?(?:[tT][a-zA-Z]|[a-zA-Z%])""")

    @Test fun keysAndPlaceholdersMatch() {
        val en = read("values")
        val ar = read("values-ar")
        check(en.keys == ar.keys) { "Missing Arabic: "+(en.keys-ar.keys)+"; extra Arabic: "+(ar.keys-en.keys) }
        for ((key, value) in en) {
            val localized = ar.getValue(key)
            check(localized.isNotBlank()) { "$key is blank" }
            check(format.findAll(value).map { it.value }.sorted().toList() ==
                format.findAll(localized).map { it.value }.sorted().toList()) { "$key format mismatch" }
        }
    }

    @Test fun arabicOrthographyAndPunctuation() {
        val mistakes = mapOf(
            "اعدادات" to "إعدادات", "اشعارات" to "إشعارات", "اضافة" to "إضافة",
            "الغاء" to "إلغاء", "اغلاق" to "إغلاق", "انشاء" to "إنشاء",
            "ايقاف" to "إيقاف", "اظهار" to "إظهار", "اخفاء" to "إخفاء",
            "اعادة" to "إعادة", "ارسال" to "إرسال", "اذن" to "إذن",
            "امس" to "أمس", "او" to "أو", "اكثر" to "أكثر", "اقل" to "أقل",
            "افضل" to "أفضل", "اسبوع" to "أسبوع", "اخرى" to "أخرى",
            "الى" to "إلى", "حتي" to "حتى", "متي" to "متى",
            "قائمه" to "قائمة", "نسخه" to "نسخة", "مهمه" to "مهمة",
            "عاده" to "عادة", "الاذان" to "الأذان", "الاقامة" to "الإقامة",
            "الإثنين" to "الاثنين", "جاري" to "جارٍ"
        )
        for ((key, value) in read("values-ar")) {
            val words = Regex("""[\p{IsArabic}&&\p{L}]+""").findAll(value.replace(Regex("""[\p{M}]"""), "")).map { it.value }
            for (word in words) {
                val candidates = listOf(word, word.removePrefix("ال"), word.removePrefix("و"), word.removePrefix("وال"))
                for (candidate in candidates) {
                    check(candidate !in mistakes) { "$key: $word; expected " + mistakes[candidate] }
                }
            }
            check(!Regex("""[,?;]""").containsMatchIn(value.replace(format, ""))) { "$key: use Arabic punctuation" }
        }
    }
}
