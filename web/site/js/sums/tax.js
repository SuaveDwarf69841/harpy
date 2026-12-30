/*
 * Everything the Tax screen adds up. The same as feature/tax on the phone, down to the cent: the
 * figures are compared in web/test/figures.test.mjs. The ATO sets the rates, so check them every July.
 */
import { MONTHS, asDuration, asKm, asLongDate, asMoney, count, dateOf, dayOf, gstIn, groupBy, inYear, percentOf, plusMonths, sorted, sum, tenthsText, yearEnd, yearLabel, yearOf, yearStart } from '../formats.js';
import { CATEGORIES, INCOME_TYPES, OTHER_INCOME_KINDS, categoryName, equipmentKindName, incomeName, placeIn } from '../words.js';
import { creditLabel, lessonsToBill, lessonsWithoutClient, needsInvoice, summarise, unpaidInvoices } from './billing.js';
import { madeOutTo } from './clients.js';
import { bookingsWithoutTrip, businessCents, deductibleCents, extraDrives, gapRoute, lessonsToCount, purchases, purchasesWith } from './expenses.js';
import { keptFrom } from './kept-fees.js';
import { isActive, playingMinutes } from './planning.js';

/** Cents per kilometre, by the year the financial year ends in. */
const KM_RATES = { 2024: 85, 2025: 88, 2026: 88, 2027: 91 };
/** Cents an hour for working from home under the fixed rate method. */
const HOME_RATES = { 2023: 67, 2024: 67, 2025: 70, 2026: 70 };
/** [confirmed] is false when the ATO rate for that year isn't built in, so the nearest one stands in. */
function rateFor(rates, year) {
  const years = Object.keys(rates).map(Number), known = rates[year];
  return { cents: known ?? rates[year < years[0] ? years[0] : years.at(-1)], isOwn: false, confirmed: known !== undefined };
}
const ownRate = cents => ({ cents, isOwn: true, confirmed: true });
export const atoCarRate = year => rateFor(KM_RATES, year);
export const atoHomeRate = year => rateFor(HOME_RATES, year);
export const detailsFor = (data, year) => data.taxYearDetails.find(d => d.financialYear === year) ?? { financialYear: year, otherIncomeCents: 0, taxPaidCents: 0, locked: 0, homeRateCents: null, claimHomeHours: 1 };
export const carRate = (data, year) => { const own = data.kmRates.find(r => r.financialYear === year); return own ? ownRate(own.cents) : atoCarRate(year); };
export const homeRate = (data, year) => { const own = detailsFor(data, year).homeRateCents; return own === null ? atoHomeRate(year) : ownRate(own); };

/** The cents-per-kilometre method covers at most 5,000 km for each car in a financial year. */
export const CAR_CAP_TENTHS = 50_000;
/** The claim for each car driven that year. Names that differ only in capitals or spaces are one car. */
export function carClaims(data, year) {
  const rate = carRate(data, year).cents, trips = data.trips.filter(t => inYear(t.date, year));
  const cars = [...groupBy(trips, t => t.car.trim().replace(/\s+/g, ' ').toLowerCase()).values()].map(of => {
    const latest = of.reduce((a, b) => (b.date > a.date ? b : a)), drivenTenths = sum(of, t => t.kmTenths), claimedTenths = Math.min(drivenTenths, CAR_CAP_TENTHS);
    return { car: latest.car.trim() || 'Car not named', drivenTenths, claimedTenths, centsPerKm: rate, claimCents: Math.floor((claimedTenths * rate + 5) / 10), overCap: drivenTenths > CAR_CAP_TENTHS };
  });
  return sorted(cars, c => -c.drivenTenths).filter(c => c.drivenTenths > 0);
}
/** "Subaru, 1,234 km at 91c" */
export const describeCar = c => `${c.car}, ${c.overCap ? `${tenthsText(c.claimedTenths)} of ` : ''}${tenthsText(c.drivenTenths)} km at ${c.centsPerKm}c`;

/** What the hours worked at home come to. The rate already covers phone and internet, so while it is claimed those bills can't be. */
export function homeClaim(data, year) {
  const minutes = sum(data.homeHours.filter(h => inYear(h.date, year)), h => h.minutes), rate = homeRate(data, year), isClaimed = Boolean(detailsFor(data, year).claimHomeHours);
  return { minutes, rate, isClaimed, claimCents: isClaimed ? Math.floor((minutes * rate.cents * 2 + 60) / 120) : 0 };
}

/**
 * Everything received and refunded, with the GST inside it. GST is worked out on the running total of
 * an invoice's payments, so a deposit and a balance always add up to the GST printed on the invoice.
 */
