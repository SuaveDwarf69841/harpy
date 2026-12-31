/*
 * The website works everything out for itself, so this checks that it gets the same as the phone does
 * from the same records. FiguresTest.kt wrote figures.json, and makes each line here in the same way.
 */
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { Data } from '../site/js/data.js';
import { asLongDate, yearLabel } from '../site/js/formats.js';
import { TABLES } from '../site/js/schema.js';
import * as attention from '../site/js/sums/attention.js';
import * as billing from '../site/js/sums/billing.js';
import * as calls from '../site/js/sums/calls.js';
import * as care from '../site/js/sums/care.js';
import * as contracts from '../site/js/sums/contracts.js';
import * as documents from '../site/js/sums/documents.js';
import * as drives from '../site/js/sums/drives.js';
import * as expenses from '../site/js/sums/expenses.js';
import * as followups from '../site/js/sums/followups.js';
import * as gigs from '../site/js/sums/gigs.js';
import * as fees from '../site/js/sums/kept-fees.js';
import * as music from '../site/js/sums/music.js';
import * as planning from '../site/js/sums/planning.js';
import * as prices from '../site/js/sums/prices.js';
import * as settling from '../site/js/sums/settling.js';
import * as tax from '../site/js/sums/tax.js';
import { COUNT_SOURCES, GIG_KINDS, choiceOf, genreChoices, genreList, genreNames, gigKindName, pastBookingTypes, typeChoices } from '../site/js/words.js';
import { forWhat, occasion } from '../site/js/sums/wording.js';

