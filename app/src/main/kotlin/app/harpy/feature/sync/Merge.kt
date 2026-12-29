package app.harpy.feature.sync

import app.harpy.feature.invoices.firstLine
import app.harpy.feature.invoices.keptAs
import app.harpy.feature.invoices.keptNotes
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/*
 * Puts together what changed here and what changed on another device. It is worked out from three
 * copies of each record: how it was when they last agreed (base), how it is here (local), and how
 * it is there (incoming). web/site/js/merge.js does the same in the browser, and both are tested
 * with web/test/merge-cases.json.
 *
 * - Each box of a form is merged by itself. If both changed the same one, this device's stays,
 *   because it is the later to sync.
 * - A record that was changed on one device and deleted on the other stays.
 * - The lines of an invoice are one thing. If both devices changed them, this device's stay, because
 *   half of each would add up to a total that nobody chose.
 * - What a record points at follows the same rules as in the database.
 */

/** Records that only make sense together, and the column that says which belong together. */
private val SETS = mapOf("invoice_lines" to "invoiceId", "invoice_bookings" to "invoiceId")

private val HIGHEST_WINS = setOf("nextQuoteNumber", "nextInvoiceNumber")

/**
 * [target] is what this device should now hold. [unplaced] are records that belong to something
 * nobody has, which are left alone.
 */
internal class Merged(val target: MutableMap<String, Record>, val unplaced: Set<String>)

internal class Merge(private val shape: Shape, private val untouched: Map<String, Map<String, JsonPrimitive>> = STARTS) {
    /** A column that one device doesn't have yet reads as what it starts with. */
    private fun read(record: Record, column: String): JsonPrimitive =
        record.r[column]?.takeIf { it !is JsonNull } ?: shape.start(record.t, column) ?: JsonNull

    fun same(a: Record, b: Record): Boolean = a.t == b.t && (a.r.keys + b.r.keys).all { read(a, it) == read(b, it) }

    private fun highest(a: JsonPrimitive, b: JsonPrimitive) = if ((a.longOrNull ?: 0) >= (b.longOrNull ?: 0)) a else b

    private fun together(base: Record, local: Record, remote: Record) = Record(
        remote.t,
        (remote.r.keys + local.r.keys + base.r.keys).associateWith { column ->
            val (b, l, o) = listOf(read(base, column), read(local, column), read(remote, column))
            if (l == b) o else if (o == b) l else if (column in HIGHEST_WINS) highest(l, o) else l
        },
    )

    /** Both devices made the same one by themselves, such as the settings. Anything filled in stays, and the other device's comes first. */
    private fun firstMeeting(local: Record, remote: Record) = Record(
        remote.t,
        (remote.r.keys + local.r.keys).associateWith { column ->
            val (l, o) = read(local, column) to read(remote, column)
            val start = untouched[remote.t]?.get(column) ?: shape.start(remote.t, column) ?: JsonNull
            if (column in HIGHEST_WINS) highest(l, o) else if (o == start) l else o
        },
    )

    /** Which set a record is part of: "invoice_lines|" and the id of the invoice. */
    private fun setOf(record: Record): String? = SETS[record.t]?.let { "${record.t}|${record[it]}" }

    /** The sets that this device has changed. */
    private fun changedSets(base: Map<String, Record>, local: Map<String, Record>): Set<String> = buildSet {
        for ((id, l) in local) if (l.t in SETS && base[id]?.let { same(l, it) } != true) setOf(l)?.let(::add)
        for ((id, b) in base) if (b.t in SETS && id !in local && b[SETS.getValue(b.t)] in local) setOf(b)?.let(::add)
    }

    private fun linksOf(record: Record): Map<String, Link> = shape.tables[record.t]?.links.orEmpty()