export function incomeEntries(data) {
  const entries = data.invoices.flatMap(invoice => {
    let paid = 0;
    return data.paymentsOf(invoice.id).map(payment => {
      const before = paid;
      paid += payment.amountCents;
      const gstCents = invoice.includesGst ? gstIn(paid) - gstIn(before) : 0;
      return {
        date: payment.date, amountCents: payment.amountCents, gstCents, netCents: payment.amountCents - gstCents, source: INCOME_TYPES[invoice.incomeType],
        payer: madeOutTo(data.client(invoice.clientId)), payment, invoice, other: null, method: creditLabel(data, payment) ?? payment.method,
      };
    });
  });
  return [...entries, ...data.otherIncome.map(other => ({
    date: other.date, amountCents: other.amountCents, gstCents: other.gstCents, netCents: other.amountCents - other.gstCents, source: incomeName(other), payer: other.payer, payment: null, invoice: null, other, method: '',
  }))];
}

/** Grouped in the usual order. Each "Other" that the harpist described is a group of its own, and what nobody described comes last. */
function byCategory(expenses) {
  const name = list => categoryName(list[0]);
  return sorted([...groupBy(expenses, e => `${e.category}|${categoryName(e).toLowerCase()}`).values()], l => placeIn(CATEGORIES, l[0].category), l => name(l) === CATEGORIES[l[0].category], l => name(l).toLowerCase());
}

export function taxYear(data, year) {
  const inIt = list => sorted(list.filter(r => inYear(r.date, year)), r => r.date, r => r.id);
  const income = sorted(incomeEntries(data).filter(e => inYear(e.date, year)), e => e.date, e => !e.payment, e => e.payment?.id ?? e.other.id);
  const expenses = inIt(data.expenses), home = homeClaim(data, year);
  const bought = sorted(purchases(data).filter(e => inYear(e.boughtDate, year)), e => e.boughtDate, e => e.id), sold = data.equipment.filter(e => inYear(e.soldDate, year));
  const gear = depreciation(data, year), cars = carClaims(data, year), trips = inIt(data.trips), homeHours = inIt(data.homeHours);
  // Phone and internet bills that the rate for working at home already pays for.
  const covered = expenses.filter(e => home.isClaimed && home.minutes > 0 && e.category === 'PHONE'), counted = expenses.filter(e => !covered.includes(e));
  const incomeFrom = type => sum(income.filter(e => e.invoice?.incomeType === type), e => e.netCents);
  const others = sorted([...groupBy(income.filter(e => e.other), e => `${e.other.kind}|${e.source.toLowerCase()}`).values()],
    l => placeIn(OTHER_INCOME_KINDS, l[0].other.kind), l => !l[0].other.otherKind.trim(), l => l[0].source.toLowerCase());
  const tax = {
    year, income, expenses, bought, sold, depreciation: gear, trips, cars, carRate: carRate(data, year), homeHours, home, coveredExpenses: covered,
    sources: [...Object.keys(INCOME_TYPES).map(type => ({ source: INCOME_TYPES[type], netCents: incomeFrom(type) })), ...others.map(l => ({ source: l[0].source, netCents: sum(l, e => e.netCents) }))],
    categories: byCategory(counted).map(l => ({ category: l[0].category, name: categoryName(l[0]), netCents: sum(l, deductibleCents), count: l.length })),
    incomeCents: sum(income, e => e.netCents), receivedCents: sum(income, e => e.amountCents), expensesCents: sum(counted, deductibleCents),
    equipmentCents: gear.claimCents, equipmentIncomeCents: gear.incomeCents, carCents: sum(cars, c => c.claimCents), homeCents: home.claimCents,
    gstCollectedCents: sum(income, e => e.gstCents) + sum(sold, e => e.soldGstCents), gstPaidCents: sum(expenses, e => e.gstCents) + sum(bought, e => e.gstCents),
    withoutReceipt: [...expenses, ...bought].filter(e => e.receiptFile === null).length,
  };
  tax.profitCents = tax.incomeCents + tax.equipmentIncomeCents - tax.expensesCents - tax.carCents - tax.homeCents - tax.equipmentCents;
  tax.hasGst = tax.gstCollectedCents !== 0 || tax.gstPaidCents !== 0;
  tax.isEmpty = ![income, expenses, bought, sold, trips, homeHours, gear.toFillIn].some(l => l.length) && tax.equipmentCents === 0;
  return tax;
}

/** Years with anything in them, plus the current one, newest first. Gear can have a claim in every year from its first. */
export function taxYears(data, today) {
  const current = yearOf(today), days = [...data.payments, ...data.expenses, ...data.trips, ...data.otherIncome, ...data.homeHours].map(r => r.date);
  const years = new Set([...days, ...purchases(data).map(e => e.boughtDate), ...data.equipment.map(e => e.soldDate).filter(d => d !== null)].map(yearOf).concat(current));
  const starts = data.equipment.map(startYear).filter(y => y !== null && y >= FIRST_YEAR);
  for (let y = Math.min(current, ...starts); y <= current; y++) if (starts.length) years.add(y);
  return [...years].sort((a, b) => b - a);
}

// What can be claimed for harps and other gear. It is an estimate for the accountant to check.
// Small business rules: anything under $20,000 is claimed in full in its first year, and dearer things
// go into one pool, claimed at 15% and then 30% a year until it is under $20,000. Effective life: each
// thing is claimed over the years it is expected to last.

