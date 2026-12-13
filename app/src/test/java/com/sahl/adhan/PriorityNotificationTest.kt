package com.sahl.adhan

import android.app.NotificationManager
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.w3c.dom.Element

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class PriorityNotificationTest {

    private val whitelistedTags = setOf(
        "LinearLayout",
        "FrameLayout",
        "RelativeLayout",
        "TextView",
        "ImageView",
    )

    private fun parseXml(relative: String): Element {
        val file = listOf(File(relative), File("app/$relative")).first { it.isFile }
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        factory.isExpandEntityReferences = false
        return factory.newDocumentBuilder().parse(file).documentElement
    }

    private fun assertWhitelistedLayout(relative: String) {
        val root = parseXml(relative)
        fun walk(el: Element) {
            assertTrue("Disallowed tag <${el.tagName}> in $relative", el.tagName in whitelistedTags)
            val attrs = el.attributes
            for (i in 0 until attrs.length) {
                val name = attrs.item(i).nodeName
                assertFalse("Disallowed app: attribute '$name' in $relative", name.startsWith("app:"))
            }
            val children = el.childNodes
            for (i in 0 until children.length) {
                val node = children.item(i)
                if (node is Element) walk(node)
            }
        }
        walk(root)
    }

    @Test
    fun drawablesDeclareExplicitRectangleAndAngleZero() {
        val amber = parseXml("src/main/res/drawable/bg_sahl_notif_amber.xml")
        assertEquals("shape", amber.tagName)
        assertEquals("rectangle", amber.getAttribute("android:shape"))
        val gradient = amber.getElementsByTagName("gradient").item(0) as Element
        assertEquals("0", gradient.getAttribute("android:angle"))

        val pill = parseXml("src/main/res/drawable/bg_sahl_notif_amber_pill.xml")
        assertEquals("shape", pill.tagName)
        assertEquals("rectangle", pill.getAttribute("android:shape"))
    }

    @Test
    fun layoutsUseOnlyWhitelistedPlatformTags() {
        assertWhitelistedLayout("src/main/res/layout/notif_alert_amber_compact.xml")
        assertWhitelistedLayout("src/main/res/layout/notif_alert_amber_expanded.xml")
    }

    @Test
    fun arabicMinutesPluralizationFollowsGrammarRules() {
        assertEquals("1 دقيقة", SahlNotif.formatArabicMinutes(1))
        assertEquals("دقيقتان", SahlNotif.formatArabicMinutes(2))
        assertEquals("3 دقائق", SahlNotif.formatArabicMinutes(3))
        assertEquals("5 دقائق", SahlNotif.formatArabicMinutes(5))
        assertEquals("10 دقائق", SahlNotif.formatArabicMinutes(10))
        assertEquals("11 دقيقة", SahlNotif.formatArabicMinutes(11))
        assertEquals("15 دقيقة", SahlNotif.formatArabicMinutes(15))
        assertEquals("20 دقيقة", SahlNotif.formatArabicMinutes(20))
        assertEquals("30 دقيقة", SahlNotif.formatArabicMinutes(30))
    }

    @Test
    fun preAdhanNotificationPostsTier2AmberCardWithDistinctRemoteViews() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = Prefs(app)
        prefs.lang = "ar"

        AlarmReceiver.silentNotify(app, 23) // Pre-adhan Maghrib

        val nm = app.getSystemService(NotificationManager::class.java)
        val notif = nm.activeNotifications.firstOrNull { it.id == 1000 + 23 + 1 }?.notification
        assertNotNull("Pre-adhan notification should be posted", notif)
        assertEquals(SahlNotif.AMBER, notif!!.color)
        assertNotNull(notif.contentView)
        assertNotNull(notif.bigContentView)
        assertNotSame(notif.contentView, notif.bigContentView)

        val compact = notif.contentView.apply(app, FrameLayout(app))
        val label = compact.findViewById<TextView>(R.id.alert_label).text.toString()
        val countdown = compact.findViewById<TextView>(R.id.alert_countdown)
        val prayer = compact.findViewById<TextView>(R.id.alert_prayer).text.toString()
        val sub = compact.findViewById<TextView>(R.id.alert_subtitle).text.toString()

        assertTrue(label.isNotBlank())
        assertEquals(View.VISIBLE, countdown.visibility)
        assertTrue(countdown.text.toString().isNotBlank())
        assertTrue(prayer.isNotBlank())
        assertTrue(sub.contains("·"))
    }
}
