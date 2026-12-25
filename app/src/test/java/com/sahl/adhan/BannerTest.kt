package com.sahl.adhan

import android.app.NotificationManager
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class BannerTest {

    @Test
    fun prayerProgressPercent_clampsAndCalculatesAccurately() {
        assertEquals(0, Banner.prayerProgressPercent(1000L, 2000L, 2000L))
        assertEquals(0, Banner.prayerProgressPercent(1000L, 3000L, 2000L))
        assertEquals(2, Banner.prayerProgressPercent(500L, 1000L, 5000L))
        assertEquals(50, Banner.prayerProgressPercent(3000L, 1000L, 5000L))
        assertEquals(98, Banner.prayerProgressPercent(4990L, 1000L, 5000L))
        assertEquals(100, Banner.prayerProgressPercent(5000L, 1000L, 5000L))
        assertEquals(100, Banner.prayerProgressPercent(6000L, 1000L, 5000L))
    }

    @Test
    fun bannerUpdate_arabic_inflatesRedesignedViewsWithRtlProgress() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = Prefs(app)
        prefs.lang = "ar"
        prefs.showBanner = true

        Banner.update(app)

        val nm = app.getSystemService(NotificationManager::class.java)
        val notif = nm.activeNotifications.firstOrNull { it.id == 600 }?.notification
        assertNotNull("Banner notification should be posted", notif)

        val small = notif!!.contentView.apply(app, FrameLayout(app))
        assertEquals(View.VISIBLE, small.findViewById<View>(R.id.b_prog_rtl).visibility)
        assertEquals(View.GONE, small.findViewById<View>(R.id.b_prog_ltr).visibility)
        assertTrue(small.findViewById<TextView>(R.id.b_right).text.isNotEmpty())

        val big = notif.bigContentView.apply(app, FrameLayout(app))
        assertEquals(View.VISIBLE, big.findViewById<View>(R.id.b_prog_rtl).visibility)
        assertEquals(View.GONE, big.findViewById<View>(R.id.b_prog_ltr).visibility)
        assertEquals(View.VISIBLE, big.findViewById<View>(R.id.b_edge_l).visibility)
        assertEquals(View.VISIBLE, big.findViewById<View>(R.id.b_edge_r).visibility)
        assertTrue(big.findViewById<TextView>(R.id.b_edge_l).text.isNotEmpty())
        assertTrue(big.findViewById<TextView>(R.id.b_edge_r).text.isNotEmpty())
    }

    @Test
    fun bannerUpdate_english_inflatesRedesignedViewsWithLtrProgress() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = Prefs(app)
        prefs.lang = "en"
        prefs.showBanner = true

        Banner.update(app)

        val nm = app.getSystemService(NotificationManager::class.java)
        val notif = nm.activeNotifications.firstOrNull { it.id == 600 }?.notification
        assertNotNull("Banner notification should be posted", notif)

        val big = notif!!.bigContentView.apply(app, FrameLayout(app))
        assertEquals(View.VISIBLE, big.findViewById<View>(R.id.b_prog_ltr).visibility)
        assertEquals(View.GONE, big.findViewById<View>(R.id.b_prog_rtl).visibility)
        assertTrue(big.findViewById<TextView>(R.id.b_left).text.isNotEmpty())
    }

    @Test
    fun bannerUpdate_respectsNumeralStyleAndPillDoesNotEllipsize() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = Prefs(app)
        prefs.lang = "ar"
        prefs.showBanner = true

        // Eastern Arabic-Indic numerals
        prefs.numeralStyle = NumeralFormatter.STYLE_ARABIC
        Banner.update(app)
        val nm = app.getSystemService(NotificationManager::class.java)
        val arNotif = nm.activeNotifications.firstOrNull { it.id == 600 }?.notification!!
        val arBig = arNotif.bigContentView.apply(app, FrameLayout(app))
        val pill = arBig.findViewById<TextView>(R.id.b_right)
        assertEquals(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, pill.layoutParams.width)
        assertEquals(null, pill.ellipsize)
        assertEquals(View.VISIBLE, arBig.findViewById<View>(R.id.b_timer_ar).visibility)
        assertEquals(View.GONE, arBig.findViewById<View>(R.id.b_timer).visibility)
        val arTime = arBig.findViewById<TextView>(R.id.b_left).text.toString()
        assertTrue("Expected Eastern digits in time: $arTime", arTime.any { it in '٠'..'٩' })
        assertTrue("No ASCII digits in time: $arTime", arTime.none { it in '0'..'9' })

        // Override to Western numerals while keeping Arabic language
        prefs.numeralStyle = NumeralFormatter.STYLE_WESTERN
        Banner.update(app)
        val enNotif = nm.activeNotifications.firstOrNull { it.id == 600 }?.notification!!
        val enBig = enNotif.bigContentView.apply(app, FrameLayout(app))
        assertEquals(View.VISIBLE, enBig.findViewById<View>(R.id.b_timer).visibility)
        assertEquals(View.GONE, enBig.findViewById<View>(R.id.b_timer_ar).visibility)
        val westTime = enBig.findViewById<TextView>(R.id.b_left).text.toString()
        assertTrue("Expected ASCII digits in time: $westTime", westTime.any { it in '0'..'9' })
        assertTrue("No Eastern digits in time: $westTime", westTime.none { it in '٠'..'٩' })
    }
}
