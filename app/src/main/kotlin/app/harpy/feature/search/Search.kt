package app.harpy.feature.search

import app.harpy.data.Booking
import app.harpy.data.Client
import app.harpy.data.Expense
import app.harpy.data.HarpyData
import app.harpy.data.Song
import app.harpy.data.Student
import app.harpy.data.categoryName
import app.harpy.data.harpName
import app.harpy.data.typeName
import app.harpy.domain.InvoiceSummary
import app.harpy.domain.asLongDate
import app.harpy.domain.asMoney
import app.harpy.domain.summarise
import app.harpy.domain.timeBlock
import app.harpy.feature.invoices.searchText
import app.harpy.feature.music.searchable

/** What a search turned up, the likeliest first in each list. */
data class Found(
    val clients: List<Client> = emptyList(),
    val students: List<Student> = emptyList(),
    val bookings: List<Booking> = emptyList(),
    val invoices: List<InvoiceSummary> = emptyList(),
    val songs: List<Song> = emptyList(),
    val expenses: List<Expense> = emptyList(),
) {
    val isEmpty: Boolean get() = this == Found()
}

/** Every record with its words ready to look through, so that years of them can be searched while someone types. */
class SearchIndex(data: HarpyData, today: Long) {
    private class Entry<T>(val item: T, text: String) {
        val words = text.searchable()
    }

    private fun <T> List<T>.index(text: (T) -> String) = map { Entry(it, text(it)) }
    private fun <T> List<Entry<T>>.with(wanted: List<String>) = filter { entry -> wanted.all { it in entry.words } }.map { it.item }

    private val clients = data.clients.index { "${it.name} ${it.greetingName} ${it.businessName} ${it.phone} ${it.phone.filter(Char::isDigit)} ${it.abn} ${it.abn.filter(Char::isDigit)} ${it.email} ${it.invoiceEmail} ${it.address} ${it.invoiceAddress} ${it.notes}" }
    private val students = data.students.index { "${it.name} ${data.client(it.clientId)?.name.orEmpty()} ${it.level}" }
    // What is coming up, soonest first, and then back through the past.
    private val bookings = data.bookings.sortedBy { it.timeBlock().start }.partition { it.date >= today }.let { (ahead, past) -> ahead + past.reversed() }
        .index { "${data.titleOf(it)} ${it.typeName} ${data.client(it.clientId)?.name.orEmpty()} ${it.venue} ${it.address} ${it.genres} ${it.notes} ${it.date.asLongDate()} ${it.status.label} ${it.harpName.orEmpty()} ${data.packageOf(it)?.name.orEmpty()}" }
    private val invoices = data.invoices.sortedByDescending { it.issueDate }.map { data.summarise(it, today) }.index { "${data.searchText(it)} ${it.invoice.issueDate.asLongDate()}" }
    private val songs = data.songs.index { "${it.title} ${it.composer} ${it.tags} ${it.notes}" }
    private val expenses = data.expenses.sortedByDescending { it.date }
        .index { "${it.supplier} ${it.categoryName} ${it.notes} ${it.amountCents.asMoney()} ${it.amountCents.asMoney().replace(",", "")} ${it.date.asLongDate()}" }

    /** Records that have every word of [text], in any order. "hotel november" finds what was played at a hotel in any November. */
    fun find(text: String): Found {
        val wanted = text.searchable().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (wanted.sumOf { it.length } < LEAST) return Found()
        return Found(clients.with(wanted), students.with(wanted), bookings.with(wanted), invoices.with(wanted), songs.with(wanted), expenses.with(wanted))
    }

    companion object {
        /** One letter is in nearly everything. */
        const val LEAST = 2
    }
}
