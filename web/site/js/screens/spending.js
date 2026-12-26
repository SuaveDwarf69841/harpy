/* Expenses, and the harps and other gear in the equipment register. */
import { Button, Chips, Choice, DateField, Empty, Fact, Field, MoneyField, NumberIn, OtherField, Panel, QuickActions, Quiet, Row, Rows, Screen, SectionTitle, Suggestions, Switch, DeleteButton, at, cx, html, useDraft, useHarpy, useState } from '../ui.js';
import { asMoney, asShortDate, distinct, distinctBy, groupBy, gstIn, inYear, monthLabel, percentOf, sorted, sum, yearLabel, yearOf } from '../formats.js';
import { CATEGORIES, EQUIPMENT_KINDS, categoryName, equipmentKindName, isValidAbn, ownWords, pastCategories, pastEquipmentKinds, placeIn } from '../words.js';
import { GST_ON, HINTS, abnOf, billsDue, businessCents, claimableGst, deductibleCents, gapRoute, gapsAfter, gstDraft, needsAbn, pastSuppliers, tooMuchGst, usualShare, yearsWith } from '../sums/expenses.js';
import { Missing } from './missing.js';
import { PickFile, ShowFile, isPdf, shrink, tooBig } from './files.js';
import { DELETED_NOTE } from './parts.js';

/** The financial year that a list shows, starting with the one in its address. A choice goes into the address, so that it's still there after opening something and coming back. */
export function useYear(route, first) {
  const { today, settle } = useHarpy(), [year, setYear] = useState(Number(first) || yearOf(today));
  return [year, y => { setYear(y); settle(at(route, { year: y })); }];
}
export const YearField = ({ year, years, onChange }) => html`<${Choice} label="Financial year" value=${year} choices=${sorted(distinct([...years, year]), y => -y).map(y => [y, yearLabel(y)])} onChange=${onChange} />`;
export const KEEP_RECORDS = 'The ATO asks you to keep records for 5 years, so only delete a mistake.';

