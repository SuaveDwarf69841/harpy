package app.harpy.feature.invoices

import app.harpy.data.Booking
import app.harpy.data.HarpType
import app.harpy.data.HarpyData
import app.harpy.data.ServicePackage
import app.harpy.data.harpName
import app.harpy.domain.asMoney
import app.harpy.feature.bookings.feeFrom

/*
 * What the price list charges. A package can cost a different amount on each harp, and the harpist's
 * PA goes on top. A booking remembers which harp, which package and what for the PA. Its fee starts as
 * the price of those, and from then on it is the harpist's to change.
 */

/** The harps that a booking can be on, and that a package can have a price for. */
val HARPS = listOf(HarpType.PEDAL, HarpType.LEVER)

/** What clients see for the PA, until the harpist gives it a name on the price list. */
const val PA_NAME = "PA system"

/** Whether it has a price for each harp, instead of one for both. */
val ServicePackage.isByHarp: Boolean get() = pedalCents != null || leverCents != null

/**
 * What it costs on [harp]. Null when it isn't offered on that one, and when the price depends on the harp but nobody has said which.
 * The first price is read from [ServicePackage.priceCents], which is where a Harpy that knows of only one would have changed it.
 */
fun ServicePackage.priceOn(harp: HarpType?): Long? = when {
    !isByHarp -> priceCents
    harp == HarpType.PEDAL -> pedalCents?.let { priceCents }
    harp == HarpType.LEVER -> if (pedalCents == null) priceCents else leverCents
    else -> null
}

/** Has a price for each harp. It isn't offered on one without a price. */
fun ServicePackage.byHarp(pedal: Long?, lever: Long?): ServicePackage {
    val (onPedal, onLever) = listOf(pedal, lever).map { cents -> cents?.takeIf { it > 0 } }
    return copy(priceCents = onPedal ?: onLever ?: 0, pedalCents = onPedal, leverCents = onLever)
}

/** Something to choose from the price list. [harp] is only there when the price is for that harp. */
data class Price(val item: ServicePackage, val harp: HarpType?, val cents: Long) {
    /** "Ceremony", or "Ceremony, pedal harp". */
    val name: String get() = item.nameOn(harp)
}

private fun ServicePackage.nameOn(harp: HarpType?) = listOfNotNull(name.trim(), harp?.label?.lowercase()).joinToString(", ")

/** The prices to choose from for [harp]. Until the harpist says which one, a package that depends on it is there once for each. */
fun List<ServicePackage>.pricesOn(harp: HarpType?): List<Price> = flatMap { item ->
    if (!item.isByHarp) listOf(Price(item, null, item.priceCents))
    else HARPS.filter { harp == null || it == harp }.mapNotNull { on -> item.priceOn(on)?.let { Price(item, on, it) } }
}

/** The packages that a booking can be priced from, which is all but the PA. */
fun HarpyData.packagePrices(harp: HarpType?): List<Price> = packages.filterNot { it.isPa }.pricesOn(harp)

/** The PA on the price list, or null until the harpist puts it there. */
fun HarpyData.pa(): ServicePackage? = packages.firstOrNull { it.isPa }

/** "$650.00", or a line for each harp that it has a price for. */
fun ServicePackage.priceText(): String = listOf(this).pricesOn(null).joinToString("\n") { listOfNotNull(it.harp?.label, it.cents.asMoney()).joinToString(" ") }

/** The fee and the PA together, which is what the client pays before travel. Null until there is a fee. */
val Booking.agreedCents: Long? get() = feeCents?.plus(paCents ?: 0)

/** What [agreedCents] is for and who named it, such as "Ceremony $650.00, PA $150.00" with "Quoted by you" under it. */
fun HarpyData.feeDetail(booking: Booking): String {
    val what = packageOf(booking)?.name?.trim()
    val pa = booking.paCents ?: 0
    val parts = if (pa > 0) "${what ?: "Fee"} ${booking.feeCents!!.asMoney()}, PA ${pa.asMoney()}" else what
    return listOfNotNull(parts, booking.feeFrom().ifEmpty { null }).ifEmpty { listOf("Fee") }.joinToString("\n")
}

/** "Pedal harp and PA", as far as the harpist has said. */
fun Booking.whatItTakes(): String = listOfNotNull(harpName, "PA".takeIf { paCents != null }).joinToString(" and ")

/**
 * Plays it on [harp]. A fee straight from the price list follows, and one that the harpist changed stays.
 * It lets go of a package that isn't offered on this harp.
 */
fun HarpyData.withHarp(booking: Booking, harp: HarpType?): Booking {
    val item = packageOf(booking) ?: return booking.copy(harp = harp)
    val price = item.priceOn(harp)
    return booking.copy(harp = harp, packageId = item.id.takeIf { price != null }, feeCents = if (booking.feeCents == item.priceOn(booking.harp)) price else booking.feeCents)
}

/** Prices it from the price list. With null it isn't from there any more, and a fee that the harpist changed stays. */
fun HarpyData.withPrice(booking: Booking, price: Price?): Booking = when {
    // The harpist's own price is never what the client proposed.
    price != null -> booking.copy(harp = price.harp ?: booking.harp, packageId = price.item.id, feeCents = price.cents, feeProposed = false)
    packageOf(booking)?.priceOn(booking.harp) == booking.feeCents -> booking.copy(packageId = null, feeCents = null)
    else -> booking.copy(packageId = null)
}

/** Brings the PA, for what it costs on the price list, or leaves it at home. */
fun HarpyData.withPa(booking: Booking, wanted: Boolean): Booking = booking.copy(paCents = if (wanted) pa()?.priceCents ?: 0 else null)
