package app.harpy.data

/*
 * What a record's choice is called, on screens and in files. Every menu that offers "Other" lets the
 * harpist say what it is, so take the name from here and never from the choice's own label.
 */

/** The words to keep with a record, which are none once something other than "Other" is chosen. */
fun ownWords(isOther: Boolean, typed: String): String = if (isOther) typed.trim() else ""

/** Ready to stand alone. The harpist may have typed "recording session", but "eBay sales" keeps its own capitals. */
private fun String.asName(): String = if (substringBefore(' ').any { it.isUpperCase() }) this else replaceFirstChar { it.uppercase() }

private fun named(label: String, isOther: Boolean, typed: String): String = ownWords(isOther, typed).asName().ifEmpty { label }

val Booking.typeName: String get() = named(type.label, type == BookingType.OTHER, otherType)
/** "wedding", for the middle of a sentence. The harpist's own words stay as they typed them, because Harpy can't tell which are names. */
val Booking.typeInSentence: String get() = ownWords(type == BookingType.OTHER, otherType).ifEmpty { type.label.lowercase() }
val OtherIncome.kindName: String get() = named(kind.label, kind == OtherIncomeKind.OTHER, otherKind)
val Expense.categoryName: String get() = named(category.label, category == ExpenseCategory.OTHER, otherCategory)
val HomeHours.workName: String get() = named(work.label, work == HomeWork.OTHER, otherWork)
val Equipment.kindName: String get() = named(kind.label, kind == EquipmentKind.OTHER, otherKind)
val Gig.kindName: String get() = named(kind.label, kind == GigKind.OTHER, otherKind)
val HarpProfile.typeName: String get() = named(type.label, type == HarpType.OTHER, otherType)
/** "Pedal harp" or "Lever harp", or null when nobody has said which. */
val Booking.harpName: String? get() = harp?.label

/*
 * What a booking can be, for the chips at the top of its form: the types that Harpy has, then the
 * ones that the harpist added, then "Other" for something that only comes up once.
 */

/** [words] are the name of one that the harpist added. A booking of it is an "Other" with those words. */
data class TypeChoice(val type: BookingType, val words: String = "") {
    val name: String get() = named(type.label, type == BookingType.OTHER, words)
    val isOwn: Boolean get() = words.isNotEmpty()
}

/** Shows each name once, because the same one may have been added on the phone and on the website. */
fun List<OwnBookingType>.typeChoices(): List<TypeChoice> {
    val harpys = BookingType.entries.map { TypeChoice(it) }
    val own = map { TypeChoice(BookingType.OTHER, it.name.trim()) }.filter { it.isOwn && harpys.called(it.words) == null }.distinctBy { it.words.lowercase() }
    return harpys.dropLast(1) + own + harpys.last()
}

fun List<TypeChoice>.called(name: String): TypeChoice? = firstOrNull { it.name.lowercase() == name.trim().lowercase() }

/** Which of these [booking] is. Words that aren't in the list are under "Other". */
fun List<TypeChoice>.choiceOf(booking: Booking): TypeChoice =
    called(booking.otherType)?.takeIf { it.isOwn && booking.type == BookingType.OTHER } ?: TypeChoice(booking.type)

/*
 * The genres of music that a client can ask for, for the chips under those: the ones that Harpy has,
 * and then the ones that the harpist added. A booking keeps the names of any that were chosen.
 */

/** Songs have these as tags too. */
val GENRES = listOf("Classical", "Celtic", "Folk", "Pop", "Film", "Jazz", "Sacred")

/** On one line, because a booking keeps one to a line, and with a capital like the rest of the list. */
fun genreName(typed: String): String = typed.trim().replace(Regex("\\s+"), " ").asName()

/** Shows each name once, for the same reason as [typeChoices]. */
fun List<OwnGenre>.genreChoices(): List<String> = (GENRES + map { genreName(it.name) }).filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

/** What the client asked for. */
val Booking.genreList: List<String> get() = genres.lines().filter { it.isNotBlank() }
/** "Classical, Pop" */
val Booking.genreNames: String get() = genreList.joinToString(", ")

/** Ways to pay that Harpy offers. Anything else is the harpist's own words, kept in the same column. */
val PAYMENT_METHODS = listOf("Bank transfer", "Cash", "Card")
const val OTHER_METHOD = "Other"

/** What to store when "Other" is chosen and [typed] says what it was. Typing one that Harpy offers is the same as choosing it. */
fun otherMethod(typed: String): String = typed.trim().asName().let { own -> PAYMENT_METHODS.firstOrNull { it.equals(own, ignoreCase = true) } ?: own.ifEmpty { OTHER_METHOD } }

/** "bank transfer", for the middle of a sentence. */
val Payment.methodInSentence: String get() = if (method in PAYMENT_METHODS || method == OTHER_METHOD) method.lowercase() else method

/*
 * Words typed before, the latest first, to be offered again so that the same thing keeps one name.
 */

private fun <T> List<T>.words(id: (T) -> Long, typed: (T) -> String): List<String> =
    sortedByDescending(id).map { typed(it).trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }

/** Without the ones that have a chip of their own. */
fun HarpyData.pastBookingTypes(): List<String> =
    ownBookingTypes.typeChoices().let { choices -> bookings.words({ it.id }) { ownWords(it.type == BookingType.OTHER, it.otherType) }.filter { choices.called(it) == null } }
fun HarpyData.pastIncomeKinds(): List<String> = otherIncome.words({ it.id }) { ownWords(it.kind == OtherIncomeKind.OTHER, it.otherKind) }
fun HarpyData.pastExpenseCategories(): List<String> = expenses.words({ it.id }) { ownWords(it.category == ExpenseCategory.OTHER, it.otherCategory) }
fun HarpyData.pastHomeWork(): List<String> = homeHours.words({ it.id }) { ownWords(it.work == HomeWork.OTHER, it.otherWork) }
fun HarpyData.pastEquipmentKinds(): List<String> = equipment.words({ it.id }) { ownWords(it.kind == EquipmentKind.OTHER, it.otherKind) }
fun HarpyData.pastHarpTypes(): List<String> = harpProfiles.words({ it.equipmentId }) { ownWords(it.type == HarpType.OTHER, it.otherType) }
fun HarpyData.pastCalls(): List<String> = invoices.words({ it.id }) { ownWords(it.otherCalls > 0, it.otherCallsName) }
fun HarpyData.pastGigKinds(): List<String> = gigs.words({ it.id }) { ownWords(it.kind == GigKind.OTHER, it.otherKind) }
fun HarpyData.pastPaymentMethods(): List<String> =
    payments.filter { it.creditInvoiceId == null && it.method !in PAYMENT_METHODS && it.method != OTHER_METHOD }.words({ it.id }) { it.method }
