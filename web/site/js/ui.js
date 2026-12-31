/*
 * What every screen is built from. Like ui/ on the phone: rows hang on a harp string, cards hold
 * facts, and the slanted serif is kept for when something happens.
 */
import { createContext, html, useContext, useEffect, useLayoutEffect, useMemo, useRef, useState } from '../lib/preact.js';
import { ICONS } from '../lib/icons.js';
import { asLongDate, asTime, dateOf, dayOf, parseCents, parseTenths, tenthsText, weekday } from './formats.js';
import { catchUp } from './merge.js';

export { html, useEffect, useLayoutEffect, useMemo, useRef, useState };

/** {data, today, minute, store, sync, act, remove, say, go, back}. See app.js. */
export const Harpy = createContext(null);
export const useHarpy = () => useContext(Harpy);

/** An address with something to start from, such as at('trip/new', { booking }). Anything empty is left out. */
export const at = (route, more) => { const q = new URLSearchParams(Object.entries(more).filter(([, v]) => v)); return `${q}` ? `${route}?${q}` : route; };
export const cx = (...names) => names.filter(Boolean).join(' ');
export const Icon = ({ name, label, class: extra }) => html`<svg class=${cx('icon', extra)} viewBox="0 0 24 24" aria-hidden=${label ? undefined : 'true'} role=${label ? 'img' : undefined} aria-label=${label}><path d=${ICONS[name]} /></svg>`;

// The frame

/** [save] is {label, run, problem, beside} for the button that stays in reach at the bottom of a form. [tools] go beside the title, or under it on a phone. */
export function Screen({ title, back, tools, actions, add, save, wide, cover, class: extra, children }) {
  const { goBack } = useHarpy();
  useEffect(() => { document.title = title === 'Harpy' ? title : `${title} · Harpy`; }, [title]);
  return html`<div class=${cx('screen', cover && 'covered', save && 'form', extra)}>
    <header class="bar">
      ${back !== undefined && html`<button class="round" onClick=${() => goBack(back)} aria-label="Back"><${Icon} name="back" /></button>`}
      <h1 class=${back === undefined ? 'big' : ''}>${title}</h1>
      ${tools && html`<div class="tools">${tools}</div>`}
      <div class="actions">${actions}</div>
    </header>
    ${cover}
    <div class=${cx('body', wide && 'wide')}>${children}</div>
    ${add && html`<button class="add" onClick=${add.run}><${Icon} name="add" />${add.label}</button>`}
    ${save && html`<div class="savebar">
      ${save.problem && html`<p class="problem" role="alert">${save.problem}</p>`}
      <div>${save.beside}<button class="btn main" onClick=${save.run}>${save.label ?? 'Save'}</button></div>
    </div>`}
  </div>`;
}
export const IconButton = ({ icon, label, onClick, href, class: extra }) => (href
  ? html`<a class=${cx('round', extra)} href=${href} aria-label=${label} title=${label}><${Icon} name=${icon} /></a>`
  : html`<button type="button" class=${cx('round', extra)} onClick=${onClick} aria-label=${label} title=${label}><${Icon} name=${icon} /></button>`);
/** kind is main, tonal, plain, quiet or danger. */
/** A page or file opens in a tab of its own. A link into an app, such as mailto: or harpy:, has no page to show there. */
const ownTab = href => (/^(https?|blob):/.test(href) ? '_blank' : undefined);
export const Button = ({ kind = 'tonal', icon, children, onClick, href, disabled, class: extra }) => (href
  ? html`<a class=${cx('btn', kind, extra)} href=${href} target=${ownTab(href)} rel="noopener">${icon && html`<${Icon} name=${icon} />`}${children}</a>`
  : html`<button type="button" class=${cx('btn', kind, extra)} onClick=${onClick} disabled=${disabled}>${icon && html`<${Icon} name=${icon} />`}${children}</button>`);

