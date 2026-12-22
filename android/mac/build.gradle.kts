// The shared dictation rules for the Mac menu bar app (ios/Mac): the same files the phones use, without the
// screens, which the Mac app doesn't need. The framework is called Shared too, so the Swift code is the same.
plugins { id("org.jetbrains.kotlin.multiplatform") }

kotlin {
    macosArm64 { binaries.framework { baseName = "Shared"; isStatic = true } }
    sourceSets.commonMain {
        kotlin.srcDir("../shared/src/commonMain/kotlin")
        kotlin.include("**/DictationCleanup.kt", "**/DictationPieces.kt", "**/Hinglish.kt")
    }
}
