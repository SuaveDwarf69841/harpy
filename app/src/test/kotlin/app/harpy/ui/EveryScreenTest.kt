package app.harpy.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import app.harpy.HarpyViewModel
import app.harpy.SampleData
import app.harpy.data.*
import app.harpy.domain.FinancialYear
import app.harpy.feature.contracts.withContracts
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

/**
 * Opens every screen, on a small phone with the largest text and on an ordinary one, and looks for
 * what a person would trip over: words cut off, buttons that a screen reader can't name, and
 * buttons too small to hit.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h5000dp-xhdpi")
class EveryScreenTest {
    @get:Rule val compose = createComposeRule()
    private val today = LocalDate.now().toEpochDay()
    private val year = FinancialYear.of(today).endYear

    private fun data() = SampleData.create().withContracts(today).let { base ->
        base.copy(
            // One booking that was called off, and lessons that nobody has been invoiced for.
            bookings = base.bookings.map { if (it.id == 3L) it.copy(status = BookingStatus.CANCELLED) else it } +
                listOf(4L, 5L).map { Booking(20 + it, type = BookingType.LESSON, clientId = 2, date = today - it, startMinute = 960, endMinute = 1005, studentId = 1) },
            otherIncome = listOf(OtherIncome(1, today - 12, OtherIncomeKind.TIPS, "Harbour View Hotel", 6_500)),
            homeHours = listOf(HomeHours(1, today - 1, 90), HomeHours(2, today - 35, 120, HomeWork.ADMIN, "Invoices and email")),
            bankLines = listOf(BankLine(1, today - 2, "Transfer from Harbour View Events INV-0002", 48_000), BankLine(2, today - 3, "WATTLE GROCER 1234 PERTH", -8_215), BankLine(3, today - 10, "WATTLE GROCER 1234 PERTH", -6_140)),
            deleted = listOf(DeletedRecord(1, System.currentTimeMillis(), "Expense, Strings Direct", "{}")),
        )
    }

    private val routes = listOf(
        Routes.HOME, Routes.CALENDAR, Routes.MONEY, Routes.MUSIC, Routes.TAX, Routes.WELCOME, Routes.SETTINGS, Routes.BACKUP, Routes.RESTORE, Routes.CLIENTS, Routes.PACKAGES, Routes.EXPENSES, Routes.TRIPS,
        Routes.PHONE_CALENDAR, Routes.EQUIPMENT, Routes.HARPS, Routes.EMAIL_SETUP, Routes.DELETED, Routes.APP_LOCK, Routes.FOLLOW_UPS, Routes.OTHER_INCOME, Routes.HOME_HOURS, Routes.BRANDING, Routes.CONTRACTS,
        Routes.yearChecklist(year), Routes.bankCheck(year), Routes.booking(1), Routes.booking(2), Routes.booking(3), Routes.booking(5), Routes.editBooking(1), Routes.editBooking(), Routes.client(3), Routes.editClient(3), Routes.student(1),
        Routes.editStudent(1), Routes.editLessonNote(1), Routes.invoice(1), Routes.invoice(5), Routes.editInvoice(4), Routes.LESSONS_TO_BILL, Routes.editInvoice(clientId = 2, toBill = true), Routes.editInvoice(clientId = 2), Routes.invoicePaper(1), Routes.contract(1), Routes.editContract(1), Routes.signContract(1),
        Routes.contractPaper(1), Routes.wording(ContractKind.PERFORMANCE), Routes.editSong(1), Routes.editSong(bookingId = 1), Routes.song(1), Routes.setList(1), Routes.packing(1), Routes.editExpense(3), Routes.editOtherIncome(1), Routes.editTrip(1),
        Routes.editEquipment(1), Routes.harp(1), Routes.harpSetup(1), Routes.editCare(6, harpId = 1), Routes.editCareJob(1, 1),
    )

    @Test fun withTheLargestTextOnASmallPhone() = visit(textSize = 2f)

    @Test @Config(qualifiers = "w412dp-h4000dp-xhdpi") fun withOrdinaryText() = visit(textSize = 1f)

    private fun visit(textSize: Float) {
        var route by mutableStateOf<String?>(null)
        var visit by mutableIntStateOf(0)
        RuntimeEnvironment.setFontScale(textSize)
        val data = data()
        val viewModel = HarpyViewModel(ApplicationProvider.getApplicationContext())
        compose.setContent { key(visit) { HarpyTheme { HarpyRoot(data, viewModel, route, { }) } } }
        val problems = routes.flatMap { to ->
            route = to
            visit++
            compose.waitForIdle()
            (unnamed() + tooSmall() + cutOff()).distinct().map { "$to: $it" }
        }
        assertEquals("", problems.joinToString("\n"))
    }

    private fun words(node: SemanticsNode): String =
        (node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text)).joinToString(" ").trim()

    private fun clickable() = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { it.boundsInRoot.width > 0 && it.boundsInRoot.height > 0 }

    private fun unnamed() = clickable().filter { words(it).isEmpty() }.map { "no name at ${it.boundsInRoot}, inside ${it.parent?.let(::words)}" }

    private fun tooSmall(): List<String> {
        val dp = compose.density.density
        return clickable().filter { it.touchBoundsInRoot.let { box -> box.width / dp < 47.5f || box.height / dp < 47.5f } }
            .map { "too small, ${(it.touchBoundsInRoot.width / dp).toInt()} by ${(it.touchBoundsInRoot.height / dp).toInt()}: ${words(it)}" }
    }

    private fun cutOff(): List<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes()
        .filter { it.config.getOrNull(SemanticsProperties.EditableText) == null }
        .mapNotNull { node ->
            val found = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(found)
            val layout = found.firstOrNull() ?: return@mapNotNull null
            val text = layout.layoutInput.text.text
            val lines = 0 until layout.lineCount
            val short = layout.multiParagraph.height > node.size.height + 2 || layout.lineCount == 1 && layout.multiParagraph.maxIntrinsicWidth > node.size.width + 2
            val split = lines.drop(1).map { layout.getLineStart(it) }.firstOrNull { it in 1..<text.length && text[it - 1].isLetterOrDigit() && text[it].isLetterOrDigit() }
            when {
                node.size.width == 0 || node.size.height == 0 -> null
                lines.any(layout::isLineEllipsized) -> "ends in dots: $text"
                short -> "cut off: $text"
                split != null -> "splits a word: ${text.take(split)}|${text.drop(split)}"
                else -> null
            }
        }
}
