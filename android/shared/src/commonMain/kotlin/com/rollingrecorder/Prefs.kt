package com.rollingrecorder

/** Settings the shared screens read and write; SharedPreferences on Android, UserDefaults on iOS. */
interface Prefs {
    /** Base address of the Turnwise server, e.g. https://host.tailnet.ts.net:port */
    var turnwiseUrl: String
    /** The waker phone's HTTPS address. */
    var wakerUrl: String
    /** Notes list grouping: "date" or "folder". */
    var notesView: String
    /** True once the first-run pages have been seen or skipped. */
    var onboarded: Boolean
}
