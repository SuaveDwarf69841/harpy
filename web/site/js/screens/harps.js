/* The care log for each harp: its strings, what is due, what to buy, and everything done to it. */
import { Button, Chips, Choice, DateField, DeleteButton, Empty, Field, IconButton, NumberIn, OtherField, Panel, Quiet, Row, Rows, Screen, SectionTitle, Suggestions, Switch, at, cx, html, useDraft, useEffect, useHarpy, useRef, useState } from '../ui.js';
import { asShortDate, dateOf, groupBy, plusYears } from '../formats.js';
import { CARE_KINDS, HARP_TYPES, ownWords, pastHarpTypes } from '../words.js';
import { saveCare } from '../actions.js';
import { HarpFrame, stringLine } from '../harp.js';
import { LOWEST_STRING, ago, asCodes, bassWires, careHeading, careHelpers, careLog, careSummary, codeOf, describeStrings, everyText, harpProfile, jobStatus, jobsFor, letterOf, newProfile, octaveLabel, octaveOf, oftenBroken, parseStrings, statusText, stringDates, stringLabel, stringsOn, usualJobs, withHarpType } from '../sums/care.js';
import { Missing } from './missing.js';
import { DELETED_NOTE, MessageDialog } from './parts.js';

const TONES = { OVERDUE: 'error', SOON: 'warning', VISIT_PASSED: 'warning', FINE: 'good', BOOKED: 'good' };
const KIND_COLOURS = { STRINGS: 'lesson', REGULATION: 'good', REPAIR: 'wedding', OTHER: 'other' };
const inSentenceCase = text => text.charAt(0).toLowerCase() + text.slice(1);
const yearNumber = day => dateOf(day).year;
const nameOf = harp => harp.name.trim() || 'Harp';

/** Every harp still owned, with whatever each one needs next. */
export function Harps() {
  const { data, today, go } = useHarpy(), harps = data.harps(), add = () => go(at('equipment/new', { kind: 'HARP' }));
  return html`<${Screen} title="Harps" add=${harps.length > 0 && { label: 'Add harp', run: add }}>
    ${!harps.length && html`<${Empty} title="No harps yet" action=${{ label: 'Add harp', run: add }}>Add your harp to keep a record of its strings, regulation and repairs, and to be told when something is due.<//>`}
    <${Rows}>${harps.map(harp => {
      const next = jobsFor(data, harp.id, today)[0];
      return html`<${Row} key=${harp.id} title=${nameOf(harp)} detail=${!harpProfile(data, harp.id) ? 'Set up its care log' : !next ? 'Nothing planned' : `${next.job.title}: ${inSentenceCase(statusText(next, today))}`} string=${next ? TONES[next.state] : 'outline'} href=${`#/harp/${harp.id}`} />`;
    })}<//><//>`;
}

