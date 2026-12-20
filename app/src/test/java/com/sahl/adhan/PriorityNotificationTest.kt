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

    @Test
    fun firingAdhanCancelsPreAdhanAndPreviousPrayerAlertsButPreservesBanner() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = Prefs(app)
        prefs.showBanner = true
        Banner.update(app)

        // Post previous-prayer (Asr = 2) Adhan & Iqama, plus Maghrib (3) Pre-Adhan
        AlarmReceiver.silentNotify(app, 2)
        AlarmReceiver.silentNotify(app, 12)
        AlarmReceiver.silentNotify(app, 23)

        val nm = app.getSystemService(NotificationManager::class.java)
        val beforeIds = nm.activeNotifications.map { it.id }.toSet()
        assertTrue("Banner (600) should be active", 600 in beforeIds)
        assertTrue("Asr Adhan should be active", AlarmReceiver.notificationId(2) in beforeIds)
        assertTrue("Asr Iqama should be active", AlarmReceiver.notificationId(12) in beforeIds)
        assertTrue("Maghrib Pre-Adhan should be active", AlarmReceiver.notificationId(23) in beforeIds)

        // Fire Maghrib Adhan (3)
        AlarmReceiver.silentNotify(app, 3)

        val afterIds = nm.activeNotifications.map { it.id }.toSet()
        assertFalse("Maghrib Pre-Adhan must be cancelled when Adhan fires", AlarmReceiver.notificationId(23) in afterIds)
        assertFalse("Previous-prayer Adhan must be cancelled when new Adhan fires", AlarmReceiver.notificationId(2) in afterIds)
        assertFalse("Previous-prayer Iqama must be cancelled when new Adhan fires", AlarmReceiver.notificationId(12) in afterIds)
        assertTrue("Maghrib Adhan should be active", AlarmReceiver.notificationId(3) in afterIds)
        assertTrue("Persistent countdown banner (600) must never be cancelled", 600 in afterIds)
    }

    @Test
    fun iqamaNotificationStaysVisibleWith30MinuteAutoDismissTimeoutAndPreservesBanner() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = Prefs(app)
        prefs.showBanner = true
        Banner.update(app)

        AlarmReceiver.silentNotify(app, 13) // Maghrib Iqama

        val nm = app.getSystemService(NotificationManager::class.java)
        val iqamaNotif = nm.activeNotifications.firstOrNull { it.id == AlarmReceiver.notificationId(13) }?.notification
        assertNotNull("Iqama notification should remain visible when fired", iqamaNotif)
        assertEquals(
            "Iqama notification must use the 30-minute auto-dismiss timeout",
            AlarmReceiver.PRAYER_ALERT_TIMEOUT_MS,
            iqamaNotif!!.timeoutAfter,
        )
        assertTrue("Iqama timeout must be positive", iqamaNotif.timeoutAfter > 0L)
        assertTrue("Persistent countdown banner (600) must remain active", nm.activeNotifications.any { it.id == 600 })
    }

    @Test
    fun adhanAndPreAdhanNotificationsSetPositiveAutoDismissTimeouts() {
        val app = RuntimeEnvironment.getApplication()
        val nm = app.getSystemService(NotificationManager::class.java)

        AlarmReceiver.silentNotify(app, 23) // Pre-Adhan Maghrib
        val preAdhan = nm.activeNotifications.firstOrNull { it.id == AlarmReceiver.notificationId(23) }?.notification
        assertNotNull(preAdhan)
        assertEquals(Prefs(app).preAdhanMin(3).coerceAtLeast(1) * 60_000L, preAdhan!!.timeoutAfter)

        AlarmReceiver.shortAlert(app, 13, "chime_soft") // Iqama shortAlert path
        val iqamaShort = nm.activeNotifications.firstOrNull { it.id == AlarmReceiver.notificationId(13) }?.notification
        assertNotNull(iqamaShort)
        assertEquals(AlarmReceiver.PRAYER_ALERT_TIMEOUT_MS, iqamaShort!!.timeoutAfter)

        AlarmReceiver.shortAlert(app, 3, "chime_soft") // Adhan shortAlert path
        val adhanShort = nm.activeNotifications.firstOrNull { it.id == AlarmReceiver.notificationId(3) }?.notification
        assertNotNull(adhanShort)
        assertEquals(AlarmReceiver.PRAYER_ALERT_TIMEOUT_MS, adhanShort!!.timeoutAfter)
        assertFalse("Pre-Adhan must be cancelled on Adhan shortAlert", nm.activeNotifications.any { it.id == AlarmReceiver.notificationId(23) })
        assertFalse("Lingering Iqama must be cancelled on Adhan shortAlert", nm.activeNotifications.any { it.id == AlarmReceiver.notificationId(13) })
    }
}