    /** All three go by a record's id. A null in [incoming] was deleted on the other device. */
    fun merge(base: Map<String, Record>, local: Map<String, Record>, incoming: Map<String, Record?>): Merged {
        val target = LinkedHashMap(local)
        val kept = mutableSetOf<String>()
        val restored = mutableSetOf<String>()
        val unplaced = mutableSetOf<String>()
        val ours = changedSets(base, local)
        for ((id, remote) in incoming) {
            val b = base[id]
            val l = local[id]
            val known = remote ?: l ?: b
            if (known != null && setOf(known) in ours && known[SETS.getValue(known.t)] in local) continue
            if (remote == null) {
                if (l == null) continue
                if (b == null || !same(l, b) || SETS.keys.any { "$it|$id" in ours }) kept += id else target -= id
            } else if (l == null) {
                // Deleted here. It only comes back if it has changed there since.
                if (b != null && same(remote, b)) continue
                target[id] = remote
                if (b != null) restored += id
            } else {
                target[id] = if (b != null) together(b, l, remote) else firstMeeting(l, remote)
            }
        }
        keepWhatBelongs(base, local, incoming, target, kept, restored)
        do {
            var more = false
            for ((id, record) in target.toList()) for ((column, link) in linksOf(record)) {
                val to = record[column]
                if (to == null || to in target) continue
                more = true
                val inKey = shape.tables.getValue(record.t).key?.contains(column) == true
                if (link.gone == "RESTRICT") {
                    val parent = local[to] ?: base[to]
                    if (parent != null) {
                        // An invoice that something was paid towards comes back with its lines.
                        target[to] = parent
                        (if (to in local) kept else restored) += to
                        keepWhatBelongs(base, local, incoming, target, kept, restored)
                        continue
                    }
                    unplaced += id
                    target -= id
                } else if (link.gone == "CASCADE" || inKey) target -= id
                else target[id] = record.copy(r = record.r + (column to JsonNull))
                break
            }
        } while (more)
        numberApart(target, base.keys + incoming.keys)
        return Merged(target, unplaced)
    }

    /** Whatever went along with a record that stays after all, such as the set list of a booking, stays too. */
    private fun keepWhatBelongs(
        base: Map<String, Record>, local: Map<String, Record>, incoming: Map<String, Record?>, target: MutableMap<String, Record>, kept: MutableSet<String>, restored: MutableSet<String>,
    ) {
        fun belongs(record: Record, to: Set<String>) = linksOf(record).any { (column, link) -> link.gone == "CASCADE" && record[column] in to }
        var more = kept.isNotEmpty() || restored.isNotEmpty()
        while (more) {
            more = false
            for ((id, remote) in incoming) {
                val l = local[id] ?: continue
                if (remote == null && id !in target && belongs(l, kept)) { target[id] = l; kept += id; more = true }
            }
            if (restored.isNotEmpty()) for ((id, b) in base) {
                if (id !in target && !(id in incoming && incoming[id] == null) && belongs(b, restored)) { target[id] = b; restored += id; more = true }
            }
        }
    }

    /**
     * Two devices without a signal can give two invoices the same number. The one that the server
     * hasn't seen takes another. A draft gets the next free number. One that has gone to a client, or
     * has a number from before Harpy, keeps the number that they know, with a letter after it.
     */
    private fun numberApart(target: MutableMap<String, Record>, known: Set<String>) {
        val invoices = target.filterValues { it.t == "invoices" }.toList().sortedWith(compareBy({ it.first !in known }, { it.first }))
        val used = invoices.map { it.second["number"].orEmpty() }.toSet()
        val taken = mutableSetOf<String>()
        for ((id, record) in invoices) {
            val number = record["number"].orEmpty()
            if (taken.add(number)) continue
            val ours = Regex("(INV-|Q-)(\\d{1,8})[A-Z]*").matchEntire(number)
            val fresh = if (record["status"] == "DRAFT" && ours != null) {
                val (prefix, digits) = ours.destructured
                val next = generateSequence(digits.toLong() + 1) { it + 1 }.first { n -> (prefix + "$n".padStart(4, '0')).let { it !in used && it !in taken } }
                val column = if (prefix == "Q-") "nextQuoteNumber" else "nextInvoiceNumber"
                for ((key, settings) in target.toList()) if (settings.t == "settings" && (settings.r[column]?.longOrNull ?: 0) <= next) {
                    target[key] = settings.copy(r = settings.r + (column to JsonPrimitive(next + 1)))
                }
                prefix + "$next".padStart(4, '0')
            } else {
                generateSequence('B') { it + 1 }.map { number + it }.first { it !in taken }
            }
            taken += fresh
            target[id] = record.copy(r = record.r + ("number" to JsonPrimitive(fresh)))
            // What was kept from its payments names it, and the other invoice can have some of its own.
            for (payment in target.values.filter { it.t == "payments" && it["invoiceId"] == id }) {
                val cents = payment.r["amountCents"]?.longOrNull ?: continue
                val notes = keptNotes(cents, number)
                for ((key, kept) in target.toList()) if (kept.t == "expenses" && key !in known && kept["date"] == payment["date"] && kept["notes"].orEmpty().firstLine() in notes) {
                    target[key] = kept.copy(r = kept.r + ("notes" to JsonPrimitive(kept["notes"].orEmpty().keptAs(cents, fresh))))
                }
            }
        }
    }
}
