package app.harpy.feature.contracts

import app.harpy.data.*
import app.harpy.feature.paper.Dot
import app.harpy.feature.paper.Signature
import kotlin.math.sin

/** Loops that look something like a name. */
fun scribble(loops: Int = 5): Signature = Signature(
    listOf(
        (0..loops * 12).map { i -> Dot(120 + i * 660 / (loops * 12) + (sin(i / 1.9) * 38).toInt(), 200 + (sin(i / 1.9 + 1.3) * (110 - i)).toInt()) },
        (0..10).map { i -> Dot(200 + i * 62, 315 - i * 3) },
    ),
)

/** One signed contract for the wedding, one still to sign for the hotel, and one for lessons with a blank in it. */
fun HarpyData.withContracts(today: Long): HarpyData {
    val wedding = newContract(1, 1, today - 20).copy(
        id = 1, status = ContractStatus.SIGNED, signerName = "Priya Nair", signature = scribble().encode(), signedDate = today - 18, signedMinute = 14 * 60 + 5,
        harpistName = "Willow Harp", harpistSignature = scribble(3).encode(),
    )
    val hotel = newContract(3, 3, today - 1).copy(id = 2)
    val lessons = newContract(2, 2, today).copy(id = 3)
    return copy(contracts = listOf(wedding, hotel, lessons), branding = branding.copy(signature = scribble(3).encode()))
}
