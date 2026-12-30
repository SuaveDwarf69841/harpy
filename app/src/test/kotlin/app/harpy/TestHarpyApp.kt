package app.harpy

import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import app.harpy.feature.email.FakeMicrosoft
import app.harpy.feature.email.FakeProvider
import app.harpy.feature.email.Microsoft
import app.harpy.feature.gigs.FakeWebsites
import app.harpy.feature.gigs.GigLinks
import app.harpy.feature.gigs.Humanitix
import app.harpy.feature.gigs.Instagram
import app.harpy.feature.maps.FakeGoogle
import app.harpy.feature.maps.GoogleMaps
import app.harpy.feature.sync.FakeWebsite
import app.harpy.feature.sync.Sync

/** Used by every test, through robolectric.properties. */
open class TestHarpyApp : HarpyApp() {
    /** The email provider that tests connect to. The real one needs a network, and its lock needs a phone. */
    val provider = FakeProvider()

    /** Stands in for Microsoft, which has a sign-in page and a web service instead of mail servers. */
    val outlook = FakeMicrosoft()
    protected open val microsoft get() = outlook.microsoft

    override fun makeMailbox() = provider.mailbox(this, microsoft) { db }

    /** Harpy's own website, for syncing. */
    val website = FakeWebsite()
    /** Stands in for Humanitix and Instagram. */
    val ticketsAndPosts = FakeWebsites()
    override fun makeGigLinks() = GigLinks(this, FakeProvider.Backwards, { db }, Humanitix(ticketsAndPosts), Instagram(ticketsAndPosts))

    /** Stands in for Google Maps. */
    val google = FakeGoogle()
    override fun makeMaps() = GoogleMaps(google)

    override fun makeSync() = Sync(this, FakeProvider.Backwards, website)

    override fun onCreate() {
        // FileProvider remembers where the first test kept its files, but every test has its own folder.
        val cache = FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.get(null) as MutableMap<*, *>
        synchronized(cache) { cache.clear() }
        // The same goes for view models, which would open the first test's database.
        ViewModelProvider.AndroidViewModelFactory::class.java.getDeclaredField("_instance").apply { isAccessible = true }.set(null, null)
        super.onCreate()
        // Otherwise a test that is over in a moment can end while this is still being made in the background, and the next test gets the blame.
        backups
    }
}

/** Harpy before anyone has registered it with Microsoft. */
class UnregisteredHarpyApp : TestHarpyApp() {
    override val microsoft get() = Microsoft(id = "")
}