const WRITE_OFF_LIMIT_CENTS = 2_000_000, FIRST_YEAR = 2024, SMALL_PURCHASE_CENTS = 10_000;
/** Value left at the end of a year before Harpy took over the sums. */
const broughtIn = item => item.lastValueCents !== null && item.lastValueYear !== null;
const usedFrom = item => item.businessFrom ?? item.boughtDate;
/** The first year Harpy works out a claim for. Null when there is nothing to claim, such as a borrowed harp. */
function startYear(item) {
  if (broughtIn(item)) return item.lastValueYear + 1;
  if (item.amountCents <= 0 || item.businessPercent <= 0 || usedFrom(item) === null) return null;
  return yearOf(usedFrom(item));
}
/** The business share of the price, less GST claimed back. */
const costCents = item => businessCents(item) - item.gstCents;
const saleCents = item => percentOf(item.soldCents - item.soldGstCents, item.businessPercent);
/** Used at home before the business, by the harpist's own record. */
export const privateFirst = item => !broughtIn(item) && item.boughtDate !== null && item.businessFrom !== null && item.businessFrom > item.boughtDate;
/** The ATO divides by 365 in every year, leap years too. */
const wearOf = (item, base, days, primeCost) => Math.round((((base * days) / 365) * (primeCost ? 1 : 2)) / item.lifeYears);
/** value is left when business use begins. yearBase is what that year's diminishing value is worked out on. */
function startOfUse(item, primeCost) {
  const cost = costCents(item);
  if (!privateFirst(item)) return { value: cost, yearBase: cost };
  let opening = cost;
  for (let year = yearOf(item.boughtDate); year <= startYear(item); year++) {
    const days = Math.min(item.businessFrom - 1, yearEnd(year)) - Math.max(item.boughtDate, yearStart(year)) + 1;
    const left = Math.max(0, opening - wearOf(item, primeCost ? cost : opening, days, primeCost));
    if (year === startYear(item)) return { value: left, yearBase: opening };
    opening = left;
  }
  return { value: opening, yearBase: opening };
}
/** What has to be filled in before an item can be claimed: LIFE, LAST_VALUE or null. */
function missingFor(item, rules) {
  if (startYear(item) === null) return null;
  if (startYear(item) < FIRST_YEAR) return 'LAST_VALUE';
  return (rules !== 'SMALL_BUSINESS' || privateFirst(item)) && (item.lifeYears ?? 0) <= 0 ? 'LIFE' : null;
}
const claimOf = (item, more) => ({ item, openingCents: 0, addedCents: 0, soldForCents: 0, claimCents: 0, incomeCents: 0, closingCents: 0, missing: null, ...more });

/** Every item owned for the business during the year, with its claim, and any sold earlier that still has a part in the pool. */
export function depreciation(data, year) {
  const rules = data.settings.depreciation;
  const claims = rules === 'SMALL_BUSINESS' ? smallBusinessClaims(data, year) : effectiveLifeClaims(data, year, rules === 'PRIME_COST');
  const items = data.equipment.filter(item => {
    const start = startYear(item);
    return start !== null && start <= year && ((item.soldDate ?? Infinity) >= yearStart(year) || (claims.get(item.id)?.openingCents ?? 0) !== 0);
  }).map(item => claims.get(item.id) ?? claimOf(item, { missing: missingFor(item, rules) }));
  return { year, rules, items, claimCents: sum(items, i => i.claimCents), incomeCents: sum(items, i => i.incomeCents), closingCents: sum(items, i => i.closingCents), toFillIn: items.filter(i => i.missing) };
}

/**
 * The pool is kept as a share for each item, so the screen can say what each one is worth. After a
 * sale a share can be above or below zero, because the ATO only takes the sale price off the pool.
 */
function smallBusinessClaims(data, year) {
  const items = data.equipment.filter(e => startYear(e) !== null && missingFor(e, 'SMALL_BUSINESS') === null);
  let pool = new Map(), claims = new Map();
  if (!items.length) return claims;
  for (let now = Math.min(...items.map(startYear)); now <= year; now++) {
    const sales = new Map(items.filter(e => inYear(e.soldDate, now)).map(e => [e.id, saleCents(e)]));
    for (const e of items) if (broughtIn(e) && startYear(e) === now) pool.set(e.id, e.lastValueCents);
    const opening = new Map(pool), fresh = items.filter(e => !broughtIn(e) && startYear(e) === now);
    const small = e => e.amountCents - e.gstCents < WRITE_OFF_LIMIT_CENTS;
    const added = new Map(fresh.filter(e => !small(e)).map(e => [e.id, startOfUse(e, false).value]));
    const before = new Map([...new Set([...opening.keys(), ...added.keys()])].map(id => [id, (opening.get(id) ?? 0) + (added.get(id) ?? 0) - (sales.get(id) ?? 0)]));
    const total = sum([...before.values()]);
    // Under zero, sales took more off the pool than was in it, and the extra is income.
    const claimed = id => (total < 0 ? 0 : total < WRITE_OFF_LIMIT_CENTS ? before.get(id) : percentOf(opening.get(id) ?? 0, 30) + percentOf(added.get(id) ?? 0, 15));
    claims = new Map();
    for (const e of items) {
      const sale = sales.get(e.id) ?? 0;
      if (before.has(e.id)) {
        claims.set(e.id, claimOf(e, {
          openingCents: opening.get(e.id) ?? 0, addedCents: added.get(e.id) ?? 0, soldForCents: sale, claimCents: claimed(e.id),
          incomeCents: total < 0 ? -before.get(e.id) : 0, closingCents: total < 0 ? 0 : before.get(e.id) - claimed(e.id),
        }));
      } else if (fresh.includes(e)) {
        const { value } = startOfUse(e, false);
        claims.set(e.id, claimOf(e, { addedCents: value, soldForCents: sale, claimCents: value, incomeCents: sale }));
      } else if (startYear(e) <= now && (e.soldDate ?? Infinity) >= yearStart(now)) {
        // Already claimed in full in an earlier year.
        claims.set(e.id, claimOf(e, { soldForCents: sale, incomeCents: sale }));
      }
    }
    pool = new Map([...claims].filter(([, c]) => c.closingCents !== 0).map(([id, c]) => [id, c.closingCents]));
  }
  return claims;
}