export function HarpCare({ id }) {
  const { data, today, act, go } = useHarpy(), harp = data.harps().find(h => h.id === id), profile = harpProfile(data, id), [chosen, choose] = useState(null), [sending, setSending] = useState(false);
  if (!harp) return html`<${Missing} />`;
  const setup = `harp/${id}/setup`;
  if (!profile) return html`<${Screen} title=${nameOf(harp)} back="harps"><${Empty} title="Look after this harp" action=${{ label: 'Set up care log', run: () => go(setup) }}>Keep a log of new strings, regulation and repairs, and Harpy will tell you when something is due.<//><//>`;
  const log = careLog(data, id), often = oftenBroken(log, today), jobs = jobsFor(data, id, today), list = parseStrings(profile.toBuy), setToBuy = codes => act(s => s.put('harp_profiles', { equipmentId: id, toBuy: codes })), kind = ownWords(profile.type === 'OTHER', profile.otherType);
  return html`<${Screen} title=${nameOf(harp)} back="harps" add=${{ label: 'Add to log', run: () => go(at('care/new', { harp: id })) }} actions=${html`<${Button} kind="plain" href=${`#/${setup}`}>Type and strings<//>`}>
    ${kind && html`<${Quiet}>${kind}<//>`}
    <${Strings} profile=${profile} log=${log} chosen=${stringsOn(profile).includes(chosen) ? chosen : null} onChoose=${choose} list=${list} setToBuy=${setToBuy} />
    ${often.length > 0 && html`<${Panel}><h3>${describeStrings(often)} ${often.length === 1 ? 'keeps' : 'keep'} breaking</h3><${Quiet}>Replaced at least three times in the past year. Something on the harp may be wearing ${often.length === 1 ? 'it' : 'them'}, so mention it to your technician.<//><//>`}
    ${list.length > 0 && html`<${Panel}><h3>Strings to buy</h3><p>${describeStrings(list)}</p><div class="buttons-row"><${Button} onClick=${() => setSending(true)}>Send this list<//><${Button} kind="plain" onClick=${() => setToBuy('')}>I’ve bought them<//></div><//>`}
    <${SectionTitle} action=${html`<${Button} kind="plain" onClick=${() => go(at('care-job/new', { harp: id }))}>Add reminder<//>`}>Coming up<//>
    ${!jobs.length && html`<${Quiet}>No reminders yet. Add one for regulation, new bass wires or anything else that comes round.<//>`}
    ${jobs.map(status => html`<${Panel} key=${status.job.id}><h3>${status.job.title}</h3><p class=${TONES[status.state]}>${statusText(status, today)}</p><${Quiet}>${everyText(status.job.everyMonths)}${status.lastDone !== null && `, last done ${ago(status.lastDone, today)}`}<//>
      <div class="buttons-row"><${Button} href=${`#/care/new?harp=${id}&job=${status.job.id}`}>Log it as done<//><${Button} kind="plain" href=${`#/care-job/${status.job.id}`}>${status.job.bookedFor === null ? 'Book or change' : 'Change'}<//></div><//>`)}
    <${SectionTitle}>Log<//>
    ${!log.length && html`<${Quiet}>Nothing logged yet.<//>`}
    ${[...groupBy(log, e => yearNumber(e.date))].map(([year, entries]) => html`${year !== yearNumber(today) && html`<h3 class="quiet">${year}</h3>`}<${Rows}>${entries.map(e => html`<${Row} key=${e.id} title=${careHeading(e)} detail=${careSummary(e)} trailing=${asShortDate(e.date, e.date)} string=${KIND_COLOURS[e.kind]} href=${`#/care/${e.id}`} />`)}<//>`)}
    ${sending && html`<${MessageDialog} title="Send this list" subject="Harp strings" message=${shoppingList(harp.name.trim(), list)} onClose=${() => setSending(false)} />`}<//>`;
}
/** Written out in full, because shops number octaves the same way but shorten them differently. */
const shoppingList = (harp, places) => [harp ? `Strings for ${harp}` : 'Harp strings', ...places.map(stringLabel)].join('\n');

/** Newly replaced strings are drawn at full strength and fade over three years. A string never logged is faint. */
const strength = (day, today) => (day === undefined ? 0.3 : Math.min(1, Math.max(0.45, 1 - (Math.max(0, today - day) / 1095) * 0.55)));
const colourOf = place => ({ C: 'var(--c-string)', F: 'var(--f-string)' })[letterOf(place)] ?? 'var(--on-hero)';
/** The harp on its green cover. Point at a string to choose it, or step along with the arrow keys. */
function Strings({ profile, log, chosen, onChoose, list, setToBuy }) {
  const { today, go } = useHarpy(), dates = stringDates(log), box = useRef(), pluck = useRef();
  // The longest string stands beside the pillar, on the left, but the list starts with the shortest.
  const fromPillar = [...stringsOn(profile)].reverse(), count = fromPillar.length, i = fromPillar.indexOf(chosen), since = plusYears(today, -1), replaced = dates.get(chosen), lately = [...dates].filter(([place, day]) => day > since && fromPillar.includes(place)).length;
  const touch = e => { const r = box.current.getBoundingClientRect(), cm = ((e.clientX - r.left) / r.width) * 102 - 1; onChoose(fromPillar[Math.min(count - 1, Math.max(0, Math.round(((cm - stringLine(0, count).x) / (stringLine(count - 1, count).x - stringLine(0, count).x)) * (count - 1))))]); };
  const step = by => onChoose(fromPillar[i < 0 ? 0 : Math.min(count - 1, Math.max(0, i + by))]);
  // The chosen string shivers for a moment, as if plucked.
  useEffect(() => {
    if (chosen === null || matchMedia('(prefers-reduced-motion: reduce)').matches) return;
    const from = performance.now(), { x, top, end } = stringLine(i, count);
    let frame = requestAnimationFrame(function play(now) {
      const t = now - from, bend = t > 900 ? 0 : 2.4 * Math.exp(-t / 260) * Math.cos(t / 17);
      pluck.current?.setAttribute('d', `M${x},${top}Q${x + bend * 2},${(top + end) / 2} ${x},${end}`);
      if (t <= 900) frame = requestAnimationFrame(play);
    });
    return () => cancelAnimationFrame(frame);
  }, [chosen]);
  const line = (place, n) => { const { x, top, end } = stringLine(n, count); return html`<line x1=${x} x2=${x} y1=${top} y2=${end} stroke=${colourOf(place)} stroke-opacity=${strength(dates.get(place), today)} stroke-width=${0.42 + (0.4 * place) / LOWEST_STRING} />`; };
  const held = i >= 0 && stringLine(i, count);
  return html`<div class="strings">
    <div class="harp-box" ref=${box} role="slider" tabindex="0" aria-label=${`Harp with ${count} strings, ${lately} replaced in the last year`} aria-valuemin="1" aria-valuemax=${count} aria-valuenow=${i < 0 ? 1 : i + 1} aria-valuetext=${chosen === null ? 'No string chosen' : stringLabel(chosen)}
      onPointerDown=${e => { e.currentTarget.setPointerCapture?.(e.pointerId); touch(e); }} onPointerMove=${e => { if (e.buttons || e.pointerType === 'mouse' && e.shiftKey) touch(e); }} onKeyDown=${e => { const by = { ArrowLeft: -1, ArrowDown: -1, ArrowRight: 1, ArrowUp: 1 }[e.key]; if (by) { e.preventDefault(); step(by); } }}>
      <${HarpFrame} aria-hidden="true"><g>${fromPillar.map((place, n) => place !== chosen && line(place, n))}</g>
        ${held && html`<line x1=${held.x} x2=${held.x} y1=${held.top} y2=${held.end} stroke=${colourOf(chosen)} stroke-opacity=".28" stroke-width="3.6" /><path ref=${pluck} d=${`M${held.x},${held.top}V${held.end}`} fill="none" stroke=${colourOf(chosen)} stroke-width="1" />`}<//></div>
    <div class="about">${chosen === null ? html`<p>${dates.size ? 'Choose a string to see when it was replaced. The brighter the string, the newer it is.' : 'Choose a string to log a new one.'}</p>`
      : html`<div class="pick"><${IconButton} icon="left" label="Next lower string" onClick=${() => step(-1)} /><div aria-live="polite"><h2>${stringLabel(chosen)}</h2><p>${replaced === undefined ? 'No replacement logged' : `Replaced ${ago(replaced, today)}, ${asShortDate(replaced, today)}`}</p></div><${IconButton} icon="right" label="Next higher string" onClick=${() => step(1)} /></div>
        <div class="buttons-row"><${Button} kind="plain" onClick=${() => go(at('care/new', { harp: profile.equipmentId, string: codeOf(chosen) }))}>Log a new ${codeOf(chosen)}<//>
          ${!list.includes(chosen) && html`<${Button} kind="plain" onClick=${() => setToBuy(asCodes([...list, chosen]))}>Add to strings to buy<//>`}</div>`}</div></div>`;
}

/** One row for each octave, from E down to F, with C red and F blue as they are on the harp. */
function StringPicker({ profile, chosen, onChange, error, hint = 'Choose each string you replaced' }) {
  const all = stringsOn(profile), wires = bassWires(profile), toggle = place => onChange(chosen.includes(place) ? chosen.filter(p => p !== place) : [...chosen, place]);
  return html`<div class="string-keys"><b class=${!chosen.length && error ? 'error' : ''} aria-live="polite">${chosen.length ? describeStrings(chosen) : error || hint}</b>
    ${[...groupBy(all, octaveOf)].map(([octave, places]) => html`<div role="group" aria-label=${`${octaveLabel(octave)} octave`} key=${octave}><small aria-hidden="true">${octaveLabel(octave)}</small>${[...'EDCBAGF'].map(letter => {
      const place = places.find(p => letterOf(p) === letter);
      return place === undefined ? html`<span></span>` : html`<button type="button" class=${cx(letter === 'C' && 'c', letter === 'F' && 'f', chosen.includes(place) && 'on')} aria-pressed=${chosen.includes(place)} aria-label=${stringLabel(place)} onClick=${() => toggle(place)}>${letter}</button>`;
    })}</div>`)}
    <div class="buttons-row">${wires.length > 0 && !wires.every(w => chosen.includes(w)) && html`<${Button} kind="plain" onClick=${() => onChange([...chosen, ...wires])}>All bass wires<//>`}${chosen.length > 0 && html`<${Button} kind="plain" onClick=${() => onChange([])}>Clear<//>`}</div></div>`;
}

/** The harp's type and strings. The first time, it also suggests reminders for work most harps need. */
export function HarpSetup({ id }) {
  const { data, today, finish } = useHarpy(), harp = data.harps().find(h => h.id === id), stored = harpProfile(data, id), [isNew] = useState(!stored), fresh = profile => ({ profile, jobs: usualJobs(profile, today), skipped: [] });
  const [{ profile, jobs, skipped }, edit] = useDraft(() => fresh(stored ?? newProfile(id)), stored);
  if (!harp) return html`<${Missing} />`;
  const set = change => edit({ profile: { ...profile, ...change } }), all = Array.from({ length: LOWEST_STRING + 1 }, (_, place) => place), change = (i, more) => edit({ jobs: jobs.map((j, n) => (n === i ? { ...j, ...more } : j)) });
  // The shopping list may have changed since this form opened, and isn't on it.
  const save = () => finish(s => { const { toBuy, ...rest } = profile; s.put('harp_profiles', { ...rest, otherType: ownWords(profile.type === 'OTHER', profile.otherType) }); if (isNew) jobs.filter(j => !skipped.includes(j.title)).forEach(j => s.put('care_jobs', j)); }, null, `harp/${id}`);
  return html`<${Screen} title=${nameOf(harp)} back=${`harp/${id}`} save=${{ label: isNew ? 'Start care log' : 'Save', run: save }}>
    <${SectionTitle}>Type and strings<//>
    <${Chips} label="Type of harp" value=${profile.type} choices=${HARP_TYPES} onChange=${type => edit(fresh(withHarpType(profile, type)))} />
    ${profile.type === 'OTHER' && html`<${OtherField} label="What kind of harp" value=${profile.otherType} onChange=${otherType => set({ otherType })} past=${pastHarpTypes(data)} otherwise=${HARP_TYPES.OTHER} example="a wire-strung harp" />`}
    <${Choice} label="Highest string" value=${profile.topString} choices=${all.filter(p => p <= profile.bottomString).map(p => [p, stringLabel(p)])} onChange=${topString => set({ topString })} />
    <${Choice} label="Lowest string" value=${profile.bottomString} choices=${all.filter(p => p >= profile.topString).map(p => [p, stringLabel(p)])} onChange=${bottomString => set({ bottomString })} />
    <${Quiet}>That’s ${stringsOn(profile).length} strings. Octaves are counted from the top, so middle C is 4th octave C.<//>
    ${isNew && html`<${SectionTitle}>Remind me about<//>${jobs.map((job, i) => { const on = !skipped.includes(job.title); return html`<${Switch} label=${job.title} help=${everyText(job.everyMonths)} on=${on} onChange=${yes => edit({ skipped: yes ? skipped.filter(t => t !== job.title) : [...skipped, job.title] })} />
      ${on && html`<${NumberIn} label="How often" suffix="months" least=${1} most=${240} value=${job.everyMonths} onChange=${everyMonths => change(i, { everyMonths })} /><${DateField} label="Last done" day=${job.countFrom} onChange=${countFrom => change(i, { countFrom })} />`}`; })}
      <${Quiet}>If you’re not sure when it was last done, leave today’s date. You can change these later or add your own.<//>`}<//>`;
}

const ENTRY = { jobId: null, kind: 'STRINGS', title: '', strings: '', doneBy: '', notes: '' };
/** Something done to a harp. A new one can start from a [job] that comes round, or a [string] on the drawing. */
export function EditCare({ id, harp: harpId, job: jobId, string = '' }) {
  const { data, today, finish, remove } = useHarpy(), stored = data.careEntries.find(e => e.id === id), harp = data.harps().find(h => h.id === (stored?.equipmentId ?? harpId)), profile = harp && harpProfile(data, harp.id);
  const jobs = harp ? data.careJobs.filter(j => j.equipmentId === harp.id) : [], asJob = job => ({ jobId: job.id, kind: job.kind, title: job.title, strings: job.strings });
  const [{ buy, cost, ...entry }, edit] = useDraft(() => { const job = jobs.find(j => j.id === jobId); return { buy: false, cost: false, ...(stored ?? { ...ENTRY, equipmentId: harp?.id, date: today, strings: asCodes(parseStrings(string)), ...(job && asJob(job)) }) }; }, stored), [tried, setTried] = useState(false);
  if (!profile || (id && !stored)) return html`<${Missing} />`;
  // An entry can outlive its job, and then it keeps its title.
  const job = jobs.find(j => j.id === entry.jobId && j.kind === entry.kind), work = job ? job.id : entry.jobId === null && ['STRINGS', 'REPAIR'].includes(entry.kind) ? entry.kind : 'OTHER';
  const pick = key => { if (key === work) return; const j = jobs.find(x => x.id === key); edit(j ? asJob(j) : { jobId: null, kind: key, title: '', strings: key === 'STRINGS' && entry.jobId === null ? entry.strings : '' }); };
  const chosen = parseStrings(entry.strings), named = work === 'REPAIR' || work === 'OTHER', noStrings = work === 'STRINGS' && !chosen.length, noTitle = named && !entry.title.trim(), helpers = careHelpers(data), problem = noStrings ? 'Choose at least one string' : noTitle ? 'Say what was done' : '';
  const save = () => {
    setTried(true);
    if (problem) return;
    const whole = { ...entry, title: entry.title.trim(), doneBy: entry.doneBy.trim(), notes: entry.notes.trim() };
    finish(s => { saveCare(s, whole); if (buy) s.put('harp_profiles', { equipmentId: harp.id, toBuy: asCodes([...parseStrings(profile.toBuy), ...chosen]) }); },
      cost ? at('expense/new', { category: entry.kind === 'STRINGS' ? 'STRINGS' : 'REPAIRS', supplier: whole.doneBy, date: entry.date }) : null, `harp/${harp.id}`);
  };
  return html`<${Screen} title=${id ? 'Edit entry' : 'Add to log'} back=${`harp/${harp.id}`} save=${{ label: 'Save', run: save, problem: tried && problem }}>
    <${SectionTitle}>What was done<//>
    <${Chips} label="What was done" value=${work} choices=${[['STRINGS', 'Strings replaced'], ...jobs.map(j => [j.id, j.title]), ['REPAIR', 'Repair'], ['OTHER', 'Something else']]} onChange=${pick} />
    ${named && html`<${Field} label=${work === 'REPAIR' ? 'What was repaired' : 'What was done'} value=${entry.title} onChange=${title => edit({ title })} error=${tried && noTitle && 'Say what was done'} />`}
    ${entry.kind === 'STRINGS' && html`<${StringPicker} profile=${profile} chosen=${chosen} onChange=${places => edit({ strings: asCodes(places) })} error=${tried && noStrings && 'Choose at least one string'} />`}
    <${DateField} label="Date" day=${entry.date} onChange=${date => edit({ date })} />${entry.date > today && html`<${Quiet}>This date hasn’t happened yet.<//>`}
    <${Field} label="Done by" capitals="words" value=${entry.doneBy} onChange=${doneBy => edit({ doneBy })} help="Leave empty if you did it yourself" />${!entry.doneBy.trim() && html`<${Suggestions} words=${helpers} onPick=${doneBy => edit({ doneBy })} />`}
    <${Field} label="Notes" lines=${3} value=${entry.notes} onChange=${notes => edit({ notes })} help=${entry.kind === 'STRINGS' && 'Such as the brand, gut or nylon, and the gauge'} />
    ${!id && html`${chosen.length > 0 && html`<${Switch} label="Add these to strings to buy" on=${buy} onChange=${on => edit({ buy: on })} help="If you used up your spares" />`}<${Switch} label="Add the cost to expenses" on=${cost} onChange=${on => edit({ cost: on })} help="Opens a new expense after you save" />`}
    ${id && html`<${DeleteButton} label="Delete entry" title="Delete this entry?" onDelete=${() => remove(`Harp care, ${careHeading(stored)}`, s => s.remove('care_entries', id), `harp/${harp.id}`)}>It will be removed from this harp’s log.${stored.jobId && ' When the job is next due will be worked out again.'} ${DELETED_NOTE}<//>`}<//>`;
}

/** A reminder for work that comes round again. */
export function EditCareJob({ id, harp: harpId }) {
  const { data, today, finish, remove } = useHarpy(), stored = data.careJobs.find(j => j.id === id), harp = data.harps().find(h => h.id === (stored?.equipmentId ?? harpId)), profile = harp && harpProfile(data, harp.id), [tried, setTried] = useState(false);
  const [job, edit] = useDraft(() => stored ?? { equipmentId: harp?.id, title: '', kind: 'REGULATION', everyMonths: 12, countFrom: today, bookedFor: null, strings: '' }, stored);
  if (!profile || (id && !stored)) return html`<${Missing} />`;
  const lastDone = stored ? jobStatus(data, stored, today).lastDone : null, noTitle = !job.title.trim();
  const save = () => { setTried(true); if (!noTitle) finish(s => s.put('care_jobs', { ...job, title: job.title.trim(), strings: job.kind === 'STRINGS' ? job.strings : '' }), null, `harp/${harp.id}`); };
  return html`<${Screen} title=${id ? 'Edit reminder' : 'New reminder'} back=${`harp/${harp.id}`} save=${{ label: 'Save', run: save, problem: tried && noTitle && 'Give the reminder a name' }}>
    <${Chips} label="Kind of work" value=${job.kind} choices=${CARE_KINDS} onChange=${kind => edit({ kind })} />
    <${Field} label="What needs doing" value=${job.title} onChange=${title => edit({ title })} error=${tried && noTitle && 'Give the reminder a name'} help="Such as Regulation, or New bass wires" />
    <${NumberIn} label="How often" suffix="months" least=${1} most=${240} value=${job.everyMonths} onChange=${everyMonths => edit({ everyMonths })} help=${everyText(job.everyMonths)} />
    ${lastDone === null ? html`<${DateField} label="Last done" day=${job.countFrom} onChange=${countFrom => edit({ countFrom })} />` : html`<${Quiet}>Last done ${ago(lastDone, today)}. To change that, edit the entry in the log.<//>`}
    <${SectionTitle}>Technician’s visit<//>
    <${Switch} label="It’s booked in" on=${job.bookedFor !== null} onChange=${on => edit({ bookedFor: on ? Math.max(today, stored?.bookedFor ?? today) : null })} help="The phone reminds you the day before instead" />
    ${job.bookedFor !== null && html`<${DateField} label="Date of the visit" day=${job.bookedFor} onChange=${bookedFor => edit({ bookedFor })} />`}
    ${job.kind === 'STRINGS' && html`<${SectionTitle}>Strings this replaces<//><${StringPicker} profile=${profile} chosen=${parseStrings(job.strings)} onChange=${places => edit({ strings: asCodes(places) })} hint="Choose any that are always replaced" />`}
    ${id && html`<${DeleteButton} label="Delete reminder" title="Delete this reminder?" onDelete=${() => remove(`Harp reminder, ${stored.title}`, s => s.remove('care_jobs', id), `harp/${harp.id}`)}>You won’t be told when it’s due. What you’ve already logged stays. ${DELETED_NOTE}<//>`}<//>`;
}
