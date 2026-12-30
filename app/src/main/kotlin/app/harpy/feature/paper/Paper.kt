package app.harpy.feature.paper

import app.harpy.data.HarpyData
import app.harpy.data.PaperStyle

/** The words on a printed quote, invoice, receipt or contract, ready to be laid out by [PaperPrinter], or by [PaperSheet] on the screen. */
data class Paper(
    val title: String,
    val number: String,
    val brand: PaperBrand,
    val facts: List<PaperFact>,
    val client: List<String>,
    val occasion: String = "",
    /** How many calls it is for, and the times on the day. */
    val work: List<PaperFact> = emptyList(),
    val rows: List<PaperRow> = emptyList(),
    val totals: List<PaperFact> = emptyList(),
    val sections: List<PaperSection> = emptyList(),
    val signatures: List<PaperSignature> = emptyList(),
    /** The number of the invoice that a receipt is for. A receipt has no number of its own. */
    val receiptFor: String = "",
) {
    val fileName: String get() = (if (number.isBlank()) listOf(title, receiptFor.ifBlank { client.firstOrNull().orEmpty() }) else listOf(number)).plus(brand.name).filled().joinToString(" ") + ".pdf"
    val subject: String get() = listOf(title, number, if (receiptFor.isBlank()) "" else "for $receiptFor").filled().joinToString(" ") + if (brand.name.isBlank()) "" else " from ${brand.name}"

    /** The number and dates at the top. */
    fun numbered(): List<PaperFact> = (if (number.isBlank()) emptyList() else listOf(PaperFact("Number", number))) + facts
}

/** Whose paper it is and how it looks. The logo is a picture, so it travels separately. */
data class PaperBrand(val name: String, val tagline: String, val details: List<String>, val style: PaperStyle, val colour: Int)

data class PaperFact(val label: String, val value: String, val strong: Boolean = false)
data class PaperRow(val description: String, val quantity: String, val each: String, val amount: String)
data class PaperSection(val heading: String, val text: String)

/** A place to sign. With no [signature] it is left blank, to sign in pen. */
data class PaperSignature(val role: String, val name: String, val signature: Signature, val note: String)

fun HarpyData.paperBrand(): PaperBrand = PaperBrand(
    settings.businessName.trim(), branding.tagline.trim(),
    listOf(abnLine(settings.abn), settings.address, settings.phone, settings.email).filled(),
    branding.style, branding.colour,
)

/** "ABN 51 824 753 556", or nothing without one. */
fun abnLine(abn: String): String = if (abn.isBlank()) "" else "ABN ${spacedAbn(abn)}"

/** An ABN is written as 51 824 753 556, however it was typed. */
fun spacedAbn(abn: String): String {
    val digits = abn.filterNot { it.isWhitespace() }
    return if (digits.length == 11) "${digits.take(2)} ${digits.drop(2).chunked(3).joinToString(" ")}" else abn
}

fun List<String>.filled() = map { it.trim() }.filter { it.isNotEmpty() }
