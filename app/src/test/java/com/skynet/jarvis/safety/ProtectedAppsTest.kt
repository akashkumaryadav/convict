/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.safety

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtectedAppsTest {
    private val bhim = ProtectedAppList.BHIM

    @Test fun bhimIsProtectedByDefault() {
        val list = ProtectedAppList.defaults()
        assertTrue(list.isProtected(bhim))
        assertFalse(list.isProtected("com.google.android.youtube"))
        assertFalse(list.isProtected(""))
        assertEquals("BHIM", list.label(bhim))
    }

    @Test fun addAndRemove() {
        val list = ProtectedAppList.defaults()
        list.add("com.phonepe.app", "PhonePe")
        assertTrue(list.isProtected("com.phonepe.app"))
        assertEquals("PhonePe", list.label("com.phonepe.app"))
        list.remove(bhim)
        assertFalse(list.isProtected(bhim))
        assertEquals(listOf("com.phonepe.app"), list.all().map { it.pkg })
    }

    @Test fun unknownLabelFallsBackToAReadablePackageTail() {
        val list = ProtectedAppList.defaults()
        list.add("com.example.mybank", "")
        assertEquals("mybank", list.label("com.example.mybank"))
    }

    @Test fun savedListRoundTripsAndAnEmptyListStaysEmpty() {
        val list = ProtectedAppList.defaults()
        list.add("com.phonepe.app", "PhonePe")
        val again = ProtectedAppList.decode(list.encode())
        assertEquals(list.all(), again.all())
        // The owner removed every app on purpose: don't bring BHIM back.
        val empty = ProtectedAppList.defaults().apply { remove(bhim) }
        assertTrue(ProtectedAppList.decode(empty.encode()).all().isEmpty())
        // Nothing saved yet: the default list.
        assertTrue(ProtectedAppList.decode(null).isProtected(bhim))
    }

    @Test fun suggestsKnownPaymentAndBankAppsThatAreInstalled() {
        val list = ProtectedAppList.defaults()
        val installed = listOf(
            AppInfo("com.google.android.youtube", "YouTube"),
            AppInfo("com.phonepe.app", "PhonePe"),
            AppInfo("com.google.android.apps.nbu.paisa.user", "Google Pay"),
            AppInfo("net.one97.paytm", "Paytm"),
            AppInfo("com.sbi.lotusintouch", "YONO SBI"),
            AppInfo("com.example.citybank", "City Bank"),
            AppInfo("com.foo.money", "Kotak Bank"),
            AppInfo("com.android.vending", "Google Play Store"),
            AppInfo("com.sec.android.app.display", "Display settings"),
            AppInfo(bhim, "BHIM"),               // already protected
            AppInfo("com.skynet.jarvis", "Skynet"), // never ourselves
        )
        val s = list.suggestions(installed, own = "com.skynet.jarvis").map { it.pkg }
        assertEquals(
            listOf("com.phonepe.app", "com.google.android.apps.nbu.paisa.user", "net.one97.paytm", "com.sbi.lotusintouch",
                "com.example.citybank", "com.foo.money"),
            s,
        )
        // A suggestion is only a suggestion: nothing was added.
        assertEquals(listOf(bhim), list.all().map { it.pkg })
    }

    @Test fun launchIsProtectedWhenItResolvesToAProtectedAppOrAChooserThatOffersOne() {
        val list = ProtectedAppList.defaults()
        assertTrue(list.launchTouchesProtected(bhim, emptyList()))
        assertFalse(list.launchTouchesProtected("com.phonepe.app", listOf(bhim, "com.phonepe.app")))
        // No default UPI app: Android shows a chooser and the owner may pick BHIM.
        assertTrue(list.launchTouchesProtected("android", listOf("com.phonepe.app", bhim)))
        assertTrue(list.launchTouchesProtected(null, listOf(bhim)))
        assertFalse(list.launchTouchesProtected(null, listOf("com.phonepe.app")))
    }
}
