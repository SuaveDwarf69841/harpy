package app.harpy.data

/**
 * Every record in the app at one moment. Screens and calculations read from this.
 * A solo business has a few thousand rows at most, so holding them in memory is cheap and keeps
 * the calculations plain functions that are easy to test.
 *
 * Everything on a screen is worked out again after every change, so look a record up with the
 * functions below. Searching a whole list for each record of another takes seconds after a few years.
 */
data class HarpyData(
    val clients: List<Client> = emptyList(),
    val clientContacts: List<ClientContact> = emptyList(),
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
    /** As they are stored. Read them with typeChoices() in OwnWords.kt, which shows each once. */
    val ownBookingTypes: List<OwnBookingType> = emptyList(),
    val gigs: List<Gig> = emptyList(),
    val gigTasks: List<GigTask> = emptyList(),
    val musicians: List<Musician> = emptyList(),
    val musicianGear: List<MusicianGear> = emptyList(),
    val gigMusicians: List<GigMusician> = emptyList(),
    val gigGear: List<GigGear> = emptyList(),
    val demos: List<Demo> = emptyList(),
    val gigCounts: List<GigCount> = emptyList(),
) {
    private val clientsById by lazy { clients.associateBy { it.id } }
    private val contactsByClient by lazy { clientContacts.groupBy { it.clientId } }
    private val bookingsById by lazy { bookings.associateBy { it.id } }
    private val invoicesById by lazy { invoices.associateBy { it.id } }
    private val linesByInvoice by lazy { invoiceLines.groupBy { it.invoiceId } }
    private val paymentsByInvoice by lazy { payments.groupBy { it.invoiceId } }
    private val songsById by lazy { songs.associateBy { it.id } }
    private val studentsById by lazy { students.associateBy { it.id } }
    private val bookingsByClient by lazy { bookings.groupBy { it.clientId } }
    private val bookingsByPayer by lazy { bookings.groupBy { it.payerId } }
    private val expensesByDay by lazy { expenses.groupBy { it.date } }
    private val invoicesByBooking by lazy { invoices.groupBy { it.bookingId } }
    private val packingByBooking by lazy { packing.groupBy { it.bookingId } }
    private val setListByBooking by lazy { setListItems.groupBy { it.bookingId } }
    private val notesByStudent by lazy { lessonNotes.groupBy { it.studentId } }
    private val sheetsBySong by lazy { sheets.groupBy { it.songId } }
    private val contractsByBooking by lazy { contracts.groupBy { it.bookingId } }
    private val bookingsByInvoice by lazy {
        invoiceBookings.groupBy({ it.invoiceId }) { booking(it.bookingId) }
            .mapValues { (_, bookings) -> bookings.filterNotNull().sortedWith(compareBy({ it.date }, { it.startMinute })) }
    }
    private val coveringByBooking by lazy {
        val covered = invoiceBookings.groupBy({ it.invoiceId }) { it.bookingId }
        invoices.flatMap { invoice -> (covered[invoice.id].orEmpty() + listOfNotNull(invoice.bookingId)).distinct().map { it to invoice } }.groupBy({ it.first }) { it.second }
    }

    private val tasksByGig by lazy { gigTasks.groupBy { it.gigId } }
    private val gearByMusician by lazy { musicianGear.groupBy { it.musicianId } }

    fun client(id: Long?): Client? = clientsById[id]
    /** Everybody else to reach about a client, and their other numbers and emails, in the order the harpist gave them. */
    fun contactsOf(clientId: Long): List<ClientContact> = contactsByClient[clientId].orEmpty()
    fun booking(id: Long?): Booking? = bookingsById[id]
    fun invoice(id: Long?): Invoice? = invoicesById[id]
    fun song(id: Long?): Song? = songsById[id]
    fun linesOf(invoiceId: Long): List<InvoiceLine> = linesByInvoice[invoiceId].orEmpty()
    fun paymentsOf(invoiceId: Long): List<Payment> = paymentsByInvoice[invoiceId].orEmpty()
    /** What this client booked, whoever the invoice goes to. */
    fun bookingsOf(clientId: Long): List<Booking> = bookingsByClient[clientId].orEmpty()
    /** What this client gets the invoice for, whoever booked it. */
    fun bookingsBilledTo(clientId: Long): List<Booking> = bookingsByPayer[clientId].orEmpty()
    fun expensesOn(day: Long): List<Expense> = expensesByDay[day].orEmpty()
    fun invoicesFor(bookingId: Long): List<Invoice> = invoicesByBooking[bookingId].orEmpty()
    /** Every invoice or quote that charges for this booking, alone or among others. */
    fun invoicesCovering(bookingId: Long): List<Invoice> = coveringByBooking[bookingId].orEmpty()

    /** The bookings that an invoice for several of them charges for, in date order. */
    fun bookingsOn(invoiceId: Long): List<Booking> = bookingsByInvoice[invoiceId].orEmpty()

    /** What an invoice or quote is for, whether that is one booking or several. */
    fun bookingsFor(invoice: Invoice): List<Booking> = (listOfNotNull(booking(invoice.bookingId)) + bookingsOn(invoice.id)).distinct()

    fun packingFor(bookingId: Long): List<PackingItem> = packingByBooking[bookingId].orEmpty()
    fun setListFor(bookingId: Long): List<SetListItem> = setListByBooking[bookingId].orEmpty()

    fun student(id: Long?): Student? = studentsById[id]
    fun studentsOf(clientId: Long): List<Student> = students.filter { it.clientId == clientId }
    fun notesFor(studentId: Long): List<LessonNote> = notesByStudent[studentId].orEmpty()
    fun sheetsFor(songId: Long): List<Sheet> = sheetsBySong[songId].orEmpty()
    fun contract(id: Long?): Contract? = contracts.firstOrNull { it.id == id }
    fun contractsFor(bookingId: Long): List<Contract> = contractsByBooking[bookingId].orEmpty()
    fun equipment(id: Long?): Equipment? = equipment.firstOrNull { it.id == id }

    /** The harps still owned, by name. */
    fun harps(): List<Equipment> = equipment.filter { it.kind == EquipmentKind.HARP && it.soldDate == null }

    fun gig(id: Long?): Gig? = gigs.firstOrNull { it.id == id }
    fun gigOf(bookingId: Long): Gig? = gigs.firstOrNull { it.bookingId == bookingId }
    fun tasksFor(gigId: Long): List<GigTask> = tasksByGig[gigId].orEmpty()
    fun musician(id: Long?): Musician? = musicians.firstOrNull { it.id == id }
    fun gearOf(musicianId: Long): List<MusicianGear> = gearByMusician[musicianId].orEmpty()
    fun playersAt(gigId: Long): List<GigMusician> = gigMusicians.filter { it.gigId == gigId }
    fun gearFor(gigId: Long): List<GigGear> = gigGear.filter { it.gigId == gigId }
    fun demosOf(songId: Long): List<Demo> = demos.filter { it.songId == songId }
    fun countsFor(gigId: Long): List<GigCount> = gigCounts.filter { it.gigId == gigId }

    /** The booking's own title, or a sensible stand-in such as "Wedding, Priya Nair" or "Lesson, Isla". */
    fun titleOf(booking: Booking): String =
        booking.title.ifBlank { listOfNotNull(booking.typeName, student(booking.studentId)?.name?.ifBlank { null } ?: client(booking.contactId)?.name).joinToString(", ") }
}
