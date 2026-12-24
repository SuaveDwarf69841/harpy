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
    val kmRates: List<KmRate> = emptyList(),
    val settings: Settings = Settings(),
    val branding: Branding = Branding(),
    val students: List<Student> = emptyList(),
    val lessonNotes: List<LessonNote> = emptyList(),
    val sheets: List<Sheet> = emptyList(),
    val contracts: List<Contract> = emptyList(),
    val contractWordings: List<ContractWording> = emptyList(),
    val equipment: List<Equipment> = emptyList(),
    val harpProfiles: List<HarpProfile> = emptyList(),
    val careJobs: List<CareJob> = emptyList(),
    val careEntries: List<CareEntry> = emptyList(),
    val taxYearDetails: List<TaxYearDetails> = emptyList(),
    val otherIncome: List<OtherIncome> = emptyList(),
    val homeHours: List<HomeHours> = emptyList(),
    val bankLines: List<BankLine> = emptyList(),
    val deleted: List<DeletedRecord> = emptyList(),
    val followUps: List<FollowUp> = emptyList(),
    val invoiceBookings: List<InvoiceBooking> = emptyList(),
    val timeOff: List<TimeOff> = emptyList(),
    val untoldChanges: List<UntoldChange> = emptyList(),
) {
    private val clientsById by lazy { clients.associateBy { it.id } }
    private val bookingsById by lazy { bookings.associateBy { it.id } }
    private val invoicesById by lazy { invoices.associateBy { it.id } }
    private val linesByInvoice by lazy { invoiceLines.groupBy { it.invoiceId } }
    private val covered by lazy { invoiceBookings.toSet() }
    private val paymentsByInvoice by lazy { payments.groupBy { it.invoiceId } }

    fun client(id: Long?): Client? = clientsById[id]
    fun booking(id: Long?): Booking? = bookingsById[id]
    fun invoice(id: Long?): Invoice? = invoicesById[id]
    fun song(id: Long?): Song? = songs.firstOrNull { it.id == id }
    fun linesOf(invoiceId: Long): List<InvoiceLine> = linesByInvoice[invoiceId].orEmpty()
    fun paymentsOf(invoiceId: Long): List<Payment> = paymentsByInvoice[invoiceId].orEmpty()
    fun invoicesFor(bookingId: Long): List<Invoice> = invoices.filter { it.bookingId == bookingId }
    /** Every invoice or quote that charges for this booking, alone or among others. */
    fun invoicesCovering(bookingId: Long): List<Invoice> = invoices.filter { it.bookingId == bookingId || InvoiceBooking(it.id, bookingId) in covered }

    /** The bookings that an invoice for several of them charges for, in date order. */
    fun bookingsOn(invoiceId: Long): List<Booking> =
        invoiceBookings.filter { it.invoiceId == invoiceId }.mapNotNull { booking(it.bookingId) }.sortedWith(compareBy({ it.date }, { it.startMinute }))

    fun packingFor(bookingId: Long): List<PackingItem> = packing.filter { it.bookingId == bookingId }
    fun setListFor(bookingId: Long): List<SetListItem> = setListItems.filter { it.bookingId == bookingId }

    fun student(id: Long?): Student? = students.firstOrNull { it.id == id }
    fun studentsOf(clientId: Long): List<Student> = students.filter { it.clientId == clientId }
    fun notesFor(studentId: Long): List<LessonNote> = lessonNotes.filter { it.studentId == studentId }
    fun sheetsFor(songId: Long): List<Sheet> = sheets.filter { it.songId == songId }
    fun contract(id: Long?): Contract? = contracts.firstOrNull { it.id == id }
    fun contractsFor(bookingId: Long): List<Contract> = contracts.filter { it.bookingId == bookingId }
    fun equipment(id: Long?): Equipment? = equipment.firstOrNull { it.id == id }

    /** The harps still owned, by name. */
    fun harps(): List<Equipment> = equipment.filter { it.kind == EquipmentKind.HARP && it.soldDate == null }

    /** The booking's own title, or a sensible stand-in such as "Wedding, Priya Nair" or "Lesson, Isla". */
    fun titleOf(booking: Booking): String =
        booking.title.ifBlank { listOfNotNull(booking.type.label, student(booking.studentId)?.name?.ifBlank { null } ?: client(booking.clientId)?.name).joinToString(", ") }
}
