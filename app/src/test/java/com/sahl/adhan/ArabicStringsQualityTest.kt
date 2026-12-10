package com.sahl.adhan

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertTrue
import org.junit.Test

class ArabicStringsQualityTest {
    private fun read(locale: String): Map<String, String> {
        val relative = "src/main/res/$locale/strings.xml"
        val file = listOf(File(relative), File("app/$relative")).first { it.isFile }
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.isExpandEntityReferences = false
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

    private val mistakes = mapOf(
        "اعدادات" to "إعدادات", "اشعارات" to "إشعارات", "اضافة" to "إضافة",
        "الغاء" to "إلغاء", "اغلاق" to "إغلاق", "انشاء" to "إنشاء",
        "ايقاف" to "إيقاف", "اظهار" to "إظهار", "اخفاء" to "إخفاء",
        "اعادة" to "إعادة", "ارسال" to "إرسال", "اذن" to "إذن",
        "امس" to "أمس", "او" to "أو", "اكثر" to "أكثر", "اقل" to "أقل",
        "افضل" to "أفضل", "اسبوع" to "أسبوع", "اخرى" to "أخرى",
        "الى" to "إلى", "حتي" to "حتى", "متي" to "متى",
        "قائمه" to "قائمة", "نسخه" to "نسخة", "مهمه" to "مهمة",
        "عاده" to "عادة", "الاذان" to "الأذان", "الاقامة" to "الإقامة",
        "الإثنين" to "الاثنين",
        // Undotted final ى on common ي-ending words (التمييز بين الياء المنقوطة ي والألف اللينة ى)
        "متبقى" to "متبقي", "تالى" to "تالي", "حالى" to "حالي",
        "يومى" to "يومي", "افتراضى" to "افتراضي", "تلقائى" to "تلقائي",
        "هجرى" to "هجري", "ميلادى" to "ميلادي", "عربى" to "عربي",
        "صوتى" to "صوتي", "الذى" to "الذي", "التى" to "التي",
        "باقى" to "باقي", "ماضى" to "ماضي", "شهرى" to "شهري",
        "أسبوعى" to "أسبوعي", "اسبوعى" to "أسبوعي", "سنوى" to "سنوي",
        "فورى" to "فوري", "يدوى" to "يدوي", "محلى" to "محلي",
        "رئيسى" to "رئيسي", "أساسى" to "أساسي", "اساسى" to "أساسي",
        "إضافى" to "إضافي", "اضافى" to "إضافي", "نهائى" to "نهائي",
    )

    // Standalone فى (checked without prefix stripping to avoid colliding with verb وفى)
    private val undottedFi = Regex("""(?<![\p{L}\p{M}])فى(?![\p{L}\p{M}])""")

    // Ungrammatical indefinite nominative defective nouns (الاسم المنقوص النكرة المرفوع) without الـ
    private val indefiniteDefective = Regex("""(?<![\p{L}\p{M}])(?:جاري|باقي|خالي|ساري|تالي)(?![\p{L}\p{M}])""")

    private fun proseErrors(value: String): List<String> {
        val errors = mutableListOf<String>()
        val stripped = value.replace(Regex("""[\p{M}]"""), "")
        val words = Regex("""[\p{IsArabic}&&\p{L}]+""").findAll(stripped).map { it.value }
        for (word in words) {
            val candidates = listOf(word, word.removePrefix("ال"), word.removePrefix("و"), word.removePrefix("وال"))
            for (candidate in candidates) {
                mistakes[candidate]?.let { expected ->
                    errors.add("$word; expected $expected")
                }
            }
        }
        undottedFi.findAll(stripped).forEach { errors.add("${it.value}; expected في") }
        indefiniteDefective.findAll(value).forEach {
            errors.add("indefinite defective noun '${it.value}'; use tanween kasr (e.g. جارٍ/باقٍ/خالٍ/سارٍ/تالٍ) or definite form")
        }
        if (Regex("""[,?;]""").containsMatchIn(value.replace(format, ""))) {
            errors.add("use Arabic punctuation")
        }
        return errors
    }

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
        val errors = mutableListOf<String>()
        for ((key, value) in read("values-ar")) {
            proseErrors(value).forEach { errors.add("$key: $it") }
        }
        assertTrue(errors.joinToString("\n"), errors.isEmpty())
    }

    @Test fun detectsOrthographyAndDefectiveNounRegressions() {
        val badSamples = listOf(
            "المتبقى حتى الشروق",
            "اليوم التالى",
            "الموقع الحالى",
            "التحديث اليومى",
            "الوضع الافتراضى",
            "تحديث تلقائى",
            "التاريخ الهجرى",
            "التاريخ الميلادى",
            "النص العربى",
            "الملف الصوتى",
            "التطبيق الذى",
            "الصلاة التى",
            "فى المسجد",
            "الباقى من الوقت",
            "الشهر الماضى",
            "الجدول الشهرى",
            "التقرير الأسبوعى",
            "التقويم السنوى",
            "تنبيه فورى",
            "ضبط يدوى",
            "التوقيت المحلى",
            "الشاشة الرئيسية والزر الرئيسى",
            "الإعداد الأساسى",
            "خيار إضافى",
            "الحفظ النهائى",
            "جاري التحميل…",
            "باقي ٥ دقائق",
            "باقي على الفجر",
            "خالي من الأخطاء",
            "ساري المفعول",
            "تالي",
        )
        for (sample in badSamples) {
            assertTrue("Expected failure for: $sample", proseErrors(sample).isNotEmpty())
        }

        val goodSamples = listOf(
            "المتبقي حتى الشروق",
            "جارٍ التحميل…",
            "باقٍ ٥ دقائق",
            "خالٍ من الأخطاء",
            "سارٍ حتى الغد",
            "تالٍ",
            "اليوم التالي",
            "البطاقة التالية",
            "التاريخ الهجري والميلادي",
            "الذي والتي في التطبيق",
            "التحديث التلقائي والافتراضي",
        )
        for (sample in goodSamples) {
            assertTrue("Unexpected failure for '$sample': ${proseErrors(sample)}", proseErrors(sample).isEmpty())
        }
    }
}