function effectiveLifeClaims(data, year, primeCost) {
  const claims = data.equipment.filter(e => startYear(e) !== null && startYear(e) <= year && missingFor(e, 'DIMINISHING') === null).map(e => effectiveLifeClaim(e, year, primeCost)).filter(Boolean);
  return new Map(claims.map(c => [c.item.id, c]));
}
function effectiveLifeClaim(item, year, primeCost) {
  const brought = broughtIn(item), start = brought ? { value: 0, yearBase: 0 } : startOfUse(item, primeCost), first = startYear(item);
  let left = brought ? item.lastValueCents : 0;
  const fullCost = costCents(item) > 0 ? costCents(item) : left;
  for (let now = first; now <= year; now++) {
    const opening = left, isFirst = !brought && now === first, added = isFirst ? start.value : 0;
    const from = isFirst ? usedFrom(item) : yearStart(now), end = Math.min(item.soldDate ?? Infinity, yearEnd(now));
    if (end < yearStart(now)) return null;
    const value = opening + added, days = Math.min(366, Math.max(0, end - from + 1));
    let wear = added > 0 && item.amountCents <= SMALL_PURCHASE_CENTS ? value : primeCost ? wearOf(item, fullCost, days, true) : wearOf(item, isFirst ? start.yearBase : value, days, false);
    wear = Math.min(Math.max(0, wear), Math.max(0, value));
    left = value - wear;
    const sold = inYear(item.soldDate, now);
    if (now < year) { if (sold) return null; continue; }
    if (!sold) return claimOf(item, { openingCents: opening, addedCents: added, claimCents: wear, closingCents: left });
    // A sale squares things up: a loss is claimed, a gain is income.
    const sale = saleCents(item), gain = sale - left;
    return claimOf(item, { openingCents: opening, addedCents: added, soldForCents: sale, claimCents: wear + Math.max(0, -gain), incomeCents: Math.max(0, gain) });
  }
  return null;
}

/** The ATO form's year that the letters below come from. */
export const RETURN_FORM_YEAR = 2026;
/** The year's figures under the names that the business part of the tax return uses, so that they can be copied across. */
export function returnLines(tax) {
  const parts = list => list.map(c => ({ label: c.name, cents: c.netCents }));
  const of = test => tax.categories.filter(c => test(c.category)), repair = c => c === 'STRINGS' || c === 'REPAIRS';
  const income = [{
    letter: 'J', name: 'Other business income', note: 'Put anything paid under a voluntary agreement, or with tax taken out, on its own line instead. Your accountant will know.',
    parts: [...tax.sources.filter(s => s.netCents !== 0).map(s => ({ label: s.source, cents: s.netCents })), ...(tax.equipmentIncomeCents ? [{ label: 'Equipment sold', cents: tax.equipmentIncomeCents }] : [])],
  }];
  const costs = [
    { letter: 'F', name: 'Contractor, sub-contractor and commission expenses', parts: parts(of(c => c === 'MUSICIANS')) },
    {
      letter: 'M', name: 'Depreciation expenses', note: 'Under the small business rules, the amounts written off and pooled are repeated at item P10.',
      parts: tax.depreciation.items.filter(i => i.claimCents !== 0).map(i => ({ label: i.item.name.trim() ? i.item.name : equipmentKindName(i.item), cents: i.claimCents })),
    },
    { letter: 'N', name: 'Motor vehicle expenses', note: 'Worked out by cents per kilometre, which is code S. The rate covers fuel, servicing and insurance.', parts: tax.cars.map(c => ({ label: describeCar(c), cents: c.claimCents })) },
    { letter: 'O', name: 'Repairs and maintenance', parts: parts(of(repair)) },
    {
      letter: 'P', name: 'All other expenses',
      parts: [...parts(of(c => !repair(c) && c !== 'MUSICIANS')), ...(tax.homeCents ? [{ label: `Working at home, ${asDuration(tax.home.minutes)} at ${tax.home.rate.cents}c an hour`, cents: tax.homeCents }] : [])],
    },
  ].filter(l => l.parts.length);
  const total = lines => lines.map(l => ({ note: '', ...l, cents: sum(l.parts, p => p.cents) }));
  const lines = { income: total(income), costs: total(costs) };
  return { ...lines, resultCents: sum(lines.income, l => l.cents) - sum(lines.costs, l => l.cents) };
}