export const SectionTitle = ({ children, action }) => html`<div class="section"><h2>${children}</h2>${action}</div>`;
export const Quiet = ({ children, class: extra }) => html`<p class=${cx('quiet', extra)}>${children}</p>`;
/** A card for a group of related facts. */
export const Panel = ({ children, href, class: extra }) => (href ? html`<a class=${cx('panel', extra)} href=${href}>${children}</a>` : html`<div class=${cx('panel', extra)}>${children}</div>`);
export const Figure = ({ label, value, tone }) => html`<div class=${cx('figure', tone)}><b>${value}</b><span>${label}</span></div>`;
export const Fact = ({ label, value, strong, tone }) => html`<div class=${cx('fact', strong && 'strong')}><span>${label}</span><span class=${tone}>${value}</span></div>`;
export const Labelled = ({ label, children }) => children && String(children).trim() && html`<div class="labelled"><small>${label}</small><p>${children}</p></div>`;

/**
 * A row in a list, ruled off from the next like a line in a programme. [string] hangs it on a harp
 * string in that colour; [open] leaves its bead hollow, for something not settled yet.
 */
export function Row({ title, detail, trailing, under, tone, string, open, href, onClick, icon, children }) {
  const inside = html`
    ${string && html`<i class=${cx('string', open && 'open')} style=${{ '--string': `var(--${string})` }}></i>`}
    ${icon && html`<${Icon} name=${icon} class="lead" />`}
    <span class="words"><b>${title}</b>${detail && html`<span>${detail}</span>`}</span>
    ${(trailing || under) && html`<span class="trailing">${trailing && html`<b>${trailing}</b>`}${under && html`<small class=${tone}>${under}</small>`}</span>`}
    ${children}
    ${!trailing && !under && !children && (href || onClick) && html`<${Icon} name="right" class="go" />`}`;
  const name = cx('row', string && 'strung');
  if (href) return html`<a class=${name} href=${href}>${inside}</a>`;
  return onClick ? html`<button type="button" class=${name} onClick=${onClick}>${inside}</button>` : html`<div class=${name}>${inside}</div>`;
}
export const Rows = ({ children }) => html`<div class="rows">${children}</div>`;
/** A year of weekly lessons would push everything else off the screen, so long lists start short. */
export function FirstFew({ items, more, children: row, few = 5 }) {
  const [all, setAll] = useState(false), short = !all && items.length > few + 2;
  return html`<${Rows}>${(short ? items.slice(0, few) : items).map(row)}<//>${short && html`<${Button} kind="plain" onClick=${() => setAll(true)}>${more}<//>`}`;
}
/** Two to four things to do, side by side with a string between each: [{label, icon, run or href}]. */
export const QuickActions = ({ actions }) => html`<div class="quick">${actions.map(a => (a.href
  ? html`<a href=${a.href}><${Icon} name=${a.icon} />${a.label}</a>` : html`<button type="button" onClick=${a.run}><${Icon} name=${a.icon} />${a.label}</button>`))}</div>`;
/** An octave of strings, C red and F blue, for places with nothing in them yet. */
export const Octave = () => html`<svg class="octave" viewBox="0 0 76 56" aria-hidden="true">${[...Array(8).keys()].map(i => {
  const x = (76 * (i + 0.5)) / 8;
  return html`<line x1=${x} x2=${x} y1=${56 * (0.1 + 0.1 * Math.sin((i / 7) * Math.PI))} y2=${56 * (1 - 0.07 * i)} stroke-width=${2.4 - 0.16 * i} class=${i % 7 === 0 ? 'c' : i % 7 === 3 ? 'f' : ''} />`;
})}</svg>`;
export const Empty = ({ title, children, action }) => html`<div class="empty"><${Octave} /><h2>${title}</h2><p>${children}</p>${action && html`<${Button} kind="main" href=${action.href} onClick=${action.run}>${action.label}<//>`}</div>`;

/** One of a few, side by side, or any of them when [value] is a list. [choices] is {key: label} or [[key, label]]. [add] is {label, run} for a list that can be added to. */
export function Chips({ value, choices, onChange, label, add }) {
  const list = Array.isArray(choices) ? choices : Object.entries(choices), many = Array.isArray(value), on = key => (many ? value.includes(key) : key === value);
  return html`<div class="chips"><div role=${many ? 'group' : 'radiogroup'} aria-label=${label}>${list.map(([key, text]) => html`
    <button type="button" role=${many ? 'checkbox' : 'radio'} aria-checked=${on(key)} class=${cx('chip', on(key) && 'on')} onClick=${() => onChange(key)}>${on(key) && html`<${Icon} name="check" />`}${text}</button>`)}</div>
    ${add && html`<button type="button" class="chip" onClick=${add.run}><${Icon} name="add" />${add.label}</button>`}</div>`;
}
/** Words to tap to fill something in. */
export const Suggestions = ({ words, onPick }) => words.length > 0 && html`<div class="chips">${words.map(w => html`<button type="button" class="chip" onClick=${() => onPick(w)}>${w}</button>`)}</div>`;

