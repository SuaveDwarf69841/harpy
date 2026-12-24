package app.harpy.data

/**
 * Every record in the app at one moment. Screens and calculations read from this.
 * A solo business has a few thousand rows at most, so holding them in memory is cheap and keeps
 * the calculations plain functions that are easy to test.
 */
data class HarpyData(
    val clients: List<Client> = emptyList(),
    val bookings: List<Booking> = emptyList(),
    val packing: List<PackingItem> = emptyList(),
    val songs: List<Song> = emptyList(),
    val setListItems: List<SetListItem> = emptyList(),
    val packages: List<ServicePackage> = emptyList(),
    val invoices: List<Invoice> = emptyList(),
    val invoiceLines: List<InvoiceLine> = emptyList(),
    val payments: List<Payment> = emptyList(),
    val expenses: List<Expense> = emptyList(),
    val trips: List<Trip> = emptyList(),
    val equipment: List<Equipment> = emptyList(),
    val kmRates: List<KmRate> = emptyList(),
    val settings: Settings = Settings(),
) {
    private val clientsById by lazy { clients.associateBy { it.id } }
    private val bookingsById by lazy { bookings.associateBy { it.id } }
    private val invoicesById by lazy { invoices.associateBy { it.id } }
    private val linesByInvoice by lazy { invoiceLines.groupBy { it.invoiceId } }
    private val paymentsByInvoice by lazy { payments.groupBy { it.invoiceId } }

    fun client(id: Long?): Client? = clientsById[id]
    fun booking(id: Long?): Booking? = bookingsById[id]
    fun invoice(id: Long?): Invoice? = invoicesById[id]
    fun song(id: Long?): Song? = songs.firstOrNull { it.id == id }
    fun linesOf(invoiceId: Long): List<InvoiceLine> = linesByInvoice[invoiceId].orEmpty()
    fun paymentsOf(invoiceId: Long): List<Payment> = paymentsByInvoice[invoiceId].orEmpty()
    fun invoicesFor(bookingId: Long): List<Invoice> = invoices.filter { it.bookingId == bookingId }
    fun packingFor(bookingId: Long): List<PackingItem> = packing.filter { it.bookingId == bookingId }
    fun setListFor(bookingId: Long): List<SetListItem> = setListItems.filter { it.bookingId == bookingId }

    fun equipment(id: Long?): Equipment? = equipment.firstOrNull { it.id == id }

    /** The harps still owned, by name. */
    fun harps(): List<Equipment> = equipment.filter { it.kind == EquipmentKind.HARP && it.soldDate == null }

    /** The booking's own title, or a sensible stand-in such as "Wedding, Priya Nair". */
    fun titleOf(booking: Booking): String =
        booking.title.ifBlank { listOfNotNull(booking.type.label, client(booking.clientId)?.name).joinToString(", ") }
}