// Quarterly activity statements, on a cash basis. Quarter 1 is July to September.

export function quarter(year, number) {
  const firstDay = plusMonths(yearStart(year), 3 * (number - 1)), start = dateOf(firstDay), last = dateOf(plusMonths(firstDay, 2));
  // The 28th of the month after, except that October to December has until 28 February. A weekend moves it to Monday.
  const due = plusMonths(firstDay, number === 2 ? 4 : 3) + 27, { weekday } = dateOf(due);
  return { year, number, firstDay, lastDay: plusMonths(firstDay, 3) - 1, label: `${MONTHS[start.month - 1]} to ${MONTHS[last.month - 1]} ${start.year}`, dueDay: due + (weekday === 6 ? 2 : weekday === 7 ? 1 : 0) };
}
export const quarterOf = day => [1, 2, 3, 4].map(n => quarter(yearOf(day), n)).find(q => day <= q.lastDay);
/** The form takes whole dollars with the cents left off, so what is owed is worked out from those. */
export function bas(data, q) {
  const inIt = day => day !== null && day >= q.firstDay && day <= q.lastDay;
  const received = incomeEntries(data).filter(e => inIt(e.date)), gearSold = data.equipment.filter(e => inIt(e.soldDate));
  const salesCents = sum(received, e => e.amountCents) + sum(gearSold, e => e.soldCents), gstOnSalesCents = sum(received, e => e.gstCents) + sum(gearSold, e => e.soldGstCents);
  const gstOnPurchasesCents = sum(data.expenses.filter(e => inIt(e.date)), e => e.gstCents) + sum(purchases(data).filter(e => inIt(e.boughtDate)), e => e.gstCents);
  const [g1, a1, b1] = [salesCents, gstOnSalesCents, gstOnPurchasesCents].map(c => Math.trunc(c / 100));
  return { quarter: q, salesCents, gstOnSalesCents, gstOnPurchasesCents, g1, a1, b1, toPay: a1 - b1 };
}
/** The quarters of a year that need a statement, newest first and none in the future, from the first quarter with any GST in it. */
export function basQuarters(data, year, today) {
  const registered = Boolean(data.settings.gstRegistered);
  const days = [
    ...incomeEntries(data).filter(e => e.gstCents !== 0).map(e => e.date), ...data.expenses.filter(e => e.gstCents !== 0).map(e => e.date),
    ...purchases(data).filter(e => e.gstCents !== 0).map(e => e.boughtDate), ...data.equipment.filter(e => e.soldGstCents !== 0 && e.soldDate !== null).map(e => e.soldDate),
  ];
  if (!days.length && !registered) return [];
  const first = days.length ? Math.min(...days) : quarterOf(today).firstDay;
  return [4, 3, 2, 1].map(n => quarter(year, n)).filter(q => q.lastDay >= first && q.firstDay <= today).map(q => bas(data, q)).filter(b => registered || b.gstOnSalesCents !== 0 || b.gstOnPurchasesCents !== 0);
}
/** The statement for the quarter that has just ended, until its due date passes. Null when not registered. */
export function basToLodge(data, today) {
  if (!data.settings.gstRegistered) return null;
  const last = quarterOf(quarterOf(today).firstDay - 1);
  return basQuarters(data, last.year, today).find(b => b.quarter.number === last.number && today <= last.dueDay) ?? null;
}

// How close the business is to having to register for GST: this month and the 11 before it, and this
// month and the 11 after it, each before GST.

export const GST_THRESHOLD_CENTS = 7_500_000;
const GST_DAYS_TO_REGISTER = 21, GST_NEAR_CENTS = 6_000_000;
const monthStart = (day, later) => { const { year, month } = dateOf(day); return dayOf(year, month + later, 1); };
/** Null when already registered. bookedCents is only work that is already invoiced or accepted, so the real figure is likely to be higher. */
export function gstTurnover(data, today) {
  if (data.settings.gstRegistered) return null;
  const sales = salesOf(data, today);
  const total = (from, before) => sum(sales.filter(s => s.date >= from && s.date < before), s => s.cents);
  const from = monthStart(today, -11), to = monthStart(today, 1), pastCents = total(from, to), bookedCents = total(monthStart(today, 0), monthStart(today, 12));
  const reachedOn = sales.filter(s => s.date >= from && s.date < to && s.date <= today).find(s => total(monthStart(s.date, -11), s.date + 1) >= GST_THRESHOLD_CENTS)?.date ?? null;
  const highestCents = Math.max(pastCents, bookedCents);
  const level = highestCents >= GST_THRESHOLD_CENTS || reachedOn !== null ? 'REACHED' : highestCents >= GST_NEAR_CENTS ? 'NEAR' : 'CLEAR';
  return { pastCents, bookedCents, reachedOn, highestCents, level, registerBy: reachedOn === null ? null : reachedOn + GST_DAYS_TO_REGISTER, startsOn: startsOn(data, from, today) };
}
const salesOf = (data, today) => sorted([...data.invoices.flatMap(i => salesFrom(data, i, today)), ...data.otherIncome.map(i => ({ date: i.date, cents: i.amountCents - i.gstCents }))], s => s.date);
/** A gap this long at the start can just be a month without work. */
const SLOW_MONTH_DAYS = 31;
/**
 * The day of the first sale, when it is more than a month after [from]. Someone who had a business before
 * they had Harpy has more to add, or the totals since [from] are too low. Null before there are any.
 */
