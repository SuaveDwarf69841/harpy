package app.harpy.feature.reminders

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyApp
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.HarpyData
import app.harpy.data.Settings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class LeaveAlertTest {
    private val app: HarpyApp = ApplicationProvider.getApplicationContext()
    private val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
    private val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val now = LeaveAlerts.minutesNow()

    /** Leaves [minutes] from now. */
    private fun leavingIn(minutes: Long): Booking {
        val start = now + minutes + 30
        return Booking(1, "Gala", date = Math.floorDiv(start, 1440L), startMinute = Math.floorMod(start, 1440L).toInt(), endMinute = Math.floorMod(start + 60, 1440L).toInt(), travelMinutes = 30, venue = "Town hall")
    }

    @Test fun setsAnExactAlarmForTheNextBooking() {
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val data = SampleData.create()
        LeaveAlerts.schedule(app, data, now)
        val leave = LocalDate.now().plusDays(1).atTime(12, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(leave, alarms.peekNextScheduledAlarm()!!.triggerAtMs)
        LeaveAlerts.schedule(app, data.copy(settings = data.settings.copy(leaveAlertMinutes = 0)), now)
        assertNull("turned off", alarms.peekNextScheduledAlarm())
    }

    @Test fun aDayOfLessonsAtOnePlaceIsLeftForOnce() {
        val day = LocalDate.of(2027, 2, 8).toEpochDay()
        val lessons = (0..2).map { Booking(it + 1L, type = BookingType.LESSON, clientId = it + 1L, date = day, startMinute = 600 + it * 30, endMinute = 630 + it * 30, travelMinutes = 25, venue = "Hillside College") }
        val data = HarpyData(bookings = lessons, settings = Settings(leaveAlertMinutes = 10))
        val leave = day * 1440 + 575
        assertEquals(leave - 10, data.nextLeaveAlert(leave - 60))
        assertNull(data.nextLeaveAlert(leave - 10))
        assertEquals(0, data.leaveNotices(leave + 20).size)
        assertNull("even once the first is marked as done", data.copy(bookings = listOf(lessons[0].copy(status = BookingStatus.COMPLETED)) + lessons.drop(1)).nextLeaveAlert(leave - 60))
        assertEquals("somewhere else still counts", leave + 20, data.copy(bookings = lessons.take(1) + lessons[1].copy(venue = "Town Hall")).nextLeaveAlert(leave))
    }

    @Test fun stillSetsOneWhenExactAlarmsAreRefused() {
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        LeaveAlerts.schedule(app, SampleData.create(), now)
        assertNotNull(alarms.peekNextScheduledAlarm())
    }

    @Test fun tellsYouWhenToLeaveAndCountsDown() {
        LeaveAlerts.post(app, HarpyData(bookings = listOf(leavingIn(40))), now)
        val posted = notifications.allNotifications.single()
        assertTrue(posted.extras.getString(Notification.EXTRA_TITLE)!!.startsWith("Leave at "))
        assertEquals("Gala, Town hall", posted.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(LocalDateTime.now().atZone(ZoneId.systemDefault()).toEpochSecond() + 40 * 60.0, posted.`when` / 1000.0, 61.0)
        assertEquals("Directions", posted.actions.single().title)
        assertEquals("geo:0,0?q=Town%20hall", shadowOf(posted.actions.single().actionIntent).savedIntent.dataString)
        assertEquals(Notifications.LEAVE, posted.channelId)
    }

    @Test fun takesThePlaceOfTheDailyNoticeForTheSameBooking() {
        Notifications.postDaily(app, listOf(Notice("Gala", listOf("Tomorrow"), "booking/1")))
        LeaveAlerts.post(app, HarpyData(bookings = listOf(leavingIn(40))), now)
        assertEquals(1, notifications.allNotifications.size)
    }

    @Test fun theDailyNoticeLeavesACountdownAlone() {
        LeaveAlerts.post(app, HarpyData(bookings = listOf(leavingIn(40))), now)
        Notifications.postDaily(app, listOf(Notice("Gala", listOf("Today"), "booking/1"), Notice("2 lessons", listOf("Tomorrow"), "calendar")))
        assertEquals(setOf(Notifications.LEAVE, Notifications.DAILY), notifications.allNotifications.map { it.channelId }.toSet())
        assertEquals(2, notifications.allNotifications.size)
    }

    @Test fun aRestartOrAnUpdateCatchesUpButAClockChangeOnlyMovesTheAlarm() = runBlocking {
        app.db.settings().insertIfMissing(Settings())
        app.db.bookings().save(leavingIn(40).copy(id = 0))
        LeaveAlertReceiver().handle(app, Intent.ACTION_TIMEZONE_CHANGED)
        assertEquals(0, notifications.allNotifications.size)
        listOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED).forEach { action ->
            app.getSystemService(NotificationManager::class.java).cancelAll()
            LeaveAlertReceiver().handle(app, action)
            assertEquals(action, 1, notifications.allNotifications.size)
        }
    }
}
