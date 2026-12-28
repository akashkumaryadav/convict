/*
 * Skynet — © 2026 Akash Kumar Yadav. All rights reserved.
 * Source: https://github.com/akashkumaryadav/convict
 */
package com.skynet.jarvis.os

/**
 * Representative synthetic snapshots (shaped like what [Screen.capture] returns on real apps:
 * clickable rows whose labels live in child text nodes, decorative text, off-screen rows,
 * duplicate icon buttons). Shared by the pruner, protocol and loop tests.
 */
object Snapshots {
    private class B(val pkg: String) {
        val nodes = ArrayList<UiNode>()
        fun add(n: UiNode): UiNode = n.copy(i = nodes.size).also { nodes += it }
        fun snap() = ScreenSnapshot(pkg, 1080, 2400, nodes.toList())
    }

    /** YouTube home: toolbar, chips, 8 video cards (half off-screen), bottom nav. ~90 elements. */
    fun youtubeHome(): ScreenSnapshot = B("com.google.android.youtube").run {
        add(UiNode(0, desc = "YouTube", viewId = "youtube_logo", l = 30, t = 80, r = 260, b = 160))
        add(UiNode(0, desc = "Cast", clickable = true, viewId = "media_route_button", l = 700, t = 80, r = 780, b = 160))
        add(UiNode(0, desc = "Notifications", clickable = true, viewId = "notification_button", l = 800, t = 80, r = 880, b = 160))
        add(UiNode(0, desc = "Search", clickable = true, viewId = "menu_item_1", l = 900, t = 80, r = 980, b = 160))
        add(UiNode(0, desc = "Account", clickable = true, viewId = "mobile_topbar_avatar", l = 990, t = 80, r = 1070, b = 160))
        add(UiNode(0, cls = "RecyclerView", scrollable = true, viewId = "chip_cloud", l = 0, t = 170, r = 1080, b = 260))
        for ((k, c) in listOf("All", "Music", "Mixes", "Live", "Gaming", "News").withIndex()) {
            add(UiNode(0, text = c, clickable = true, selected = k == 0, viewId = "chip", l = 20 + k * 170, t = 180, r = 170 + k * 170, b = 250))
        }
        add(UiNode(0, cls = "RecyclerView", scrollable = true, viewId = "results", l = 0, t = 260, r = 1080, b = 2200))
        val titles = listOf(
            "Lofi hip hop radio - beats to relax/study to", "Top 50 Bollywood songs 2026", "How to cook perfect rice",
            "Morning yoga for beginners", "India vs Australia highlights", "Learn Kotlin in one hour",
            "Rain sounds for sleeping 10 hours", "Street food of Old Delhi",
        )
        for ((k, title) in titles.withIndex()) {
            val top = 280 + k * 520
            add(UiNode(0, clickable = true, viewId = "thumbnail_layout", l = 0, t = top, r = 1080, b = top + 500))
            add(UiNode(0, desc = "Go to channel", clickable = true, viewId = "channel_avatar", l = 20, t = top + 380, r = 110, b = top + 470))
            add(UiNode(0, text = title, underClickable = true, viewId = "title", l = 130, t = top + 380, r = 960, b = top + 430))
            add(UiNode(0, text = "Channel $k", underClickable = true, viewId = "channel_name", l = 130, t = top + 435, r = 500, b = top + 470))
            add(UiNode(0, text = "${k + 1}.${k}M views", underClickable = true, viewId = "view_count", l = 510, t = top + 435, r = 700, b = top + 470))
            add(UiNode(0, text = "${k + 2} days ago", underClickable = true, viewId = "upload_time", l = 710, t = top + 435, r = 900, b = top + 470))
            add(UiNode(0, text = "1${k}:2${k}", underClickable = true, viewId = "duration", l = 900, t = top + 320, r = 1060, b = top + 370))
            add(UiNode(0, desc = "Action menu", clickable = true, viewId = "action_menu", l = 980, t = top + 380, r = 1060, b = top + 460))
        }
        for ((k, tab) in listOf("Home", "Shorts", "Create", "Subscriptions", "You").withIndex()) {
            add(UiNode(0, clickable = true, viewId = "pivot_bar_item", selected = k == 0, l = k * 216, t = 2220, r = (k + 1) * 216, b = 2400))
            add(UiNode(0, text = tab, underClickable = true, l = k * 216 + 40, t = 2330, r = (k + 1) * 216 - 40, b = 2380))
        }
        snap()
    }

    /** Android Settings → Network: toggles, rows with summaries, a disabled row, decorative headers. */
    fun settingsNetwork(): ScreenSnapshot = B("com.android.settings").run {
        add(UiNode(0, desc = "Navigate up", clickable = true, l = 0, t = 80, r = 140, b = 220))
        add(UiNode(0, text = "Network & internet", l = 160, t = 100, r = 900, b = 200))
        add(UiNode(0, desc = "Search settings", clickable = true, viewId = "search_action_bar", l = 940, t = 80, r = 1070, b = 220))
        add(UiNode(0, cls = "RecyclerView", scrollable = true, viewId = "recycler_view", l = 0, t = 240, r = 1080, b = 2400))
        val rows = listOf("Internet" to "Home-WiFi", "Calls & SMS" to "Jio", "SIMs" to "Jio, Airtel", "Airplane mode" to "",
            "Hotspot & tethering" to "Off", "Data Saver" to "Off", "VPN" to "None", "Private DNS" to "Automatic",
            "Adaptive connectivity" to "", "Mobile network" to "Jio 4G")
        for ((k, r) in rows.withIndex()) {
            val top = 260 + k * 200
            val disabled = r.first == "Private DNS"
            add(UiNode(0, clickable = !disabled, enabled = !disabled, l = 0, t = top, r = 1080, b = top + 190))
            add(UiNode(0, text = r.first, underClickable = !disabled, viewId = "title", l = 160, t = top + 30, r = 900, b = top + 100))
            if (r.second.isNotEmpty()) add(UiNode(0, text = r.second, underClickable = !disabled, viewId = "summary", l = 160, t = top + 105, r = 900, b = top + 160))
            if (r.first == "Airplane mode" || r.first == "Adaptive connectivity") {
                add(UiNode(0, checkable = true, clickable = true, viewId = "switchWidget", l = 920, t = top + 50, r = 1060, b = top + 140))
            }
        }
        add(UiNode(0, text = "Off-screen footer", underClickable = false, l = 0, t = 2600, r = 1080, b = 2700))
        snap()
    }

    /** A sign-in form: email, password, OTP. */
    fun login(): ScreenSnapshot = B("com.example.bank").run {
        add(UiNode(0, hint = "Email", editable = true, l = 40, t = 400, r = 1040, b = 520))
        add(UiNode(0, hint = "Password", editable = true, password = true, l = 40, t = 560, r = 1040, b = 680))
        add(UiNode(0, hint = "Enter OTP", editable = true, viewId = "otp_input", l = 40, t = 720, r = 1040, b = 840))
        add(UiNode(0, text = "Sign in", clickable = true, l = 40, t = 900, r = 1040, b = 1020))
        snap()
    }
}