// Fields

let made = 0;
/** The label, the slip it sits on, and one line of help or the problem with it. */
function Slip({ label, help, error, prefix, suffix, children, class: extra }) {
  const id = useMemo(() => `field${++made}`, []), under = error || help;
  return html`<div class=${cx('field', error && 'wrong', extra)}>
    <label for=${id}>${label}</label>
    <div class="slip">${prefix && html`<span>${prefix}</span>`}${children(id, under ? `${id}help` : undefined)}${suffix && html`<span>${suffix}</span>`}</div>
    ${under && html`<small id=${`${id}help`} role=${error ? 'alert' : undefined}>${under}</small>`}
  </div>`;
}
/** Grows with what is typed in it, up to a point. */
function grow(area) {
  if (!area) return;
  area.style.height = 'auto';
  area.style.height = `${Math.min(area.scrollHeight + 2, 420)}px`;
}
export function Field({ label, value, onChange, lines = 1, type = 'text', help, error, list, placeholder, capitals = 'sentences', inputmode, autofocus }) {
  const area = useRef();
  useLayoutEffect(() => grow(area.current), [value]);
  const options = useMemo(() => list && `list${++made}`, []);
  return html`<${Slip} ...${{ label, help, error }}>${(id, helpId) => (lines > 1
    ? html`<textarea ref=${area} id=${id} rows=${lines} value=${value} aria-describedby=${helpId} autocapitalize=${capitals} autocomplete="off" onInput=${e => onChange(e.target.value)}></textarea>`
    : html`<input id=${id} type=${type} inputmode=${inputmode} value=${value} aria-describedby=${helpId} placeholder=${placeholder} autocapitalize=${type === 'text' ? capitals : 'none'} autocomplete="off" list=${options} autofocus=${autofocus} onInput=${e => onChange(e.target.value)} />
      ${list && html`<datalist id=${options}>${list.map(w => html`<option value=${w} />`)}</datalist>`}`)}<//>`;
}
/** Keeps exactly what was typed, while reporting what it means. Something new from outside replaces it. */
function NumberField({ shown, read, onChange, value, ...slip }) {
  const [text, setText] = useState(shown), last = useRef(value);
  if (last.current !== value && read(text) !== value) { last.current = value; setText(shown); }
  const typed = e => { setText(e.target.value); const now = read(e.target.value); last.current = now; onChange(now); };
  return html`<${Slip} ...${slip}>${(id, helpId) => html`<input id=${id} inputmode="decimal" value=${text} aria-describedby=${helpId} autocomplete="off" onInput=${typed} onFocus=${e => e.target.select()} onBlur=${() => setText(shown)} />`}<//>`;
}
const plainMoney = cents => (cents ? `${cents < 0 ? '-' : ''}${Math.trunc(Math.abs(cents) / 100)}.${String(Math.abs(cents) % 100).padStart(2, '0')}` : '');
/** An empty or unreadable amount is 0. */
export const MoneyField = ({ cents, negative, ...more }) => html`<${NumberField} ...${more} value=${cents} prefix="$" shown=${plainMoney(cents)} read=${t => { const c = parseCents(t) ?? 0; return negative ? c : Math.max(0, c); }} />`;
export const NumberIn = ({ value, least = 0, most = 9999, ...more }) => html`<${NumberField} ...${more} value=${value} shown=${String(value)} read=${t => Math.min(most, Math.max(least, Math.trunc(Number(t.trim())) || (t.trim() === '0' ? 0 : least)))} />`;
/** Kilometres, kept in tenths. */
export const KmField = ({ tenths, ...more }) => html`<${NumberField} ...${more} value=${tenths} suffix="km" shown=${tenths ? tenthsText(tenths).replaceAll(',', '') : ''} read=${t => Math.max(0, parseTenths(t) ?? 0)} />`;

