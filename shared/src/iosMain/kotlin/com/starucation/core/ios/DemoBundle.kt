package com.starucation.core.ios

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSBundle
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile

/**
 * The demo dataset the app bundles (I8a, D-344): `shared/demo/demo-v1.json`, the one copy Android's assets read too,
 * copied into the app's resources by the Xcode project. Demo data only, nothing of a real person. The one file the
 * app's Kotlin reads, by this one fixed name; null when the build has none (the demo is then not offered).
 */
@OptIn(ExperimentalForeignApi::class)
fun bundledDemoText(): String? {
    val path = NSBundle.mainBundle.pathForResource("demo-v1", ofType = "json") ?: return null
    return NSString.stringWithContentsOfFile(path, encoding = NSUTF8StringEncoding, error = null)
}