export function startsOn(data, from, today) {
  const [first] = salesOf(data, today);
  return first && first.date > from + SLOW_MONTH_DAYS ? first.date : null;
}
export const firstSaleText = day => `The first sale in Harpy is on ${asLongDate(day)}.`;
/** An invoice or quote for several bookings counts as an equal part on each of their days. */
function salesFrom(data, invoice, today) {
  const sale = saleFrom(data, invoice, today);
  if (!sale) return [];
  const days = invoice.status === 'SENT' || invoice.status === 'ACCEPTED' ? data.bookingsOn(invoice.id).filter(isActive).map(b => b.date) : [], n = days.length;
  return n ? days.map((date, i) => ({ date, cents: Math.trunc((sale.cents * (i + 1)) / n) - Math.trunc((sale.cents * i) / n) })) : [sale];
}
/** Turnover counts a sale when the work is done, not when it is paid for, so this uses the booking's date where there is one. */
function saleFrom(data, invoice, today) {
  const { totalCents, gstCents, paidCents } = summarise(data, invoice, today), sent = i => i.kind === 'INVOICE' && i.status === 'SENT';
  if (sent(invoice)) { const booking = data.booking(invoice.bookingId); return { date: booking && isActive(booking) ? booking.date : invoice.issueDate, cents: totalCents - gstCents }; }
  // Money kept from a cancelled job, such as a deposit.
  if (invoice.kind === 'INVOICE' && invoice.status === 'VOID' && paidCents > 0) return { date: invoice.issueDate, cents: paidCents - (invoice.includesGst ? gstIn(paidCents) : 0) };
  // An accepted quote is work to come until an invoice made from it, or for the same booking, takes its place.
  const ahead = data.bookingsFor(invoice).filter(isActive);
  if (invoice.kind === 'QUOTE' && invoice.status === 'ACCEPTED' && ahead.length && !data.invoices.some(i => sent(i) && i.quoteId === invoice.id) &&
    ahead.some(b => !data.invoicesCovering(b.id).some(sent))) return { date: ahead[0].date, cents: totalCents - gstCents };
  return null;
}

// An estimate of a sole trader's income tax, for putting money aside: an Australian resident for the
// whole year, with the Medicare levy and the low income and small business offsets.

const brackets = lowest => [[18_200, lowest], [45_000, 30], [135_000, 37], [190_000, 45]];
const RESIDENT_RATES = { 2025: brackets(16), 2026: brackets(16), 2027: brackets(15) };
const MEDICARE_FREE_CENTS = 2_801_100;
export function yearlyTax(year, otherCents, profitCents) {
  const taxable = Math.max(0, otherCents) + Math.max(0, profitCents);
  if (!taxable) return 0;
  const years = Object.keys(RESIDENT_RATES).map(Number), rates = RESIDENT_RATES[year] ?? RESIDENT_RATES[year < years[0] ? years[0] : years.at(-1)];
  const basic = sum(rates.map(([above, percent], i) => Math.trunc((Math.max(0, Math.min(taxable, (rates[i + 1]?.[0] ?? Infinity) * 100) - above * 100) * percent) / 100)));
  // The offset is on the business's share of the tax.
  const smallBusiness = Math.min(100_000, Math.trunc((basic * (Math.max(0, profitCents) / taxable) * 16) / 100));
  const lowIncome = taxable <= 3_750_000 ? 70_000 : taxable <= 4_500_000 ? 70_000 - Math.trunc(((taxable - 3_750_000) * 5) / 100) : Math.max(0, 32_500 - Math.trunc(((taxable - 4_500_000) * 15) / 1000));
  const medicare = Math.min(Math.trunc((taxable * 2) / 100), Math.trunc((Math.max(0, taxable - MEDICARE_FREE_CENTS) * 10) / 100));
  return Math.max(0, basic - lowIncome - smallBusiness) + medicare;
}
/** Tax on business profit, over and above the tax on other income. */
const taxOnProfit = (data, year, cents) => { const other = detailsFor(data, year).otherIncomeCents; return yearlyTax(year, other, cents) - yearlyTax(year, other, 0); };
const SAMPLE_CENTS = 100_000;
/** How much of the money coming in to keep for the ATO, on what the business has made so far this year. */
export function setAside(data, today) {
  const year = yearOf(today), profit = Math.max(0, taxYear(data, year).profitCents), incomeTaxCents = taxOnProfit(data, year, profit), alreadyPaidCents = detailsFor(data, year).taxPaidCents;
  const gstCents = sum([basToLodge(data, today), data.settings.gstRegistered ? bas(data, quarterOf(today)) : null].filter(Boolean), b => b.toPay * 100);
  const stillToPayCents = Math.max(0, incomeTaxCents - alreadyPaidCents);
  return {
    year, incomeTaxCents, alreadyPaidCents, gstCents, stillToPayCents, totalCents: stillToPayCents + Math.max(0, gstCents), hasRates: RESIDENT_RATES[year] !== undefined, mayMissSales: startsOn(data, yearStart(year), today) !== null,
    nextPercent: Math.ceil(((taxOnProfit(data, year, profit + SAMPLE_CENTS) - incomeTaxCents) * 100) / SAMPLE_CENTS - 0.01),
  };
}
/** Tax and GST in one payment, for a note beside it. Nothing for a refund, moved credit, or money from another year. */
export function setAsideFrom(data, payment, today) {
  const year = yearOf(today);
  if (payment.amountCents <= 0 || payment.creditInvoiceId !== null || !inYear(payment.date, year)) return null;
  const entry = incomeEntries(data).find(e => e.payment?.id === payment.id);
  if (!entry) return null;
  // Whatever an agency or a card reader kept of it is an expense already.
  const kept = keptFrom(data, payment), cents = entry.netCents - sum(kept, e => e.amountCents - e.gstCents), gstCents = entry.gstCents - sum(kept, e => e.gstCents);
  const profit = Math.max(0, taxYear(data, year).profitCents), taxCents = taxOnProfit(data, year, profit) - taxOnProfit(data, year, Math.max(0, profit - cents));
  return { taxCents, gstCents, totalCents: taxCents + gstCents };
}