const two = n => String(n).padStart(2, '0');
const isoOf = day => { const { year, month, day: d } = dateOf(day); return `${String(year).padStart(4, '0')}-${two(month)}-${two(d)}`; };
/** [day] is null until one is chosen. */
export function DateField({ day, onChange, optional, help, ...more }) {
  const typed = e => {
    const [y, m, d] = e.target.value.split('-').map(Number);
    // While the year is being typed it goes through years such as 0002.
    if (y >= 1900) onChange(dayOf(y, m, d)); else if (!e.target.value && optional) onChange(null);
  };
  return html`<${Slip} ...${more} help=${help ?? (day === null ? '' : `${weekday(day)}, ${asLongDate(day)}`)}>${(id, helpId) => html`<input id=${id} type="date" max="2200-12-31" aria-describedby=${helpId} value=${day === null ? '' : isoOf(day)} onInput=${typed} />`}<//>`;
}
export const TimeField = ({ minute, onChange, help, ...more }) => html`<${Slip} ...${more} help=${help}>${(id, helpId) => html`<input id=${id} type="time" aria-describedby=${helpId} value=${`${two(Math.floor(minute / 60))}:${two(minute % 60)}`}
  onInput=${e => { const [h, m] = e.target.value.split(':').map(Number); if (e.target.value) onChange(h * 60 + m); }} />`}<//>`;
/** One of a longer list. [choices] is {key: label} or [[key, label]], and a key may be null. */
export function Choice({ value, choices, onChange, ...more }) {
  const list = Array.isArray(choices) ? choices : Object.entries(choices);
  return html`<${Slip} ...${more}>${(id, helpId) => html`<select id=${id} aria-describedby=${helpId} value=${String(list.findIndex(([key]) => key === value))} onChange=${e => onChange(list[e.target.value][0])}>
    ${list.map(([key, text], i) => html`<option value=${String(i)} selected=${key === value}>${text}</option>`)}</select><${Icon} name="down" />`}<//>`;
}
export const Pair = ({ children }) => html`<div class="pair">${children}</div>`;
export const Switch = ({ label, help, on, onChange }) => html`<label class="switch"><span><b>${label}</b>${help && html`<small>${help}</small>`}</span><input type="checkbox" role="switch" checked=${Boolean(on)} onChange=${e => onChange(e.target.checked ? 1 : 0)} /></label>`;
/**
 * Goes straight under a menu while its "Other" is chosen, to say what it is. It may be left empty,
 * and then it is still called [otherwise]. [past] is what was typed before.
 */
export function OtherField({ label, value, onChange, past, otherwise = 'Other', example, capitals }) {
  const now = value.trim().toLowerCase(), matching = past.filter(w => w.toLowerCase().includes(now) && w.toLowerCase() !== now).slice(0, 3);
  return html`<div class="lines"><${Field} ...${{ label, value, onChange, capitals }} help=${now ? '' : `${example ? `Such as ${example}. ` : ''}Leave empty to call it “${otherwise}”.`} /><${Suggestions} words=${matching} onPick=${onChange} /></div>`;
}
export const SearchBox = ({ value, onChange, hint, autofocus }) => html`<div class="field search"><div class="slip"><${Icon} name="search" /><input type="search" placeholder=${hint} aria-label=${hint} value=${value} autofocus=${autofocus} autocomplete="off" onInput=${e => onChange(e.target.value)} /></div></div>`;

// Over the screen

/** [buttons] sit at the end. Closing it any other way is onClose. [heading] is shown in place of the title. */
export function Dialog({ title, heading, onClose, buttons, children, wide }) {
  const box = useRef();
  useLayoutEffect(() => {
    const it = box.current, from = document.activeElement;
    it.showModal();
    // Only now that they are on the screen is it known how tall the words in them are.
    it.querySelectorAll('textarea').forEach(area => grow(area));
    return () => { it.close(); from?.focus?.(); };
  }, []);
  return html`<dialog ref=${box} class=${wide && 'wide'} aria-label=${title} onCancel=${e => { e.preventDefault(); onClose(); }} onMouseDown=${e => { if (e.target === box.current) onClose(); }}>
    <div class="dialog">${heading ?? html`<h2>${title}</h2>`}<div class="inside">${children}</div><div class="buttons">${buttons}</div></div>
  </dialog>`;
}
export const Confirm = ({ title, children, yes, onYes, onClose, no = 'Cancel', danger }) => html`<${Dialog} title=${title} onClose=${onClose} buttons=${html`
  <${Button} kind="plain" onClick=${onClose}>${no}<//><${Button} kind=${danger ? 'danger' : 'main'} onClick=${onYes}>${yes}<//>`}>${typeof children === 'string' ? children.split('\n\n').map(p => html`<p>${p}</p>`) : children}<//>`;
