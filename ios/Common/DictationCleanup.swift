import Foundation

/// What the keyboard knows about where the text is going, sent to the app with each dictation. The clean-up
/// itself is shared with Android (android/shared/.../DictationCleanup.kt) and runs in the app, not here.
struct FieldContext: Codable {
    /// Up to a few hundred characters before the cursor, so the text can continue a sentence or match its tone.
    var before = ""
    /// "message", "email address", "web address", "search" or "text", guessed from the field's keyboard settings.
    var field = "text"
    /// Set when you tapped Fix: the message to correct, and this recording is what went wrong with it.
    var fix: String?
}
