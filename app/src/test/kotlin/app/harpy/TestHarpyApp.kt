package app.harpy

import androidx.core.content.FileProvider

/** Used by every test, through robolectric.properties. */
class TestHarpyApp : HarpyApp() {
    override fun onCreate() {
        // FileProvider remembers where the first test kept its files, but every test has its own folder.
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null) as MutableMap<*, *>
        synchronized(cache) { cache.clear() }
        super.onCreate()
    }
}
