package com.rollingrecorder

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene

/** Opens the share sheet with [text] as a Markdown file called [name], for WhatsApp, Files, Mail, Notes and the rest. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
fun shareFile(name: String, text: String) {
    val path = NSTemporaryDirectory() + name
    NSString.create(string = text).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)
    val sheet = UIActivityViewController(listOf(NSURL.fileURLWithPath(path)), null)
    // The key window of the app's scene (UIApplication.keyWindow is nil in scene-based apps).
    val windows = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>().flatMap { it.windows.filterIsInstance<UIWindow>() }
    var top: UIViewController? = (windows.firstOrNull { it.isKeyWindow() } ?: windows.firstOrNull())?.rootViewController
    while (top?.presentedViewController != null) top = top.presentedViewController
    top?.presentViewController(sheet, animated = true, completion = null)
}