// A finished year can be locked, so that its figures still match the tax return years later.

export const isLocked = (data, year) => data.taxYearDetails.some(d => d.locked && d.financialYear === year);
export const isLockedDay = (data, day) => isLocked(data, yearOf(day));
/** Everything that the tax return and its proof depend on, and nothing else: a client may still change their name. */
export function figures(data, year) {
  const tax = taxYear(data, year), pick = (row, ...columns) => columns.map(c => row[c]), without = ({ bookingId, ...row }) => Object.entries(row).sort();
  return JSON.stringify([
    Object.entries(detailsFor(data, year)).sort(),
    tax.income.map(e => [e.payment?.id, e.other?.id, e.date, e.amountCents, e.gstCents, e.source]),
    tax.expenses.map(e => Object.entries(e).sort()),
    tax.bought.map(e => pick(e, 'id', 'supplier', 'supplierAbn', 'boughtDate', 'amountCents', 'gstCents', 'businessPercent', 'receiptFile')),
    tax.sold.map(e => pick(e, 'id', 'soldDate', 'soldCents', 'soldGstCents')),
    tax.depreciation.items.map(i => [i.item.id, i.openingCents, i.claimCents, i.incomeCents, i.closingCents]),
    tax.trips.map(without), tax.cars, tax.carRate, tax.homeHours.map(without), tax.home,
  ]);
}
/** A change was refused because it would alter a locked year. */
export class YearLocked extends Error {
  constructor(year) { super(`${yearLabel(year)} is locked`); this.year = year; }
}
/** Throws if going from one set of records to the other would change the figures of a year that is locked in both. */
export function keepLockedYears(before, after) {
  for (const { financialYear: year } of before.taxYearDetails) if (isLocked(before, year) && isLocked(after, year) && figures(before, year) !== figures(after, year)) throw new YearLocked(year);
}
/** What to store to lock a year. A rate that Harpy only guessed is kept with it, or an update that knows the real one would change the figures. */
export function lockYear(data, year) {
  const car = carRate(data, year), home = homeRate(data, year), details = detailsFor(data, year);
  return { kmRate: car.confirmed ? null : { financialYear: year, cents: car.cents }, details: { ...details, locked: 1, homeRateCents: home.confirmed ? details.homeRateCents : home.cents } };
}

