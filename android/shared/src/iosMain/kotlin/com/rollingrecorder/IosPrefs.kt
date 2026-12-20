package com.rollingrecorder

import platform.Foundation.NSUserDefaults

/** [Prefs] in UserDefaults. The defaults are the addresses built into the app from android/local.properties. */
class IosPrefs(private val defaultTurnwise: String, private val defaultWaker: String) : Prefs {
    private val d = NSUserDefaults.standardUserDefaults
    private fun get(k: String, default: String) = d.stringForKey(k) ?: default
    override var turnwiseUrl: String
        get() = get("turnwise_url", defaultTurnwise)
        set(v) = d.setObject(v, "turnwise_url")
    override var wakerUrl: String
        get() = get("waker_url", defaultWaker)
        set(v) = d.setObject(v, "waker_url")
    override var notesView: String
        get() = get("notes_view", "date")
        set(v) = d.setObject(v, "notes_view")
    override var onboarded: Boolean
        get() = d.boolForKey("onboarded")
        set(v) = d.setBool(v, "onboarded")
}
