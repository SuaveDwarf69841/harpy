package app.harpy.feature.reminders

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.data.Settings
import app.harpy.insert
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.ZonedDateTime

/** Uses a plain Application, because HarpyApp sets the schedule itself when it starts. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ReminderScheduleTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val tomorrow = ZonedDateTime.now().plusDays(1).withHour(0).withMinute(0).withSecond(0).withNano(0)
    private fun at(hour: Int, minute: Int = 0) = tomorrow.withHour(hour).withMinute(minute)

    init {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
    }

    private fun waiting(): Long? = WorkManager.getInstance(context).getWorkInfosForUniqueWork(ReminderSchedule.NAME).get()
        .singleOrNull { it.state == WorkInfo.State.ENQUEUED }?.nextScheduleTimeMillis

    private fun ZonedDateTime.millis() = toInstant().toEpochMilli()

    @Test fun startingTheAppDoesNotPushADueReminderToTheNextDay() {
        ReminderSchedule.apply(context, Settings(), at(16))
        assertEquals(at(17).millis(), waiting())
        ReminderSchedule.apply(context, Settings(businessName = "Changed"), at(17, 1))
        assertEquals(at(17).millis(), waiting())
    }

    @Test fun aNewTimeMovesItAndTurningOffCancelsIt() {
        ReminderSchedule.apply(context, Settings(), at(10))
        ReminderSchedule.apply(context, Settings(reminderMinute = 8 * 60), at(10))
        assertEquals(at(8).plusDays(1).millis(), waiting())
        ReminderSchedule.apply(context, Settings(remindersOn = false, reminderMinute = 8 * 60), at(10))
        assertEquals(null, waiting())
        ReminderSchedule.apply(context, Settings(reminderMinute = 8 * 60), at(7))
        assertEquals(at(8).millis(), waiting())
    }
}

@RunWith(RobolectricTestRunner::class)
class DailyReminderWorkerTest {
    private val app: HarpyApp = ApplicationProvider.getApplicationContext()
    private val manager = shadowOf(app.getSystemService(NotificationManager::class.java))

    init {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
    }

    private fun run(settings: Settings = Settings()) = runBlocking {
        app.db.settings().insertIfMissing(settings)
        app.db.settings().update(settings)
        app.db.insert(SampleData.create())
        TestListenableWorkerBuilder<DailyReminderWorker>(app).build().doWork()
    }

    @Test fun postsTomorrowsBookingWithAWayToItsPackingList() {
        run()
        // On a Monday there is one for the late payments and the harps too.
        val posted = manager.allNotifications.single { it.extras.getString(Notification.EXTRA_TITLE) == "Wedding, Priya Nair" }
        assertTrue(posted.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString().contains("2 of 4 packed."))
        assertEquals("booking/1", shadowOf(posted.contentIntent).savedIntent.getStringExtra("route"))
        assertEquals("packing/1", shadowOf(posted.actions.single().actionIntent).savedIntent.getStringExtra("route"))
    }

    @Test fun staysQuietWhenTurnedOff() {
        run(Settings(remindersOn = false))
        assertEquals(0, manager.allNotifications.size)
    }

    @Test fun staysQuietWhenThePhoneBlocksNotifications() {
        manager.setNotificationsEnabled(false)
        run()
        assertEquals(0, manager.allNotifications.size)
    }
}