/** A short form over the screen. */
export const FormDialog = ({ title, onSave, onClose, onDelete, save = 'Save', canSave = true, children }) => html`<${Dialog} title=${title} onClose=${onClose} buttons=${html`
  ${onDelete && html`<${Button} kind="danger plain" class="first" onClick=${onDelete}>Delete<//>`}<${Button} kind="plain" onClick=${onClose}>Cancel<//><${Button} kind="main" disabled=${!canSave} onClick=${onSave}>${save}<//>`}>${children}<//>`;
/** The rest of what can be done with something: [{label, icon, run, danger}]. */
export function Menu({ items, label = 'More' }) {
  const [open, setOpen] = useState(false), box = useRef(), shown = items.filter(Boolean);
  useEffect(() => {
    if (!open) return;
    const close = e => { if (e.type === 'keydown' ? e.key === 'Escape' : !box.current?.contains(e.target)) setOpen(false); };
    addEventListener('pointerdown', close);
    addEventListener('keydown', close);
    return () => { removeEventListener('pointerdown', close); removeEventListener('keydown', close); };
  }, [open]);
  return shown.length > 0 && html`<div class="menu" ref=${box}>
    <button type="button" class="round" aria-label=${label} title=${label} aria-haspopup="menu" aria-expanded=${open} onClick=${() => setOpen(!open)}><${Icon} name="more" /></button>
    ${open && html`<div role="menu">${shown.map(i => html`<button type="button" role="menuitem" class=${i.danger && 'bad'} onClick=${() => { setOpen(false); i.run(); }}>${i.icon && html`<${Icon} name=${i.icon} />`}${i.label}</button>`)}</div>`}
  </div>`;
}
/** A way in to deleting something, at the end of its form. */
export function DeleteButton({ label, title, children, onDelete }) {
  const [asking, setAsking] = useState(false);
  return html`<div><${Button} kind="danger plain" icon="delete" onClick=${() => setAsking(true)}>${label}<//></div>
    ${asking && html`<${Confirm} title=${title} yes="Delete" danger onClose=${() => setAsking(false)} onYes=${() => { setAsking(false); onDelete(); }}>${children}<//>`}`;
}

/** What is being filled in. With the [stored] record as it is now, it keeps up with changes to it from elsewhere. */
export function useFilledIn(make, stored) {
  const { data } = useHarpy(), form = useMemo(() => { const first = make(); return { first, draft: first, data }; }, []), [, redraw] = useState(0);
  if (stored && form.data !== data) {
    const now = make();
    Object.assign(form, { first: now, draft: form.first ? catchUp(form.first, form.draft, now) : now, data });
  }
  const { first, draft } = form, changed = JSON.stringify(draft) !== JSON.stringify(first);
  return [draft, more => { form.draft = { ...form.draft, ...(typeof more === 'function' ? more(form.draft) : more) }; redraw(n => n + 1); }, changed];
}
/** The same for a form with a page of its own. Leaving it with something changed asks first. */
export function useDraft(make, stored) {
  const { guard } = useHarpy(), [draft, edit, changed] = useFilledIn(make, stored);
  useEffect(() => { guard(changed); return () => guard(false); }, [changed]);
  return [draft, edit, changed];
}
/** For "3:30 pm" on the hour marks of a day. */
export const asHour = hour => asTime(hour * 60).replace(':00', '');
/** Copies words, and says so. Returns whether it could. */
export function useCopy() {
  const { say } = useHarpy();
  return async (text, done = 'Copied') => { try { await navigator.clipboard.writeText(text); say(done); return true; } catch { say('This browser wouldn’t copy it.'); return false; } };
}