const DAY = 1440, words = value => value ?? '-', ids = list => list.map(item => item.id), yes = value => Boolean(value);
/** As the phone writes a line. A record is named "bookings #0012" here, and is number 12 there. What the screens say has curly apostrophes here, and straight ones there. */
const line = (...parts) => parts.map(p => (Array.isArray(p) ? p.map(x => x ?? 'null').join('; ') : words(p))).join(' | ').replaceAll('’', "'").replace(/(\w+ #|run #)0*(\d+)/g, '$2');

const money = p => p.map(f => `${f.label} ${f.value} ${f.strong}`).join(', ');
const paper = p => [
  p.title, documents.paperSubject(p), documents.paperName(p), [p.brand.name, p.brand.tagline, ...p.brand.details].join(', '), money(documents.numbered(p)), p.client.join(', '), p.occasion + p.work.map(f => ` [${f.label}: ${f.value}]`).join(''),
  p.rows.map(r => `${r.description} ${r.quantity} ${r.each} ${r.amount}`).join(', '), money(p.totals), p.sections.map(s => `${s.heading}: ${s.text}`).join(', '),
  p.signatures.map(s => `${s.role} ${s.name} ${s.note} ${s.strokes.length}`).join(', '),
];
const about = i => [i.kind, i.status, i.incomeType, i.clientId, i.bookingId, i.issueDate, i.dueDate, i.depositCents, i.depositDueDate, yes(i.includesGst), i.notes, i.quoteId];
const form = f => [...about(f.invoice).map(words), ...f.lines.map(l => `${l.kind} ${l.description} ${l.quantity} ${l.cents} ${l.group}`), `${f.asksDeposit} [${f.covers.join(', ')}] ${f.depositPercent} ${billing.formTotal(f)}`];

function yearLines(data, year, today, minute) {
  const t = tax.taxYear(data, year), r = tax.returnLines(t);
  return [
    line(t.incomeCents, t.receivedCents, t.expensesCents, t.equipmentCents, t.equipmentIncomeCents, t.carCents, t.homeCents, t.profitCents, t.gstCollectedCents, t.gstPaidCents, t.hasGst, t.isEmpty, t.withoutReceipt),
    line('income', t.income.map(e => `${e.date} ${e.netCents} ${e.source} ${e.payer} ${e.method}`)), line('sources', t.sources.map(s => `${s.source} ${s.netCents}`)),
    line('categories', t.categories.map(c => `${c.name} ${c.netCents} ${c.count}`)), line('covered', ids(t.coveredExpenses)),
    line('cars', `${t.carRate.cents} ${t.carRate.isOwn} ${t.carRate.confirmed}`, t.cars.map(c => `${c.car} ${c.drivenTenths} ${c.claimCents}`)),
    line('home', [t.home.minutes, t.home.rate.cents, t.home.rate.isOwn, t.home.rate.confirmed, t.home.isClaimed, t.home.claimCents]),
    ...t.depreciation.items.map(i => line(i.item.name, i.openingCents, i.addedCents, i.soldForCents, i.claimCents, i.incomeCents, i.closingCents, i.missing)),
    ...[...r.income, ...r.costs].map(l => line(l.letter, l.name, l.cents, l.parts.map(p => `${p.label} ${p.cents}`))), line('result', r.resultCents),
    ...tax.basQuarters(data, year, today).map(b => line(b.quarter.label, b.quarter.dueDay, b.g1, b.a1, b.b1, b.toPay)),
    ...tax.yearChecks(data, year, today, minute).map(c => line(c.state, c.title, c.detail)),
    ...['RECEIPT', 'SUPPLIER', 'ABN'].map(gap => line(gap, expenses.purchasesWith(data, gap, year).map(i => `${i.date} ${i.isEquipment} ${i.id}`))),
    line('lessons to count', ids(expenses.lessonsToCount(data, year, today, minute))),
  ];
}

function figures(data, today, minute) {
  const { bookings, invoices, clients } = data, now = today * DAY + minute, years = tax.taxYears(data, today), made = {};
  made.invoices = invoices.map(i => {
    const s = billing.summarise(data, i, today);
    return line(i.number, s.totalCents, s.gstCents, s.paidCents, s.owingCents, s.state, s.nextDue && [s.nextDue.cents, s.nextDue.date, s.nextDue.isDeposit], forWhat(data, i), billing.creditOn(data, i), billing.isOverdrawn(data, i));
  });
  made.unpaid = billing.unpaidInvoices(data, today).map(s => line(s.invoice.number, billing.reminderMessage(data, s, today)));
  made.paper = invoices.map(i => line(paper(documents.invoicePaper(data, i)), documents.invoiceMessage(data, i, today)));
  made['invoice email'] = invoices.filter(i => i.kind === 'INVOICE').flatMap(i => [
    '[Event], [invoice number]: [total]. [what to pay]\n\n[what to pay]\n\n[invoice] is attached, [NAME].', '[what to pay] Thank you!\n[what to pay]',
  ].map(invoiceEmail => line(i.number, documents.invoiceMessage(data.with({ settings: { ...data.settings, invoiceEmail } }), i, today))))
    .concat(['Hi [name]', 'Hi [Name], [amount] is due', '[]', '[a [name] b]'].map(wording => line(documents.invoiceEmailProblem(wording))));
  made.receipts = data.payments.map(p => {
    const kept = tax.setAsideFrom(data, p, today);
    return line(p.id, billing.creditLabel(data, p), paper(documents.receiptPaper(data, p)), documents.receiptMessage(data, p), kept && [kept.taxCents, kept.gstCents, kept.totalCents]);
  });
  made.credit = [
    ...clients.map(c => line(c.id, billing.creditsFor(data, c.id).map(x => `${x.from.number} ${x.cents}`))),
    ...invoices.map(i => line(i.number, billing.creditsToUse(data, i).map(x => x.from.number), billing.placesForCredit(data, i).map(to => `${to.number} ${billing.creditToMove(data, i, to)}`))),
  ];
  made.clients = clients.map(c => line(
    c.id, billing.invoicesOf(data, c.id, today).map(i => i.number), billing.owedBy(data, c.id, today), billing.usualIncome(data, c.id),
    ids(billing.quotable(data, c.id, today)), ids(billing.billable(data, c.id, today)), ids(billing.toBillNow(data, c.id, today)),
  ));
  made.months = years.map(y => line(yearLabel(y), billing.receivedByMonth(data, y).map(m => `${m.month}/${m.year} ${m.cents}`)));
  for (const year of years) made[`tax ${yearLabel(year)}`] = yearLines(data, year, today, minute);

  const g = tax.gstTurnover(data, today), a = tax.setAside(data, today);
  made.ahead = [
    line(g && [g.pastCents, g.bookedCents, g.reachedOn, g.highestCents, g.level, g.registerBy, g.startsOn]),
    line([a.incomeTaxCents, a.alreadyPaidCents, a.gstCents, a.nextPercent, a.hasRates, a.stillToPayCents, a.totalCents, a.mayMissSales]), line(tax.basToLodge(data, today)?.quarter.label),
  ];
  made.attention = attention.needsAttention(data, today, minute).map(i => line(i.title, i.detail, yes(i.urgent)));
  made['follow up'] = [
    ...followups.toFollowUp(data, today).map(i => line(i.kind, i.recordId, i.title, i.detail, i.subject, i.message, i.doneUntil)),
    ...planning.toTell(data, today).map(i => line(i.client.id, i.changes.map(c => c.booking.id), i.subject, i.message)),
  ];
  made.lessons = [...billing.lessonsToBill(data, today).map(w => line(w.client.id, ids(w.lessons))), line(billing.lessonsWaiting(data, today).map(w => w.client.id)), line(ids(billing.lessonsWithoutClient(data, today)))];

  made.bookings = bookings.map(b => {
    const block = planning.timeBlock(b);
    return line(
      b.id, data.titleOf(b), [block.leave, block.arrive, block.start, block.end, block.home], planning.playingTimes(b), planning.departure(b, today), occasion(b), billing.lineName(data, b),
      ids(planning.clashesWith(bookings, b)), billing.needsInvoice(data, b), data.invoicesCovering(b.id).map(i => i.number),
    );
  });
  made.days = bookings.map(b => {
    const packed = attention.packingProgress(data, b.id);
    return line(b.id, planning.daySteps(b).map(s => `${s.at} ${s.label} ${s.length}`), ids(planning.runOf(bookings, b)), `${packed.packed} ${packed.total}`, attention.usualItemsMissing(data, b.id), contracts.contractFor(data, b.id)?.id);
  });
  made.messages = bookings.filter(b => b.date >= today).flatMap(b => {
    const { leave } = planning.timeBlock(b), all = [now, leave - 30, leave + 50].flatMap(at => followups.readyMessages(data, b, at));
    return [...new Set(all.map(m => line(b.id, m.label, m.detail, m.subject, m.text)))];
  });
  const choices = typeChoices(data.ownBookingTypes);
  made['types of booking'] = [...choices.map(c => line(c.type, c.words, c.name)), line(bookings.map(b => choiceOf(choices, b).name)), line(pastBookingTypes(data))];
  made.genres = [...genreChoices(data.ownGenres).map(g => line(g)), ...bookings.filter(b => b.genres).map(b => line(b.id, genreList(b), genreNames(b)))];
  made['time off'] = data.timeOff.map(off => line(
    off.id, ids(planning.bookingsIn(data, off, today, minute)), ids(planning.canPutBack(data, off, today, minute)), settling.stillInvoiced(data, off, today).map(s => `${s.booking.id} [${s.invoices.map(i => i.number).join(', ')}]`),
  ));
  made.settling = bookings.map(b => line(b.id, settling.toSettle(data, b, today).map(s => `${s.what} ${s.document?.invoice.number ?? s.contract.id}`)));
  made.moving = bookings.filter(b => b.date >= today && b.status !== 'CANCELLED').map(b => {
    const change = settling.followOn(data, [[b, { ...b, date: b.date + 7, startMinute: 11 * 60 }]], today);
    return line(
      b.id, change.size, settling.describeFollowOn(data, change).join(' '), change.invoices.map(i => `${i.number} ${i.dueDate} ${i.depositDueDate}`), change.contracts.map(c => c.clauses), change.dates.map(f => `[${form(f).join(', ')}]`),
    );
  });
  made['another venue'] = bookings.filter(b => b.returnKmTenths > 0).flatMap(b => [{ ...b, returnKmTenths: b.returnKmTenths * 2 + 5 }, { ...b, returnKmTenths: 0 }, { ...b, date: b.date + 7, returnKmTenths: b.returnKmTenths + 130 }]
    .map(after => settling.followOn(data, [[b, after]], today)).filter(c => c.travel.length)
    .map(c => line(b.id, c.size, settling.describeFollowOn(data, c).join(' '), c.contracts.map(o => o.clauses), c.travel.map(f => `${f.invoice.dueDate} [${form(f).join(', ')}]`))));
  made['put right'] = bookings.filter(b => b.date < today && b.status !== 'CANCELLED').flatMap(b => {
    const change = settling.followOn(data, [[b, { ...b, date: b.date - 1, endMinute: b.endMinute + 15, venue: `${b.venue} Hall`, returnKmTenths: b.returnKmTenths + 20 }]], today);
    return !change.trips.length && !change.hours.length ? [] : [line(b.id, change.size, settling.describeFollowOn(data, change).join(' '), change.trips.map(t => `${t.id} ${t.date} ${t.toPlace} ${t.kmTenths}`), change.hours.map(h => `${h.id} ${h.date} ${h.minutes}`))];
  });
  made['old prices'] = data.students.map(s => line(s.id, billing.taughtAtOldPrice(data, { ...s, lessonCents: 9_900 }, today), billing.taughtAtOldPrice(data, s, today)));

  made['new invoices'] = [
    ...bookings.filter(b => b.clientId !== null).flatMap(b => [true, false].map(quote => line(b.id, form(billing.newInvoiceForm(data, { quote, bookingId: b.id }, today))))),
    ...clients.map(c => line(c.id, form(billing.newInvoiceForm(data, { clientId: c.id, toBill: true }, today)))),
  ];
  made['paid by others'] = [
    ...invoices.flatMap(i => clients.slice(0, 5).map(c => line(i.number, c.id, form(billing.withClient(data, billing.invoiceFormFor(data, i), c.id)), billing.goesToAnother(data, data.bookingsFor(i), c.id, 'invoice')))),
    ...clients.map(c => line(c.id, billing.paysFor(data, c.id), ids(billing.madeOutToOthers(data, c.id)), ids(billing.bookingsToChoose(data, c.id, bookings[0].id)))),
  ];
  made['kept fees'] = [
    ...data.payments.map(p => line(p.id, fees.keptText(data, p), ids(fees.keptFrom(data, p)))),
    ...invoices.map(i => billing.summarise(data, i, today)).filter(s => s.nextDue).map(s => line(s.invoice.number, [1, 2, 3, 5, 9].map(n => fees.missingFrom(s, Math.trunc((s.owingCents * n) / 10))), fees.missingFrom(s, s.nextDue.cents - 1))),
  ];
  made['edited invoices'] = invoices.map(i => { const f = billing.invoiceFormFor(data, i); return line(i.number, form(f), form(billing.withDeposit(data, f, true)), billing.invoiceProblems(f).first); });
  made['sent before Harpy'] = [
    ...bookings.filter(b => b.clientId !== null).slice(0, 12).flatMap(b => [true, false].map(quote => billing.newInvoiceForm(data, { quote, bookingId: b.id }, today))).flatMap(f => [f, billing.withDeposit(data, f, true)])
      .map(f => billing.withIssueDate(data, f, today - 100)).map(f => line(f.invoice.bookingId, f.invoice.dueDate, f.invoice.depositDueDate)),
    ...invoices.slice(0, 12).map(i => {
      const f = billing.editInvoice(billing.newInvoiceForm(data, { clientId: i.clientId }, today), { number: `${i.number.toLowerCase()} ` });
      return line(billing.numberProblem(data, f), billing.numberProblem(data, billing.invoiceFormFor(data, i)), billing.numberProblem(data, billing.editInvoice(f, { number: '' })));
    }),
  ];
  made['copied invoices'] = invoices.map(i => {
    const copy = i.kind === 'QUOTE' ? billing.invoiceFromQuote(data, i, today) : billing.repeatOf(data, i, today);
    return line(i.number, about(copy.invoice), copy.lines.map(l => `${l.description} ${l.quantity} ${l.unitCents}`));
  });
  const starts = f => { const next = calls.nextSet(data, f); return [calls.likelyCall(data, f), calls.likelySoundCheck(data, f), next.start, next.end]; };
  made.calls = [
    ...invoices.map(i => {
      const copy = i.kind === 'QUOTE' ? billing.invoiceFromQuote(data, i, today) : billing.repeatOf(data, i, today);
      return line(i.number, calls.callsText(i), calls.timesInSentence(i), calls.workFacts(copy.invoice).map(([, value]) => value), starts(billing.invoiceFormFor(data, i)));
    }),
    ...bookings.filter(b => b.clientId !== null).map(b => line(b.id, starts(billing.newInvoiceForm(data, { bookingId: b.id }, today)))), ...clients.map(c => line(c.id, starts(billing.newInvoiceForm(data, { clientId: c.id, toBill: true }, today)))),
  ];
  made.numbers = ['QUOTE', 'INVOICE'].map(kind => line(kind, billing.lowestNextNumber(data, kind)));

  const priced = list => list.map(p => `${prices.priceName(p)} ${p.cents}`), agreed = b => `${b.harp} ${b.packageId} ${b.feeCents} ${yes(b.feeProposed)} ${b.paCents}`;
  const forAll = clients.map(c => billing.newInvoiceForm(data, { clientId: c.id, toBill: true }, today));
  made.prices = [
    ...data.packages.map(p => line(p.id, prices.priceText(p))), ...['PEDAL', 'LEVER', 'OTHER', null].map(harp => line(harp, priced(prices.packagePrices(data, harp)))), line(prices.paOf(data)?.id),
    ...bookings.filter(b => b.type !== 'LESSON').map(b => line(
      b.id, prices.whatItTakes(b), prices.agreedCents(b) === null ? null : prices.feeDetail(data, b), [...prices.HARPS, null].map(harp => agreed(prices.withHarp(data, b, harp))),
      [...prices.packagePrices(data, b.harp), null].map(price => agreed(prices.withPrice(data, b, price))), [true, false].map(wanted => agreed(prices.withPa(data, b, wanted))),
    )),
    ...[...forAll, ...invoices.slice(0, 12).map(i => billing.invoiceFormFor(data, i))].map(f => {
      const list = billing.pricesFor(data, f);
      return line(f.invoice.clientId, priced(list), list.map(price => `[${billing.addPrice(f, price).lines.map(l => `${l.description} ${l.quantity} ${l.cents} ${l.group}`).join(', ')}]`));
    }),
  ];
  /** The records once a new form has been sent. */
  const having = f => data.with({
    invoices: [{ ...billing.savedInvoice(f), id: 'invoices #9000', number: 'NEW-1', status: 'SENT' }, ...invoices], invoiceBookings: [...data.invoiceBookings, ...f.covers.map(bookingId => ({ invoiceId: 'invoices #9000', bookingId }))],
    invoiceLines: [...data.invoiceLines, ...billing.savedLines(f).map((l, position) => ({ ...l, id: `invoice_lines #${9000 + position}`, invoiceId: 'invoices #9000', position }))],
  });
  made['another harp'] = [
    ...bookings.filter(b => b.clientId !== null && b.date >= today && planning.isActive(b) && b.type !== 'LESSON').map(b => billing.newInvoiceForm(data, { quote: Number(b.id.split('#')[1]) % 2 === 0, bookingId: b.id }, today)), ...forAll.filter(f => f.covers.length),
  ].flatMap(f => [f, billing.withDeposit(data, f, true)]).flatMap(f => {
    const sent = having(f), b = sent.booking(f.invoice.bookingId ?? f.covers[0]), onOther = prices.withHarp(sent, b, b.harp === 'PEDAL' ? 'LEVER' : 'PEDAL');
    return [onOther, prices.withPa(sent, b, b.paCents === null), { ...prices.withPa(sent, onOther, b.paCents === null), date: b.date + 7, returnKmTenths: b.returnKmTenths + 130 }].map(after => {
      const change = settling.followOn(sent, [[b, after]], today);
      return line(
        b.id, change.size, settling.describeFollowOn(sent, change).join(' '),
        change.forms.map(now => `${now.invoice.dueDate} ${billing.savedInvoice(now).depositCents} [${now.lines.map(l => `${l.description} ${l.quantity} ${l.cents}`).join(', ')}]`), change.contracts.map(c => c.clauses),
      );
    });
  });

  made.contracts = [
    ...data.contracts.map(c => line(c.id, paper(documents.contractPaper(data, c)), contracts.contractMessage(data, c), ids(contracts.bookingsUnder(data, c)), contracts.missesDate(data, c, today), contracts.cancelledDates(data, c, today))),
    ...bookings.filter(b => b.clientId !== null).map(b => { const c = contracts.newContract(data, { bookingId: b.id }, today); return line(b.id, c.kind, c.clauses); }),
  ];

  made.bills = expenses.billsDue(data, today).map(b => line(b.last.id, b.howOften, b.due));
  made.suppliers = expenses.suppliers(data).map(e => line(e.supplier, expenses.usualShare(data, e.supplier), expenses.abnOf(data, e.supplier)));
  made.visits = [
    ...planning.visits(bookings).filter(v => v.length > 1).map(v => line(ids(v), v.map(b => planning.sameDrive(data, b).length))),
    line(planning.drivenKmTenths(bookings), expenses.extraDrives(data, data.trips), expenses.extraDrives(data, bookings.map(b => ({ ...expenses.tripFrom(data, b), kmTenths: 10 }))), ids(expenses.bookingsToDriveTo(data, today))),
  ];
  made.terms = clients.map(c => line(c.id, billing.byTerm(billing.billable(data, c.id, today)).map(t => t.length), billing.alsoLastTime(data, billing.newInvoiceForm(data, { clientId: c.id, toBill: true }, today)).map(l => `${l.description} ${l.cents}`)));
  made.trips = [
    line(expenses.usualStart(data), expenses.knownCars(data)), line(ids(expenses.bookingsWithoutTrip(data, today))), line(expenses.startsLike(data, '')), line(expenses.endsLike(data, '', null)), line(ids(expenses.pastTrips(data, ''))),
    ...bookings.map(b => { const t = expenses.tripFrom(data, b); return line(b.id, t.date, t.purpose, t.fromPlace, t.toPlace, t.kmTenths, t.car, yes(t.returnTrip)); }), ...data.trips.map(t => line(t.id, expenses.legTenths(t))),
  ];
  const start = drives.driveStart(data);
  made.drives = [line(start), ...bookings.map(b => {
    const n = Number(b.id.split('#')[1]), booking = { ...b, address: b.address.trim() ? b.address : `${n} Example Road,\nFremantle WA` };
    const typed = drives.typedAddress({ booking, lookup: { ...drives.NO_LOOKUP, ownMinutes: n % 5 === 0, ownKm: n % 6 === 0 } }), asked = drives.question(typed, start || 'Example Hall', n % 4 === 0);
    const drive = n % 7 ? { seconds: 211 * n, metres: 2_273 * n, traffic: n % 3 > 0, startUnsure: n % 11 === 0, endUnsure: n % 8 === 1 } : null, done = drives.answered(typed, { question: asked, drive });
    return line(b.id, [asked.from, asked.to, asked.arrive], [done.booking.travelMinutes, done.booking.returnKmTenths, drives.differs(done), drives.driveWords(done.lookup)], asked.arrive === null ? null : drives.leavingAt(asked.arrive, 45, now));
  })];
  made.hours = [line(expenses.usualWork(data).work, ['TEACHING', 'PRACTICE', 'ADMIN', 'OTHER'].map(w => `[${expenses.usualMinutes(data, w).join(', ')}]`))];
  made.harps = [
    ...data.harps().map(h => line(h.name, care.jobsFor(data, h.id, today).map(s => `${s.job.title} ${care.statusText(s, today)} ${care.everyText(s.job.everyMonths)}`))), line(care.harpsSummary(data, today)),
    ...data.careEntries.map(e => line(e.id, care.ago(e.date, today))),
  ];
  made['set lists'] = [
    ...bookings.map(b => line(b.id, music.setListSummary(data, b.id), music.setListText(data, b))), line(ids(music.bookingsNeedingMusic(data, today))), line(ids(music.earlierSetLists(data, today))),
    ...data.songs.map(s => line(s.id, ids(music.bookingsWith(data, s.id)))),
  ];
  made.gigs = data.gigs.flatMap(gig => {
    const booking = data.booking(gig.bookingId), jobs = gigs.jobsOnTheDay(data, gig), needs = list => list.map(n => `${n.quantity} ${n.item} ${n.whose.join(' and ')}`), slots = plan => plan.map(j => `${j.task.id} ${j.start} ${j.end}`), ready = gigs.readyMinute(data, gig), plan = gigs.gigDayPlan(data, gig);
    return [
      line(gig.id, gigKindName(gig), gigs.gigProgress(data, gig.id).text, gigs.nextTaskText(data, gig, booking, today), ids(gigs.tasksDue(data, gig, today + 3)), gigs.playersSummary(data, gig.id), gigs.soundSummary(data, gig.id), gigs.demosSummary(data, gig), gigs.countsSummary(data, gig)),
      line(gigs.timeline(data, gig).map(d => `${d.daysBefore} ${d.day} ${gigs.leadText(d.daysBefore)} ${gigs.dueText(d.day, today)} ${ids(d.tasks).join(', ')}`), gigs.fittingIn(data, gig, today).map(t => `${t.id} ${t.daysBefore}`)),
      line(ready, slots(plan), gigs.tooLate(plan, ready).map(j => j.task.id), slots(gigs.planFor(jobs, booking.startMinute - 90))),
      line(jobs.flatMap(job => [-1, 1].map(step => ids(gigs.moved(jobs, job, step) ?? []).join(', ') || 'no'))),
      line(needs(gigs.gearNeeded(data, gig.id)), needs(gigs.gearMissing(data, gig.id)), gigs.techSpecs(data, gig, booking)),
      line(ids(gigs.demosAt(data, gig).ready), gigs.demosAt(data, gig).toMake, gigs.demoMessage(data, data.demos, gig), gigs.demoMessage(data, gigs.demosAt(data, gig).ready, null)),
      ...Object.keys(COUNT_SOURCES).map(source => { const days = gigs.countsFrom(data, gig.id, source); return line(source, days.map(gigs.countInWords), gigs.MEASURES[source].map(m => gigs.change(days, m.column, today))); }),
    ];
  });
  const tasks = list => list.map(t => `${t.title} ${t.daysBefore} ${t.minutes} ${t.atMinute} ${yes(t.alongside)} ${t.state} ${t.part} ${t.position}`);
  made['new gigs'] = [
    ...Object.keys(GIG_KINDS).map(kind => line(tasks(gigs.usualTasks(kind)))), line(gigs.ownGear(data)),
    ...[['FOLK_IN_THE_YARD', ''], ['OTHER', ''], ['OTHER', 'album launch']].map(([kind, own]) => {
      const { gig, booking: b } = gigs.newGig(data, kind, own, today);
      return line(tasks(gigs.startingTasks(data, kind, own)), gig.doorsMinute, gig.tickets, [b.title, b.startMinute, b.endMinute, b.venue, b.address, yes(b.noCharge)]);
    }),
    ...[-3, 0, 1, 5, 7, 8, 30, 83, 84, 200].map(left => line(left, gigs.fitted(gigs.usualTasks('FOLK_IN_THE_YARD'), left).map(t => t.daysBefore))),
  ];
  made.links = [line(['', ' facebook.com/events/1 ', 'HTTPS://humanitix.com', 'humanitix', 'my gig.com', 'https://a@b.com/x', 'instagram.com/p/x?y=1#z', 'http://x.y'].map(link => gigs.webLink(link) ?? 'no'))];
  return made;
}

for (const { name, today, minute, records, figures: phone } of JSON.parse(readFileSync(new URL('./figures.json', import.meta.url), 'utf8'))) {
  test(`the figures for the ${name} come out the same as on the phone`, async t => {
    const tables = Object.fromEntries(Object.keys(TABLES).map(table => [table, new Map()]));
    for (const [table, id, row] of records) tables[table].set(id, { ...TABLES[table].columns, ...row, id });
    const here = figures(Data.from(tables, table => tables[table].values().next().value), today, minute);
    assert.deepEqual(Object.keys(here), Object.keys(phone));
    for (const what of Object.keys(phone)) await t.test(what, () => assert.deepEqual(here[what], phone[what]));
  });
}