export function Expenses({ year: first }) {
  const { data, today, go } = useHarpy(), [year, setYear] = useYear('expenses', first), [category, setCategory] = useState(null), [missingOnly, setMissing] = useState(false);
  const all = data.expenses.filter(e => inYear(e.date, year)), gear = data.equipment.filter(e => inYear(e.boughtDate, year)), missing = all.filter(e => e.receiptFile === null).length, bills = yearOf(today) === year ? billsDue(data, today) : [];
  const shown = all.filter(e => (!category || categoryName(e).toLowerCase() === category.toLowerCase()) && (!missingOnly || e.receiptFile === null)), kinds = distinctBy([...sorted(all, e => placeIn(CATEGORIES, e.category)).map(categoryName), ...(category ? [category] : [])], k => k.toLowerCase());
  const gst = sum(all, e => e.gstCents) + sum(gear, e => e.gstCents);
  return html`<${Screen} title="Expenses" back="money" add=${{ label: 'Add expense', run: () => go('expense/new') }}>
    <${YearField} year=${year} years=${yearsWith([...data.expenses.map(e => e.date), ...data.equipment.map(e => e.boughtDate).filter(d => d !== null)], today)} onChange=${y => { setYear(y); setCategory(null); setMissing(false); }} />
    <${QuickActions} actions=${[{ label: 'Trip log', icon: 'car', href: `#/${at('trips', { year })}` }, { label: 'Equipment', icon: 'item', href: '#/equipment' }]} />
    ${(all.length > 0 || gear.length > 0) && html`<${Panel}><${Fact} strong label="Business expenses" value=${asMoney(sum(all, deductibleCents))} />
      ${gear.length > 0 && html`<${Fact} label="Equipment bought" value=${asMoney(sum(gear, e => businessCents(e) - e.gstCents))} />`}${gst > 0 && html`<${Fact} label="GST to claim back" value=${asMoney(gst)} />`}
      ${[...all, ...gear].some(e => e.businessPercent < 100) && html`<${Quiet}>Counts only the business share of each one.<//>`}<//>`}
    ${bills.length > 0 && html`<${SectionTitle}>Due again<//><${Rows}>${bills.map(b => html`<${Row} key=${b.last.id} title=${b.last.supplier} detail=${`${b.howOften}, last on ${asShortDate(b.last.date, today)}`} trailing="Add" under=${asMoney(b.last.amountCents)} href=${`#/expense/new?like=${b.last.id}&date=${b.due}`} />`)}<//>`}
    ${!all.length ? html`<${Empty} title=${`No expenses in ${yearLabel(year)}`}>Add strings, repairs, insurance and anything else you buy for the business, with a photo of each receipt.<//>` : html`
      ${(kinds.length > 1 || missing > 0 || missingOnly) && html`<div class="chips">${(missing > 0 || missingOnly) && html`<button type="button" class=${cx('chip', missingOnly && 'on')} aria-pressed=${missingOnly} onClick=${() => setMissing(!missingOnly)}>No receipt (${missing})</button>`}
        ${kinds.map(k => { const on = k.toLowerCase() === category?.toLowerCase(); return html`<button type="button" key=${k} class=${cx('chip', on && 'on')} aria-pressed=${on} onClick=${() => setCategory(on ? null : k)}>${k}</button>`; })}</div>`}
      ${!shown.length && html`<${Quiet}>No expense matches both of the filters you chose.<//>`}
      ${[...groupBy(shown, e => monthLabel(e.date))].map(([month, list]) => html`<${SectionTitle} action=${html`<b>${asMoney(sum(list, e => e.amountCents))}</b>`}>${month}<//><${Rows}>${list.map(e => html`<${ExpenseRow} key=${e.id} expense=${e} />`)}<//>`)}`}<//>`;
}
export function ExpenseRow({ expense: e }) {
  const { today } = useHarpy();
  return html`<${Row} title=${e.supplier.trim() || categoryName(e)} detail=${[asShortDate(e.date, today), e.supplier.trim() && categoryName(e), e.businessPercent < 100 && `${e.businessPercent}% business`].filter(Boolean).join(', ')}
    trailing=${asMoney(e.amountCents)} under=${e.receiptFile === null && 'No receipt'} tone="warning" href=${`#/expense/${e.id}/edit`} />`;
}
const titleOf = e => `${e.supplier.trim() || categoryName(e)}, ${asMoney(e.amountCents)}`;

// What the two forms have in common

/** The receipt, kept as a picture small enough to send around, or as the PDF that it came as. */
function ReceiptField({ name, onChange, wanted }) {
  const { sync } = useHarpy(), [busy, setBusy] = useState(false), [problem, setProblem] = useState('');
  const add = async file => {
    setProblem(tooBig(file));
    if (tooBig(file)) return;
    setBusy(true);
    const pdf = isPdf(file), kept = pdf ? new Blob([await file.arrayBuffer()], { type: 'application/pdf' }) : await shrink(file, 2000, 'image/jpeg', 0.8);
    if (kept) onChange(await sync.addFile('receipts', 'receipt', pdf ? 'pdf' : 'jpg', kept)); else setProblem('That receipt couldn’t be opened. Try a JPEG, a PNG or a PDF.');
    setBusy(false);
  };
  return html`<${SectionTitle}>Receipt<//>${name && html`<${ShowFile} path=${`receipts/${name}`} label="Receipt" />`}
    <${PickFile} label=${name ? 'Choose another' : 'Add the receipt'} hint=${name ? '' : 'A photo or a PDF. You can also drop it here.'} accept="image/*,application/pdf" busy=${busy} onFile=${add} />
    ${name && html`<div><${Button} kind="plain" onClick=${() => onChange(null)}>Remove receipt<//></div>`}${problem && html`<p class="error" role="alert">${problem}</p>`}${wanted && !name && html`<${Quiet}>This one has no receipt photo.<//>`}`;
}
const ShareField = ({ cents, percent, onChange, tried }) => html`<${NumberIn} label="Business share" suffix="%" most=${100} value=${percent} onChange=${onChange} error=${tried && percent === 0 && 'Enter a number from 1 to 100'}
  help=${percent > 0 && percent < 100 && cents > 0 ? `${asMoney(percentOf(cents, percent))} of this is for the business` : 'Lower this if you also use it privately'} />`;
const GstField = ({ gst, cents, percent, onChange }) => html`<${SectionTitle}>GST<//><${Chips} label="GST" value=${gst.on} choices=${GST_ON} onChange=${on => onChange({ ...gst, on })} />
  ${gst.on === 'SOME' && html`<${MoneyField} label="GST on the receipt" cents=${gst.receiptCents} onChange=${receiptCents => onChange({ ...gst, receiptCents })} error=${tooMuchGst(gst, cents) && `GST can’t be more than ${asMoney(gstIn(cents))} on this price`} />`}
  ${gst.on !== 'NONE' && html`<${Quiet}>You can claim back ${asMoney(claimableGst(gst, cents, percent))}.${needsAbn(cents, 1) ? ' Over $82.50, you need a tax invoice to claim it.' : ''}<//>`}`;
const AbnField = ({ abn, cents, claims, onChange }) => html`<${Field} label="Supplier’s ABN" value=${abn} onChange=${onChange} error=${abn.trim() && !isValidAbn(abn) && 'Check this ABN. It should have 11 digits.'}
  help=${claims && needsAbn(cents, 1) ? 'Needed to claim the GST. It’s on the tax invoice.' : 'On their receipt or invoice'} />`;
const FixingNote = ({ gap, after }) => html`<${Quiet}>${{ RECEIPT: 'This one has no receipt photo.', SUPPLIER: 'This one doesn’t say who it was bought from.', ABN: 'This one needs the supplier’s ABN.' }[gap]}
  ${after === 0 ? ' It’s the last one.' : after === 1 ? ' There’s 1 more after it.' : ` There are ${after} more after it.`}<//>`;

/** [like] is an earlier one to copy. With a [fix], saving goes on to the next purchase that needs it. */
/** A new one can start from an earlier one, or from work just logged on a harp. */
export function EditExpense({ id, like: likeId, date, fix, category = 'STRINGS', supplier = '' }) {
  const { data, today, finish, remove } = useHarpy(), registered = data.settings.gstRegistered > 0, stored = data.expenses.find(e => e.id === id), like = data.expenses.find(e => e.id === likeId), [tried, setTried] = useState(false), day = date ? Number(date) : today;
  const [draft, edit] = useDraft(() => {
    const start = stored ?? { date: day, supplier, category, otherCategory: '', amountCents: 0, gstCents: 0, businessPercent: 100, supplierAbn: '', ...like, ...(like && { id: undefined, date: day, gstCents: registered ? like.gstCents : 0 }), receiptFile: null, notes: '' };
    // The gear is only for a purchase that belongs in the equipment register.
    return { ...start, gst: !stored && !like && registered ? { on: 'ALL', receiptCents: 0 } : gstDraft(start.amountCents, start.businessPercent, start.gstCents), gear: { name: '', kind: 'OTHER', otherKind: '' } };
  }, stored);
  if (id && !stored) return html`<${Missing} />`;
  const { gst, gear, ...expense } = draft, isGear = draft.category === 'EQUIPMENT', after = fix && stored ? gapsAfter(data, fix, id, stored.date) : [], hadGst = (stored ?? like)?.gstCents > 0;
  const problem = !draft.amountCents ? 'Enter what you paid' : !draft.businessPercent ? 'Enter a business share from 1 to 100' : tooMuchGst(gst, draft.amountCents) ? 'Check the GST on the receipt' : isGear && !gear.name.trim() ? 'Say what you bought' : '';
  const save = () => {
    setTried(true);
    if (problem) return;
    const row = { ...expense, supplier: draft.supplier.trim(), notes: draft.notes.trim(), supplierAbn: draft.supplierAbn.trim(), gstCents: claimableGst(gst, draft.amountCents, draft.businessPercent), otherCategory: ownWords(draft.category === 'OTHER', draft.otherCategory) };
    finish(s => {
      if (!isGear) return s.put('expenses', row);
      if (id) s.remove('expenses', id);
      const { supplier, amountCents, gstCents, businessPercent, receiptFile, notes, supplierAbn } = row;
      return s.put('equipment', { kind: gear.kind, name: gear.name.trim(), otherKind: ownWords(gear.kind === 'OTHER', gear.otherKind), supplier, boughtDate: row.date, amountCents, gstCents, businessPercent, receiptFile, notes, supplierAbn });
    }, after.length ? gapRoute(after[0], fix) : isGear ? 'equipment' : null, 'expenses');
  };
  return html`<${Screen} title=${id ? 'Edit expense' : 'New expense'} back="expenses" save=${{ label: isGear ? 'Save to equipment' : after.length ? 'Save and next' : 'Save expense', run: save, problem: tried && problem }}>
    ${fix && html`<${FixingNote} gap=${fix} after=${after.length} />`}
    <${ReceiptField} name=${draft.receiptFile} onChange=${receiptFile => edit({ receiptFile })} />
    <${SectionTitle}>What it was<//>
    <${MoneyField} label="Amount paid" cents=${draft.amountCents} onChange=${amountCents => edit({ amountCents })} help=${registered && 'Including GST'} error=${tried && !draft.amountCents && 'Enter what you paid'} />
    <${Field} label="Bought from" capitals="words" value=${draft.supplier} onChange=${supplier => edit({ supplier })} />
    ${!id && !like && html`<${Suggestions} words=${pastSuppliers(data, draft.supplier).map(p => p.supplier)} onPick=${name => { const past = pastSuppliers(data, draft.supplier).find(p => p.supplier === name); edit({ supplier: name, category: past.category, otherCategory: past.otherCategory, businessPercent: usualShare(data, name), supplierAbn: abnOf(data, name) || draft.supplierAbn }); }} />`}
    <${DateField} label="Date" day=${draft.date} onChange=${d => edit({ date: d })} />${draft.date > today && html`<${Quiet}>This date hasn’t happened yet.<//>`}
    <${Choice} label="Category" value=${draft.category} choices=${CATEGORIES} onChange=${category => edit({ category })} />
    ${draft.category === 'OTHER' && html`<${OtherField} label="What kind of expense" value=${draft.otherCategory} onChange=${otherCategory => edit({ otherCategory })} past=${pastCategories(data)} example="harp transport" />`}
    ${HINTS[draft.category] && html`<${Quiet}>${HINTS[draft.category]}<//>`}
    ${isGear && html`<${Field} label="What you bought" value=${gear.name} onChange=${name => edit({ gear: { ...gear, name } })} error=${tried && !gear.name.trim() && 'Say what you bought'} />
      <${Choice} label="Type" value=${gear.kind} choices=${EQUIPMENT_KINDS} onChange=${kind => edit({ gear: { ...gear, kind } })} />
      ${gear.kind === 'OTHER' && html`<${OtherField} label="What kind of equipment" value=${gear.otherKind} onChange=${otherKind => edit({ gear: { ...gear, otherKind } })} past=${pastEquipmentKinds(data)} example="a tuner" />`}`}
    <${ShareField} cents=${draft.amountCents} percent=${draft.businessPercent} tried=${tried} onChange=${businessPercent => edit({ businessPercent })} />
    ${(registered || hadGst) && html`<${GstField} gst=${gst} cents=${draft.amountCents} percent=${draft.businessPercent} onChange=${g => edit({ gst: g })} />`}
    ${(registered || (stored ?? like)?.supplierAbn.trim()) && html`<${AbnField} abn=${draft.supplierAbn} cents=${draft.amountCents} claims=${gst.on !== 'NONE'} onChange=${supplierAbn => edit({ supplierAbn })} />`}
    <${Field} label="Notes" lines=${2} value=${draft.notes} onChange=${notes => edit({ notes })} />
    ${id && html`<${DeleteButton} label="Delete expense" title="Delete this expense?" onDelete=${() => remove(`Expense, ${titleOf(stored)}`, s => s.remove('expenses', id), 'expenses')}>Its receipt photo goes too. ${KEEP_RECORDS} ${DELETED_NOTE}<//>`}<//>`;
}

export function EquipmentList() {
  const { data, today, go } = useHarpy(), owned = data.equipment.filter(e => e.soldDate === null), gone = sorted(data.equipment.filter(e => e.soldDate !== null), e => -e.soldDate);
  const row = e => html`<${Row} key=${e.id} title=${e.name} detail=${e.soldDate !== null ? `Gone since ${asShortDate(e.soldDate, today)}` : [e.kind !== 'HARP' && (e.kind !== 'OTHER' || e.otherKind.trim()) && equipmentKindName(e), e.serial.trim() && `Serial ${e.serial}`, e.businessPercent < 100 && `${e.businessPercent}% business`].filter(Boolean).join(', ')}
    trailing=${e.amountCents > 0 && asMoney(e.amountCents)} under=${e.amountCents > 0 && e.receiptFile === null && 'No receipt'} tone="warning" href=${`#/equipment/${e.id}/edit`} />`;
  const section = (title, list) => list.length > 0 && html`<${SectionTitle}>${title}<//><${Rows}>${list.map(row)}<//>`;
  return html`<${Screen} title="Equipment" back="expenses" add=${{ label: 'Add equipment', run: () => go('equipment/new') }}>
    ${!data.equipment.length && html`<${Empty} title="No equipment yet">Add your harps, amps, stands and other gear. The Tax tab uses it to work out depreciation, and serial numbers help with insurance.<//>`}
    ${owned.some(e => e.amountCents > 0) && html`<${Panel}><${Fact} strong label="What you paid" value=${asMoney(sum(owned, e => e.amountCents))} /><${Quiet}>For the gear you still own.<//><//>`}
    ${section('Harps', owned.filter(e => e.kind === 'HARP'))}${section('Other gear', owned.filter(e => e.kind !== 'HARP'))}${section('Sold or gone', gone)}<//>`;
}
const NEW_GEAR = { kind: 'HARP', otherKind: '', name: '', serial: '', supplier: '', boughtDate: null, amountCents: 0, gstCents: 0, businessPercent: 100, receiptFile: null, businessFrom: null, lastValueCents: null, lastValueYear: null, lifeYears: null, soldDate: null, soldCents: 0, soldGstCents: 0, notes: '', supplierAbn: '' };
/** Only a name is needed, so a harp can be added just for its care log. */
export function EditEquipment({ id, kind, fix }) {
  const { data, today, finish, remove } = useHarpy(), registered = data.settings.gstRegistered > 0, stored = data.item(id), [tried, setTried] = useState(false), now = yearOf(today);
  const [draft, edit] = useDraft(() => { const start = stored ?? { ...NEW_GEAR, ...(kind && { kind }) }; return { ...start, gst: !stored && registered ? { on: 'ALL', receiptCents: 0 } : gstDraft(start.amountCents, start.businessPercent, start.gstCents), saleGst: start.soldCents === 0 ? registered : start.soldGstCents > 0 }; }, stored);
  if (id && !stored) return html`<${Missing} />`;
  const { gst, saleGst, ...gear } = draft, paid = draft.amountCents > 0, from = draft.businessFrom, asAt = draft.lastValueYear, after = fix && stored?.boughtDate ? gapsAfter(data, fix, id, stored.boughtDate) : [];
  const problem = !draft.name.trim() ? 'Give it a name' : !draft.businessPercent ? 'Enter a business share from 1 to 100' : tooMuchGst(gst, draft.amountCents) ? 'Check the GST on the receipt' : '';
  const sold = (cents, withGst) => edit({ soldCents: cents, soldGstCents: withGst ? gstIn(cents) : 0, saleGst: withGst });
  const save = () => {
    setTried(true);
    if (problem) return;
    finish(s => s.put('equipment', { ...gear, ...Object.fromEntries(['name', 'serial', 'supplier', 'notes', 'supplierAbn'].map(c => [c, draft[c].trim()])), gstCents: claimableGst(gst, draft.amountCents, draft.businessPercent), otherKind: ownWords(draft.kind === 'OTHER', draft.otherKind) }), after.length ? gapRoute(after[0], fix) : null, 'equipment');
  };
  return html`<${Screen} title=${id ? 'Edit equipment' : 'New equipment'} back="equipment" save=${{ label: after.length ? 'Save and next' : 'Save equipment', run: save, problem: tried && problem }}>
    ${fix && html`<${FixingNote} gap=${fix} after=${after.length} />`}
    <${Chips} label="Kind of equipment" value=${draft.kind} choices=${EQUIPMENT_KINDS} onChange=${k => edit({ kind: k })} />
    ${draft.kind === 'OTHER' && html`<${OtherField} label="What kind of equipment" value=${draft.otherKind} onChange=${otherKind => edit({ otherKind })} past=${pastEquipmentKinds(data)} example="a tuner" />`}
    <${Field} label="Name" capitals="words" value=${draft.name} onChange=${name => edit({ name })} help="Such as the make and model" error=${tried && !draft.name.trim() && 'Give it a name'} />
    <${Field} label="Serial number" capitals="characters" value=${draft.serial} onChange=${serial => edit({ serial })} help="Handy for insurance" />
    ${stored?.kind === 'HARP' && stored.soldDate === null && html`<${Rows}><${Row} icon="care" title="Care log" detail="String changes, servicing and reminders" href=${`#/harp/${id}`} /><//>`}
    <${ReceiptField} name=${draft.receiptFile} onChange=${receiptFile => edit({ receiptFile })} />
    <${SectionTitle}>Buying it<//>
    <${MoneyField} label="Amount paid" cents=${draft.amountCents} onChange=${amountCents => edit({ amountCents })} help=${registered ? 'Including GST. Leave empty if you don’t own it.' : 'Leave empty if you don’t own it'} />
    <${Field} label="Bought from" capitals="words" value=${draft.supplier} onChange=${supplier => edit({ supplier })} />
    <${DateField} label="Date bought" day=${draft.boughtDate} optional onChange=${boughtDate => edit({ boughtDate, businessFrom: boughtDate === null ? null : from })} />${paid && draft.boughtDate === null && html`<${Quiet}>Depreciation can’t be worked out without this date.<//>`}
    <${ShareField} cents=${draft.amountCents} percent=${draft.businessPercent} tried=${tried} onChange=${businessPercent => edit({ businessPercent })} />
    ${paid && (registered || stored?.gstCents > 0) && html`<${GstField} gst=${gst} cents=${draft.amountCents} percent=${draft.businessPercent} onChange=${g => edit({ gst: g })} />`}
    ${paid && (registered || stored?.supplierAbn.trim()) && html`<${AbnField} abn=${draft.supplierAbn} cents=${draft.amountCents} claims=${gst.on !== 'NONE'} onChange=${supplierAbn => edit({ supplierAbn })} />`}
    ${paid && html`<${SectionTitle}>Tax history<//>
      ${draft.boughtDate !== null && html`<${Switch} label="I used it privately first" on=${from !== null} onChange=${on => edit({ businessFrom: on ? draft.boughtDate : null })} help="Depreciation starts when you began using it for the business." />
        ${from !== null && html`<${DateField} label="First used for the business" day=${from} onChange=${businessFrom => edit({ businessFrom })} />`}`}
      <${Switch} label="Already on an earlier tax return" on=${asAt !== null} onChange=${on => edit({ lastValueYear: on ? now - 1 : null, lastValueCents: on ? 0 : null })} help="Your accountant can tell you how much is left to claim." />
      ${asAt !== null && html`<${Choice} label="As at" value=${asAt} choices=${Array.from({ length: now - Math.min(now - 5, asAt) }, (_, i) => [now - 1 - i, `30 June ${now - 1 - i}`])} onChange=${lastValueYear => edit({ lastValueYear })} />
        <${MoneyField} label="Value left for your business" cents=${draft.lastValueCents ?? 0} onChange=${lastValueCents => edit({ lastValueCents })} help=${`The business share only, at 30 June ${asAt}`} />`}
      <${NumberIn} label="Effective life" suffix="years" most=${100} value=${draft.lifeYears ?? 0} onChange=${y => edit({ lifeYears: y || null })} help=${from !== null ? 'Needed to work out what was left to claim when you began using it for the business. The ATO publishes a life for each kind of gear.' : 'Only needed if your accountant uses effective life. Otherwise leave it at 0.'} />`}
    ${id && (draft.soldDate === null ? html`<div><${Button} onClick=${() => edit({ soldDate: today })}>I sold it or no longer have it<//></div>`
      : html`<${SectionTitle} action=${html`<${Button} kind="plain" onClick=${() => edit({ soldDate: null, soldCents: 0, soldGstCents: 0 })}>I still have it<//>`}>Sold or gone<//>
        <${DateField} label="Date" day=${draft.soldDate} onChange=${soldDate => edit({ soldDate })} />
        <${MoneyField} label="What you got for it" cents=${draft.soldCents} onChange=${c => sold(c, saleGst)} help="The sale price or insurance payout. Leave empty if nothing." />
        ${registered && draft.soldCents > 0 && html`<${Switch} label="The price includes GST" on=${saleGst} onChange=${on => sold(draft.soldCents, Boolean(on))} help=${saleGst ? `${asMoney(draft.soldGstCents)} goes on your activity statement.` : 'Leave this off if it was lost or scrapped.'} />`}`)}
    <${Field} label="Notes" lines=${2} value=${draft.notes} onChange=${notes => edit({ notes })} />
    ${id && html`<${DeleteButton} label="Delete equipment" title="Delete this equipment?" onDelete=${() => remove(`Equipment, ${stored.name}`, s => s.remove('equipment', id), 'equipment')}>
      ${draft.kind === 'HARP' ? 'Its receipt photo and care log go too.' : 'Its receipt photo goes too.'} If you sold it or no longer have it, mark that instead, so your tax records stay complete. ${DELETED_NOTE}<//>`}<//>`;
}
