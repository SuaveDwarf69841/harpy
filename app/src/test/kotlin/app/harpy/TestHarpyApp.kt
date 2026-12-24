package app.harpy

import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import app.harpy.feature.email.FakeProvider

/** Used by every test, through robolectric.properties. */
class TestHarpyApp : HarpyApp() {
    /** The email provider that tests connect to. The real one needs a network, and its lock needs a phone. */
    val provider = FakeProvider()

    override fun makeMailbox() = provider.mailbox(this) { db }

    override fun onCreate() {
        // FileProvider remembers where the first test kept its files, but every test has its own folder.
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null) as MutableMap<*, *>
        synchronized(cache) { cache.clear() }
        // The same goes for view models, which would open the first test's database.
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance").apply { isAccessible = true }.set(null, null)
        super.onCreate()
    }
}
