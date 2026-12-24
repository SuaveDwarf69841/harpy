package app.harpy.feature.students

import app.harpy.data.Booking
import app.harpy.data.BookingStatus
import app.harpy.data.HarpyData
import app.harpy.data.LessonNote
import app.harpy.data.Student
import app.harpy.domain.asLongDate
import app.harpy.domain.isActive
import app.harpy.domain.notOver
import app.harpy.domain.upcoming

/** Newest first. */
fun HarpyData.lessonHistory(studentId: Long): List<LessonNote> =
    notesFor(studentId).sortedWith(compareByDescending<LessonNote> { it.date }.thenByDescending { it.id })

/** The notes from this lesson, unless they were written about someone who has since been swapped for another student. */
fun HarpyData.noteOf(lesson: Booking): LessonNote? = lessonNotes.firstOrNull { it.bookingId == lesson.id && it.studentId == lesson.studentId }

/** What the student was last asked to practise, before a lesson on [date]. */
fun HarpyData.practiceBefore(studentId: Long, date: Long): LessonNote? = lessonHistory(studentId).firstOrNull { it.date < date && it.practice.isNotBlank() }

fun HarpyData.nextLesson(studentId: Long, today: Long, minute: Int): Booking? = bookings.filter { it.studentId == studentId }.upcoming(today).notOver(today, minute).firstOrNull()

fun HarpyData.lessonsSoFar(studentId: Long, today: Long): Int =
    bookings.count { it.studentId == studentId && it.isActive && (it.date < today || it.status == BookingStatus.COMPLETED) }

/** A message for the student, or whoever looks after them. */
fun practiceMessage(student: Student, note: LessonNote): String = "Practice for ${student.name}, from ${note.date.asLongDate()}:\n\n${note.practice}"

fun LessonNote.trimmed() = copy(covered = covered.trim(), practice = practice.trim())

fun Student.trimmed() = copy(name = name.trim(), level = level.trim(), goals = goals.trim())