/** Everything worth tidying up before a year goes to the accountant. Each is {state: DONE, TO_DO or NOTE, title, detail, route}. */
export function yearChecks(data, year, today, minute) {
  const tax = taxYear(data, year), checks = [], add = (state, title, detail, route) => checks.push({ state, title, detail, route });
  const start = startsOn(data, yearStart(year), today);
  if (start !== null && start <= yearEnd(year)) add('NOTE', 'Part of the year may be missing', `${firstSaleText(start)} If you earned anything from 1 July until then, add it here. One total for each month is enough.`, `other-income?year=${year}`);
  const played = sorted(data.bookings.filter(b => inYear(b.date, year) && b.date < today && (b.status === 'CONFIRMED' || b.status === 'COMPLETED') && needsInvoice(data, b)), b => b.date);
  if (played.length === 1) add('TO_DO', '1 job has no invoice', data.titleOf(played[0]), `booking/${played[0].id}`);
  else if (played.length) add('TO_DO', `${played.length} jobs have no invoice`, played.slice(0, 3).map(b => data.titleOf(b)).join('; ') + (played.length > 3 ? ' and more' : ''), `booking/${played[0].id}`);
  else if (data.invoices.some(i => inYear(i.issueDate, year))) add('DONE', 'Every job has an invoice', 'That’s everything you’ve played. Lessons are counted apart.', 'money');
  const lessons = [...lessonsToBill(data, today).flatMap(w => w.lessons), ...lessonsWithoutClient(data, today)].filter(b => inYear(b.date, year)).length;
  if (lessons) add('TO_DO', count(lessons, 'lesson has no invoice', 'lessons have no invoice'), 'From the last 6 months. Send one, or say that they don’t need it.', 'lessons-to-bill');
  const unpaid = unpaidInvoices(data, today).filter(s => inYear(s.invoice.issueDate, year));
  if (unpaid.length) add('NOTE', count(unpaid.length, 'invoice isn’t paid yet', 'invoices aren’t paid yet'), `${asMoney(sum(unpaid, s => s.owingCents))} altogether. It counts in the year you’re paid.`, 'money');

  const list = route => `${route}?year=${year}`, bought = tax.expenses.length + tax.bought.length;
  if (!bought) add('NOTE', 'Nothing bought', 'Add strings, repairs, insurance and anything else you paid for.', list('expenses'));
  else {
    const gaps = {
      RECEIPT: [['purchase has no receipt photo', 'purchases have no receipt photo'], 'The ATO wants proof of each one for 5 years.'],
      SUPPLIER: [['purchase doesn’t say who sold it', 'purchases don’t say who sold it'], 'A record needs the supplier’s name.'],
      ABN: [['purchase needs the supplier’s ABN', 'purchases need the supplier’s ABN'], 'You’ve claimed GST on more than $82.50, which needs a tax invoice.'],
    };
    let missing = 0;
    for (const [gap, [[one, many], detail]] of Object.entries(gaps)) {
      const items = purchasesWith(data, gap, year);
      if (items.length) { missing++; add('TO_DO', count(items.length, one, many), detail, gapRoute(items[0], gap)); }
    }
    if (!missing) add('DONE', 'Every purchase has its receipt', count(bought, 'purchase', 'purchases'), list('expenses'));
    const [unfinished] = tax.depreciation.toFillIn, n = tax.depreciation.toFillIn.length;
    if (n) add('TO_DO', count(n, 'harp or other item needs more detail', 'harps and other items need more detail'), `${unfinished.item.name.trim() || equipmentKindName(unfinished.item)} can’t be claimed until it’s filled in.`, `equipment/${unfinished.item.id}/edit`);
  }

  const noTrip = bookingsWithoutTrip(data, today).filter(b => inYear(b.date, year));
  if (noTrip.length) add('TO_DO', count(noTrip.length, 'booking has no trip', 'bookings have no trip'), 'Log the drive, or say you didn’t drive there.', list('trips'));
  else if (tax.trips.length) add('DONE', 'Trips are logged', asKm(sum(tax.trips, t => t.kmTenths)), list('trips'));
  else add('NOTE', 'No trips', 'If you drove to anything, each trip adds to what you can claim.', list('trips'));
  const twice = extraDrives(data, tax.trips);
  if (twice) add('NOTE', count(twice, 'drive may be counted twice', 'drives may be counted twice'), 'More than one is logged for the same visit, such as two lessons in a row at one place. Delete any you didn’t make.', list('trips'));
  if (tax.cars.length && !tax.carRate.confirmed) add('TO_DO', 'Check the ATO’s car rate', `Harpy doesn’t have the ${yearLabel(year)} rate yet. You can type it in on the Tax page.`, 'tax');

  const uncounted = tax.home.isClaimed ? lessonsToCount(data, year, today, minute) : [];
  if (uncounted.length) add('TO_DO', count(uncounted.length, 'lesson at home isn’t counted', 'lessons at home aren’t counted'), `${asDuration(sum(uncounted, playingMinutes))} of teaching you may be able to claim for.`, list('home-hours'));
  else if (tax.home.minutes > 0) add('DONE', 'Hours at home are written down', asDuration(tax.home.minutes), list('home-hours'));
  else add('NOTE', 'No hours at home', 'If you teach, practise or do paperwork at home, you can claim a rate for each hour.', list('home-hours'));
  if (tax.homeCents !== 0 && !tax.home.rate.confirmed) add('TO_DO', 'Check the ATO’s rate for working at home', `Harpy doesn’t have the ${yearLabel(year)} rate yet. You can type it in on the Tax page.`, 'tax');

  if (tax.profitCents > 250_000) add('NOTE', 'Ask about income averaging', 'Performers can pay less tax on a good year that follows quieter ones. The return has to show your “taxable professional income” under Other income, or it isn’t worked out. Ask if your teaching counts.', 'tax');
  else if (tax.profitCents < 0) add('NOTE', 'This year made a loss', 'A performer can take it off their other income, if that comes to less than $40,000. If it’s more, ask your accountant, because the loss may have to wait for a later year.', 'tax');
  return checks;
}
