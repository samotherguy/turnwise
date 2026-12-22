package com.rollingrecorder

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRectMake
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
import platform.UIKit.popoverPresentationController

/** Opens the share sheet with [text] as a Markdown file called [name], for WhatsApp, Files, Mail, Notes and the rest. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
fun shareFile(name: String, text: String, fromRight: Double) {
    val path = NSTemporaryDirectory() + name
    NSString.create(string = text).writeToFile(path, atomically = true, encoding = NSUTF8StringEncoding, error = null)
    val sheet = UIActivityViewController(listOf(NSURL.fileURLWithPath(path)), null)
    // The key window of the app's scene (UIApplication.keyWindow is nil in scene-based apps).
    val windows = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>().flatMap { it.windows.filterIsInstance<UIWindow>() }
    var top: UIViewController? = (windows.firstOrNull { it.isKeyWindow() } ?: windows.firstOrNull())?.rootViewController
    while (top?.presentedViewController != null) top = top.presentedViewController
    // On iPad and Mac the sheet is a popover and must hang from something, or UIKit throws: under the Share button, [fromRight] points in.
    sheet.popoverPresentationController?.let { pop ->
        val v = top?.view ?: return
        pop.sourceView = v
        pop.sourceRect = v.bounds.useContents { CGRectMake(size.width - fromRight, v.safeAreaInsets.useContents { this.top } + 56.0 * uiScale, 1.0, 1.0) }
    }
    top?.presentViewController(sheet, animated = true, completion = null)
}
