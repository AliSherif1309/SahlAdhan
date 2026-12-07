package com.sahl.adhan

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 34])
class LaunchSmokeTest {

    private fun collectTexts(view: View, out: MutableList<String> = mutableListOf()): List<String> {
        if (view is TextView && !view.text.isNullOrEmpty()) {
            out.add(view.text.toString())
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectTexts(view.getChildAt(i), out)
            }
        }
        return out
    }

    private fun launchMainAndExerciseTabs(lang: String) {
        val app = RuntimeEnvironment.getApplication()
        Prefs(app).lang = lang

        val controller = Robolectric.buildActivity(MainActivity::class.java)
            .create()
            .start()
            .resume()
            .visible()
        val activity = controller.get()

        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        assertNotNull("MainActivity content container should exist", content)
        assertTrue("MainActivity should attach root view", content.childCount > 0)

        val root = content.getChildAt(0) as LinearLayout
        assertEquals("Root should contain ScrollView + navBar", 2, root.childCount)
        val scroll = root.getChildAt(0) as ScrollView
        val navBar = root.getChildAt(1) as LinearLayout
        assertEquals("Bottom nav bar should have 4 tabs", 4, navBar.childCount)

        // Verify initial Today tab rendered content
        val body = scroll.getChildAt(0) as LinearLayout
        assertTrue("Today tab should render cards", body.childCount >= 2)

        // Switch through all tabs: Adhkar (1), Calendar (2), Settings (3), back to Prayers (0)
        for (tabIndex in listOf(1, 2, 3, 0)) {
            navBar.getChildAt(tabIndex).performClick()
            assertTrue("Tab $tabIndex should render content", body.childCount > 0)
        }

        // Switch to Settings (tab 3) and test saveInstanceState + recreate
        navBar.getChildAt(3).performClick()
        val savedState = Bundle()
        controller.saveInstanceState(savedState)
        controller.pause().stop().destroy()

        val recreated = Robolectric.buildActivity(MainActivity::class.java)
            .create(savedState)
            .start()
            .resume()
            .visible()
        val recreatedRoot = recreated.get().findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as LinearLayout
        val recreatedScroll = recreatedRoot.getChildAt(0) as ScrollView
        val recreatedBody = recreatedScroll.getChildAt(0) as LinearLayout
        assertTrue("Recreated MainActivity should render Settings tab content", recreatedBody.childCount >= 5)

        recreated.pause().stop().destroy()
    }

    @Test
    @Config(qualifiers = "ar-notnight")
    fun mainActivity_arabicLight_launchesAndSwitchesAllTabs() {
        launchMainAndExerciseTabs("ar")
    }

    @Test
    @Config(qualifiers = "ar-night")
    fun mainActivity_arabicDark_launchesAndSwitchesAllTabs() {
        launchMainAndExerciseTabs("ar")
    }

    @Test
    @Config(qualifiers = "en-notnight")
    fun mainActivity_englishLight_launchesAndSwitchesAllTabs() {
        launchMainAndExerciseTabs("en")
    }

    @Test
    @Config(qualifiers = "en-night")
    fun mainActivity_englishDark_launchesAndSwitchesAllTabs() {
        launchMainAndExerciseTabs("en")
    }

    @Test
    @Config(qualifiers = "ar-notnight")
    fun ruqyahActivity_launchesAndRecreates() {
        val app = RuntimeEnvironment.getApplication()
        Prefs(app).lang = "ar"

        val controller = Robolectric.buildActivity(RuqyahActivity::class.java)
            .create()
            .start()
            .resume()
            .visible()
        val content = controller.get().findViewById<ViewGroup>(android.R.id.content)
        assertTrue("RuqyahActivity should render views", content.childCount > 0)
        assertTrue("RuqyahActivity should render text", collectTexts(content).isNotEmpty())

        val state = Bundle()
        controller.saveInstanceState(state)
        controller.pause().stop().destroy()

        val recreated = Robolectric.buildActivity(RuqyahActivity::class.java)
            .create(state)
            .start()
            .resume()
            .visible()
        assertTrue(
            "Recreated RuqyahActivity should render views",
            recreated.get().findViewById<ViewGroup>(android.R.id.content).childCount > 0,
        )
        recreated.pause().stop().destroy()
    }

    @Test
    @Config(qualifiers = "ar-notnight")
    fun crashActivity_displaysSampleStackTrace() {
        val sampleLog = "com.sahl.adhan v1.99\njava.lang.RuntimeException: Synthetic crash test"
        val intent = Intent(RuntimeEnvironment.getApplication(), SahlCrashActivity::class.java)
            .putExtra("log", sampleLog)

        val controller = Robolectric.buildActivity(SahlCrashActivity::class.java, intent)
            .create()
            .start()
            .resume()
            .visible()
        val content = controller.get().findViewById<ViewGroup>(android.R.id.content)
        val texts = collectTexts(content)
        assertTrue("SahlCrashActivity should display the crash log", texts.any { it.contains("Synthetic crash test") })
        controller.pause().stop().destroy()
    }

    @Test
    @Config(qualifiers = "en-night")
    fun crashActivity_handlesMissingExtraInDarkMode() {
        val controller = Robolectric.buildActivity(SahlCrashActivity::class.java)
            .create()
            .start()
            .resume()
            .visible()
        val content = controller.get().findViewById<ViewGroup>(android.R.id.content)
        assertTrue("SahlCrashActivity should render fallback content", collectTexts(content).isNotEmpty())
        controller.pause().stop().destroy()
    }
}
