package app.harpy.feature.students

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.harpy.SampleData
import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.BookingType
import app.harpy.data.LessonNote
import app.harpy.data.Student
import app.harpy.feature.clients.canDeleteClient
import app.harpy.feature.clients.matching
import app.harpy.feature.music.LiveApp
import app.harpy.ui.Routes
import app.harpy.ui.openHarpy
import app.harpy.ui.screenshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class StudentsTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now().toEpochDay()
    private val lesson = Booking(30, "", BookingType.LESSON, clientId = 2, date = today, startMinute = 540, endMinute = 585, studentId = 1)
    private val taught = SampleData.create().let { it.copy(bookings = it.bookings + lesson) }

    @Test fun historyIsNewestFirstAndKnowsWhatWasSet() {
        val data = taught.copy(lessonNotes = taught.lessonNotes.reversed() + LessonNote(3, 1, 30, today, "Bar 24", ""))
        assertEquals(listOf(3L, 1L, 2L), data.lessonHistory(1).map { it.id })
        assertEquals(1L, data.practiceBefore(1, today)!!.id)
        assertEquals("skips lessons where nothing was set", 1L, data.practiceBefore(1, today + 7)!!.id)
        assertNull(data.practiceBefore(1, today - 11))
        assertEquals(3L, data.noteOf(lesson)!!.id)
        assertNull("the notes are about someone else now", data.noteOf(lesson.copy(studentId = 2)))
    }

    @Test fun onlyLessonsThatHappenedCount() {
        val bookings = listOf(
            lesson.copy(id = 31, date = today - 7), lesson.copy(id = 32, date = today - 14, status = BookingStatus.CANCELLED),
            lesson.copy(id = 33, status = BookingStatus.COMPLETED), lesson.copy(id = 34, date = today + 7), lesson.copy(id = 35, date = today - 7, studentId = 2),
        )
        assertEquals(2, taught.copy(bookings = bookings).lessonsSoFar(1, today))
    }

    @Test fun aParentIsFoundByTheirChildsName() {
        assertEquals(listOf(2L), taught.clients.matching("isl", taught.students).map { it.id })
        assertFalse(taught.copy(bookings = emptyList(), invoices = emptyList()).canDeleteClient(2))
    }

    @Test fun studentScreen() {
        compose.openHarpy(Routes.student(1))
        compose.onNodeWithText("Practising now").assertIsDisplayed()
        compose.screenshot("student")
        compose.onNodeWithText("Placing both hands before playing").performScrollTo()
        compose.screenshot("student-lower")
    }

    @Test fun studentScreenDark() {
        compose.openHarpy(Routes.student(1), dark = true)
        compose.screenshot("student-dark")
    }

    @Test fun smallPhoneWithLargeText() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-xhdpi")
        RuntimeEnvironment.setFontScale(2f)
        compose.openHarpy(Routes.student(1))
        compose.screenshot("large-student")
        compose.onNodeWithText("Lesson notes").performScrollTo()
        compose.screenshot("large-student-lower")
    }

    @Test fun clientsAndStudents() {
        compose.openHarpy(Routes.client(2))
        compose.onNodeWithText("Isla").assertIsDisplayed()
        compose.screenshot("client-student")
    }

    @Test fun studentList() {
        compose.openHarpy(Routes.CLIENTS)
        compose.onNodeWithText("Students").performClick()
        compose.onNodeWithText("Isla").assertIsDisplayed()
        compose.screenshot("students")
        compose.onNodeWithText("Search by name").performTextInput("zz")
        compose.onNodeWithText("No match").assertIsDisplayed()
    }

    @Test fun writingNotesAfterALesson() {
        val app = LiveApp(compose, Routes.booking(30), taught)
        compose.onNodeWithText("Greensleeves to bar 24", substring = true).performScrollTo().assertIsDisplayed()
        compose.screenshot("lesson")
        compose.onNodeWithText("Add lesson notes").performScrollTo().performClick()
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Write something here or below first.").assertExists()
        compose.onNodeWithText("What you covered").performTextInput("Memorised to bar 24")
        compose.onNodeWithText("To practise for next time").performTextInput("Bars 25 to 32\n")
        compose.screenshot("lesson-note-edit")
        compose.onNodeWithText("Save").performClick()
        val note = app.until { it.lessonNotes.size == 3 }.lessonNotes.single { it.bookingId == 30L }
        assertEquals(LessonNote(note.id, 1, 30, today, "Memorised to bar 24", "Bars 25 to 32"), note)
        app.untilShown("Memorised to bar 24")
    }

    @Test fun addingAndDeletingAStudent() {
        val app = LiveApp(compose, Routes.editStudent(clientId = 1), taught)
        compose.onNodeWithText("Add student").performClick()
        compose.onNodeWithText("Add the student's name.").assertExists()
        compose.onNodeWithText("Name").performTextInput("Anya ")
        compose.onNodeWithText("Add student").performClick()
        assertEquals(Student(2, 1, "Anya"), app.until { it.students.size == 2 }.student(2))
        app.untilShown("No notes yet")
        compose.onNodeWithContentDescription("Edit student").performClick()
        compose.onNodeWithText("Delete student").performClick()
        compose.onNodeWithText("Delete").performClick()
        assertTrue(app.until { it.students.size == 1 }.bookings.any { it.studentId == 1L })
    }

    @Test fun deletingAStudentKeepsTheirLessons() {
        val app = LiveApp(compose, Routes.editStudent(1), taught)
        compose.onNodeWithText("Delete student").performClick()
        compose.onNodeWithText("The notes from their 2 lessons go too.", substring = true).assertExists()
        compose.onAllNodesWithText("Delete").onFirst().performClick()
        val data = app.until { it.students.isEmpty() }
        assertTrue(data.lessonNotes.isEmpty())
        assertEquals(taught.bookings.size, data.bookings.size)
    }
}
