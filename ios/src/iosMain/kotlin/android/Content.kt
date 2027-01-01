package android.content

import java.io.File
import platform.Foundation.NSBundle
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString

class ActivityNotFoundException : RuntimeException()

class Intent(val action: String) {
    fun addFlags(@Suppress("UNUSED_PARAMETER") flags: Int): Intent = this

    companion object {
        const val FLAG_ACTIVITY_NEW_TASK = 0
    }
}

class PackageInfo(val versionName: String?)

class PackageManager {
    @Suppress("UNUSED_PARAMETER")
    fun getPackageInfo(name: String, flags: Int): PackageInfo =
        PackageInfo(NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String)
}

class SharedPreferences {
    private val store = NSUserDefaults.standardUserDefaults

    fun getString(key: String, fallback: String?): String? = store.stringForKey(key) ?: fallback
    fun getBoolean(key: String, fallback: Boolean): Boolean = if (store.objectForKey(key) == null) fallback else store.boolForKey(key)

    fun getStringSet(key: String, fallback: Set<String>?): Set<String>? =
        store.stringArrayForKey(key)?.filterIsInstance<String>()?.toSet() ?: fallback

    fun edit(): Editor = Editor()

    inner class Editor {
        fun putString(key: String, value: String?): Editor = apply { store.setObject(value, key) }
        fun putBoolean(key: String, value: Boolean): Editor = apply { store.setBool(value, key) }
        fun putStringSet(key: String, value: Set<String>?): Editor = apply { store.setObject(value?.toList(), key) }
        fun remove(key: String): Editor = apply { store.removeObjectForKey(key) }
        fun apply() = Unit
    }
}

open class Context {
    val applicationContext: Context get() = this
    val packageName: String get() = NSBundle.mainBundle.bundleIdentifier ?: ""
    val packageManager = PackageManager()
    val filesDir: File get() = folder(NSApplicationSupportDirectory)
    val cacheDir: File get() = folder(NSCachesDirectory)

    @Suppress("UNUSED_PARAMETER")
    fun getSharedPreferences(name: String, mode: Int): SharedPreferences = SharedPreferences()

    /** Az iPhone csak az app saját beállításlapját engedi megnyitni. */
    @Suppress("UNUSED_PARAMETER")
    fun startActivity(intent: Intent) {
        val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString) ?: throw ActivityNotFoundException()
        UIApplication.sharedApplication.openURL(url, emptyMap<Any?, Any>(), null)
    }

    private fun folder(kind: ULong): File {
        val path = NSSearchPathForDirectoriesInDomains(kind, NSUserDomainMask, true).first() as String
        NSFileManager.defaultManager.createDirectoryAtPath(path, true, null, null)
        return File(path)
    }

    companion object {
        const val MODE_PRIVATE = 0
    }
}
