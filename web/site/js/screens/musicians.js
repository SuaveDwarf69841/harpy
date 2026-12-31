/* The people who play at the harpist's own gigs, who is on each one, and the sound gear that takes. */
import { Button, Chips, Choice, DeleteButton, Empty, Field, FirstFew, FormDialog, IconButton, Labelled, NumberIn, Panel, Quiet, Row, Rows, Screen, SectionTitle, html, useDraft, useFilledIn, useHarpy, useState } from '../ui.js';
import { asRelativeDate, asShortDate, filled, inSentence, sorted } from '../formats.js';
import { nextPlace, saveMusician } from '../actions.js';
import { SOUND_GEAR, gearMissing, gearOf, gearText, ownGear, playersWithNames, sameGear, techSpecs } from '../sums/gigs.js';
import { Missing } from './missing.js';
import { ContactButtons, DELETED_NOTE, MessageDialog } from './parts.js';

const linesOf = gear => gear.map(gearText).join('\n');

/** Everyone who plays at the harpist's gigs. */
export function Musicians() {
  const { data, go } = useHarpy();
  return html`<${Screen} title="Musicians" back="gigs" add=${{ label: 'Add musician', run: () => go('musician/new') }}>
    ${!data.musicians.length && html`<${Empty} title="No musicians yet">Add the people who play at your gigs, with what they play, the sound gear they bring and what they need from you.<//>`}
    <${Rows}>${data.musicians.map(m => html`<${Row} key=${m.id} title=${m.name} detail=${m.instruments} href=${`#/musician/${m.id}`} />`)}<//><//>`;
}

/** One musician: how to reach them, their sound gear, and the gigs they play at. */
export function Musician({ id }) {
  const { data, today } = useHarpy(), m = data.musician(id);
  if (!m) return html`<${Missing} />`;
  const gigs = sorted(data.gigMusicians.filter(p => p.musicianId === id).map(player => { const gig = data.gig(player.gigId); return { player, gig, booking: gig && data.booking(gig.bookingId) }; }).filter(g => g.booking), g => -g.booking.date);
  return html`<${Screen} title=${m.name} back="musicians" actions=${html`<${IconButton} icon="edit" label="Edit musician" href=${`#/musician/${id}/edit`} />`}>
    ${filled([m.instruments, m.notes]).length > 0 && html`<${Panel}><${Labelled} label="Plays">${m.instruments}<//><${Labelled} label="Notes">${m.notes}<//><//>`}
    <${SectionTitle}>Contact details<//>
    ${filled([m.phone, m.email]).length ? html`<${ContactButtons} client=${m} /><${Panel}><${Labelled} label="Phone">${m.phone}<//><${Labelled} label="Email">${m.email}<//><//>`
      : html`<${Quiet}>No phone number or email yet.<//><${Button} kind="plain" icon="add" href=${`#/musician/${id}/edit`}>Add contact details<//>`}
    <${SectionTitle}>Sound gear<//>
    ${data.gearOf(id).length ? html`<${Panel}><${Labelled} label="They need from you">${linesOf(gearOf(data, id, false)) || 'Nothing'}<//><${Labelled} label="They bring">${linesOf(gearOf(data, id, true)) || 'Nothing'}<//><//>`
      : html`<${Quiet}>Nothing listed yet. Add what they bring and what they need from you with the pencil above.<//>`}
    ${gigs.length > 0 && html`<${SectionTitle}>Gigs<//><${FirstFew} items=${gigs} more=${`Show all ${gigs.length} gigs`}>${({ player, gig, booking: b }) => html`
      <${Row} key=${gig.id} title=${data.titleOf(b)} detail=${!player.booked && 'Requested, not confirmed yet'} trailing=${asRelativeDate(b.date, today)} href=${`#/gig/${gig.id}`} />`}<//>`}<//>`;
}

const NEW_MUSICIAN = { name: '', instruments: '', phone: '', email: '', notes: '' };
/** With a [gig], a new musician goes straight on it. */
export function EditMusician({ id, gig }) {
  const { data, finish, remove } = useHarpy(), stored = data.musician(id), gearNow = () => (id ? data.gearOf(id) : []), [tried, setTried] = useState(false);
  const [draft, edit] = useDraft(() => ({ ...(stored ?? NEW_MUSICIAN), gear: gearNow() }), stored);
  if (id && !stored) return html`<${Missing} />`;
  const { gear, ...musician } = draft, back = id ? `musician/${id}` : gig ? `gig/${gig}/musicians` : 'musicians';
  const save = () => { setTried(true); if (musician.name.trim()) finish(s => saveMusician(s, musician, gear, gig), !id && !gig ? made => `musician/${made}` : null, back); };
  return html`<${Screen} title=${id ? 'Edit musician' : 'Add musician'} back=${back} save=${{ run: save, problem: tried && !musician.name.trim() && 'Add their name.' }}>
    <${Field} label="Name" capitals="words" value=${musician.name} onChange=${name => edit({ name })} error=${tried && !musician.name.trim() && 'Add their name.'} />
    <${Field} label="What they play" help="Such as fiddle and vocals" value=${musician.instruments} onChange=${instruments => edit({ instruments })} />
    <${SectionTitle}>Contact details<//>
    <${Field} label="Phone" type="tel" value=${musician.phone} onChange=${phone => edit({ phone })} />
    <${Field} label="Email" type="email" value=${musician.email} onChange=${email => edit({ email })} />
    <${GearSection} title="Sound gear they need from you" help="Harpy checks this against your list for each gig they play at." gear=${gear} brings=${0} onChange=${g => edit({ gear: g })} />
    <${GearSection} title="Sound gear they bring" gear=${gear} brings=${1} onChange=${g => edit({ gear: g })} />
    <${SectionTitle}>Notes<//>
    <${Field} label="Notes" lines=${3} value=${musician.notes} onChange=${notes => edit({ notes })} />
    ${id && html`<${DeleteButton} label="Delete musician" title=${`Delete ${stored.name}?`} onDelete=${() => remove(`Musician, ${stored.name}`, s => s.remove('musicians', id), 'musicians')}>${`They also come off every gig they were on. ${DELETED_NOTE}`}<//>`}<//>`;
}
function GearSection({ title, help, gear, brings, onChange }) {
  const [adding, setAdding] = useState(false);
  const add = ({ item, quantity }) => {
    const same = gear.find(g => Boolean(g.brings) === Boolean(brings) && sameGear(g.item, item));
    onChange(same ? gear.map(g => (g === same ? { ...g, quantity: g.quantity + quantity } : g)) : [...gear, { item, quantity, brings }]);
  };
  return html`<${SectionTitle}>${title}<//>${help && html`<${Quiet}>${help}<//>`}
    <${Rows}>${gear.filter(g => Boolean(g.brings) === Boolean(brings)).map(g => html`<div class="row"><span class="words"><b>${gearText(g)}</b></span><${IconButton} icon="close" label=${`Remove ${g.item}`} onClick=${() => onChange(gear.filter(x => x !== g))} /></div>`)}<//>
    <${Button} kind="plain" icon="add" onClick=${() => setAdding(true)}>${brings ? 'Add something they bring' : 'Add something they need'}<//>
    ${adding && html`<${GearDialog} title="Add sound gear" onClose=${() => setAdding(false)} onSave=${add} />`}`;
}

const OTHER_GEAR = 'Something else';
/** Chooses a piece of sound gear from a menu, or takes the harpist's own words for it, and how many. With [gear] it changes that one. */
function GearDialog({ title, gear, withSource, onSave, onClose, onDelete }) {
  const { data } = useHarpy(), menu = [...SOUND_GEAR, ...ownGear(data), OTHER_GEAR];
  const [draft, set] = useFilledIn(() => ({ chosen: gear ? menu.find(m => sameGear(m, gear.item)) ?? OTHER_GEAR : '', typed: '', quantity: gear?.quantity ?? 1, source: gear?.source ?? '' })), item = draft.chosen === OTHER_GEAR ? draft.typed.trim() : draft.chosen;
  return html`<${FormDialog} title=${title} save=${gear ? 'Save' : 'Add'} canSave=${item} onSave=${() => { onClose(); onSave({ item, quantity: draft.quantity, source: draft.source.trim() }); }} onClose=${onClose} onDelete=${onDelete}>
    <${Choice} label="Sound gear" value=${draft.chosen} choices=${[...(draft.chosen ? [] : [['', 'Choose from the list']]), ...menu.map(m => [m, m])]} onChange=${chosen => set({ chosen })} />
    ${draft.chosen === OTHER_GEAR && html`<${Field} label="What is it" value=${draft.typed} onChange=${typed => set({ typed })} />`}
    <${NumberIn} label="How many" least=${1} most=${99} value=${draft.quantity} onChange=${quantity => set({ quantity })} />
    ${withSource && html`<${Field} label="Where it’s coming from" help="Such as your own, hired, or the sound guy" value=${draft.source} onChange=${source => set({ source })} />`}<//>`;
}

/** The gig that a screen is about, under its title. */
export const GigLine = ({ booking }) => { const { data, today } = useHarpy(); return html`<${Quiet}>${data.titleOf(booking)}, ${asShortDate(booking.date, today)}<//>`; };

/** Whether a musician has only been asked, or has said yes. */
function Answer({ player, musician }) {
  const { act } = useHarpy();
  return html`<${Chips} label=${`Has ${musician.name} said yes?`} value=${player.booked ? 1 : 0} choices=${[[0, 'Requested'], [1, 'Confirmed']]} onChange=${booked => act(s => s.put('gig_musicians', { gigId: player.gigId, musicianId: musician.id, booked }))} />`;
}
/** Under "Book the musicians" on the to-do list: everyone who has been asked, what they said, and the way to their profiles. */
export function PlayersToBook({ gigId }) {
  const { data, act, go } = useHarpy(), players = playersWithNames(data, gigId), others = notPlaying(data, players), [chosen, setChosen] = useState(null), newOne = `musician/new?gig=${gigId}`;
  const add = () => { setChosen(null); act(s => chosen.forEach(musicianId => s.put('gig_musicians', { gigId, musicianId, booked: 0, demosSentOn: null }))); };
  return html`<div class="to-book">${players.map(({ player, musician: m }) => html`<div key=${m.id}>
      <a href=${`#/musician/${m.id}`}><b>${m.name}</b>${m.instruments.trim() && html`<span class="quiet">${m.instruments}</span>`}</a><${Answer} ...${{ player, musician: m }} /></div>`)}
    <${Button} kind="plain" icon="add" onClick=${() => (others.length ? setChosen([]) : go(newOne))}>${players.length ? 'Add another musician' : 'Choose musicians'}<//>
    ${chosen && html`<${FormDialog} title="Choose musicians" save="Add" canSave=${chosen.length} onSave=${add} onClose=${() => setChosen(null)}>
      <${Quiet}>They start as requested. Change them to confirmed once they say yes.<//>
      <${Rows}>${others.map(m => html`<label class="row" key=${m.id}><input class="tick" type="checkbox" checked=${chosen.includes(m.id)} onChange=${e => setChosen(e.target.checked ? [...chosen, m.id] : chosen.filter(c => c !== m.id))} />
        <span class="words"><b>${m.name}</b><span>${m.instruments}</span></span></label>`)}<//>
      <div><${Button} kind="plain" icon="add" onClick=${() => { setChosen(null); go(newOne); }}>New musician<//></div><//>`}</div>`;
}
const notPlaying = (data, players) => { const on = new Set(players.map(p => p.musician.id)); return data.musicians.filter(m => !on.has(m.id)); };

/** Who plays at a gig, and whether they have said yes. */
export function GigMusicians({ id }) {
  const { data, today, act, go, remove } = useHarpy(), gig = data.gig(id), booking = gig && data.booking(gig.bookingId);
  if (!booking) return html`<${Missing} />`;
  const players = playersWithNames(data, id), others = notPlaying(data, players), put = row => act(s => s.put('gig_musicians', row));
  return html`<${Screen} title="Musicians" back=${`gig/${id}`} add=${{ label: 'New musician', run: () => go(`musician/new?gig=${id}`) }}>
    <${GigLine} booking=${booking} />
    ${!players.length && html`<${Empty} title="Nobody is playing yet">${others.length ? 'Choose from your musicians below, or add someone new.' : 'Add the musicians you want at this gig. Harpy keeps their details for next time.'}<//>`}
    ${players.map(({ player, musician: m }) => html`<${Panel} key=${m.id}>
      <div class="removable"><div><h3>${m.name}</h3>${m.instruments.trim() && html`<${Quiet}>${m.instruments}<//>`}</div><${IconButton} icon="close" label=${`Take ${m.name} off this gig`} onClick=${() => remove(`Musician at a gig, ${m.name}`, s => s.remove('gig_musicians', player.id))} /></div>
      <${Answer} ...${{ player, musician: m }} />
      <${Labelled} label="Contact details">${filled([m.phone, m.email]).join('\n')}<//>
      <${Labelled} label="Needs from you">${linesOf(gearOf(data, m.id, false))}<//><${Labelled} label="Brings">${linesOf(gearOf(data, m.id, true))}<//>
      ${player.demosSentOn !== null && html`<${Quiet}>Demos sent ${inSentence(player.demosSentOn, today)}<//>`}
      <div class="buttons-row end"><${Button} kind="plain" href=${`#/musician/${m.id}`}>Their details<//></div><//>`)}
    ${others.length > 0 && html`<${SectionTitle}>Your other musicians<//><${Rows}>${others.map(m => html`<${Row} key=${m.id} icon="add" title=${m.name} detail=${filled([m.instruments, 'Add them to this gig']).join('\n')} onClick=${() => put({ gigId: id, musicianId: m.id, booked: 0, demosSentOn: null })} />`)}<//>`}<//>`;
}

/** The sound gear for a gig, checked against what its musicians need. */
export function Sound({ id }) {
  const { data, act, remove } = useHarpy(), gig = data.gig(id), booking = gig && data.booking(gig.bookingId), [open, setOpen] = useState(null), [sharing, setSharing] = useState(false);
  if (!booking) return html`<${Missing} />`;
  const list = data.gearFor(id), missing = gearMissing(data, id), players = playersWithNames(data, id), brought = players.map(p => [p.musician, gearOf(data, p.musician.id, true)]).filter(([, gear]) => gear.length), gear = open?.id && list.find(g => g.id === open.id);
  // One that is ready stays ready. The extra ones still have to be found.
  const addMissing = () => act(s => missing.forEach((need, i) => {
    const same = list.find(g => sameGear(g.item, need.item) && !g.ready);
    s.put('gig_gear', same ? { id: same.id, quantity: same.quantity + need.quantity } : { gigId: id, item: need.item, quantity: need.quantity, source: '', ready: 0, position: nextPlace(list) + i });
  }));
  const save = changed => act(s => s.put('gig_gear', gear ? { id: gear.id, ...changed } : { gigId: id, ready: 0, position: nextPlace(list), ...changed }));
  return html`<${Screen} title="Sound gear" back=${`gig/${id}`} add=${{ label: 'Add sound gear', run: () => setOpen({}) }} actions=${(list.length > 0 || players.length > 0) && html`<${IconButton} icon="send" label="Send tech specs" onClick=${() => setSharing(true)} />`}>
    <${GigLine} booking=${booking} />
    ${missing.length > 0 && html`<${Panel}><b>The musicians still need</b>${missing.map(n => html`<p>${gearText(n)}, for ${n.whose.join(' and ')}</p>`)}<div class="buttons-row end"><${Button} kind="plain" onClick=${addMissing}>Add to my list<//></div><//>`}
    ${list.length ? html`<${SectionTitle}>What you need there<//>` : html`<${Empty} title="Nothing on the list yet">Add the sound gear you need to have there, and tick each thing off once you know where it’s coming from.<//>`}
    <${Rows}>${list.map(g => html`<div class="row" key=${g.id}><input class="tick" type="checkbox" aria-label=${`Ready: ${g.item}`} checked=${Boolean(g.ready)} onChange=${e => act(s => s.put('gig_gear', { id: g.id, ready: e.target.checked ? 1 : 0 }))} />
      <button type="button" class="words" onClick=${() => setOpen(g)}><b>${gearText(g)}</b><span>${g.source.trim() || 'Where is it coming from?'}</span></button></div>`)}<//>
    ${brought.length > 0 && html`<${SectionTitle}>What the musicians bring<//><${Panel}>${brought.map(([m, theirs]) => html`<p>${m.name}: ${theirs.map(gearText).join(', ')}</p>`)}<//>`}
    ${!players.length && html`<${Button} kind="plain" href=${`#/gig/${id}/musicians`}>Add the musicians, to see what they need<//>`}
    ${open && (gear || !open.id) && html`<${GearDialog} key=${open.id} title=${gear ? 'Change sound gear' : 'Add sound gear'} gear=${gear} withSource onSave=${save} onClose=${() => setOpen(null)} onDelete=${gear && (() => { setOpen(null); remove(`Sound gear, ${gear.item}`, s => s.remove('gig_gear', gear.id)); })} />`}
    ${sharing && html`<${MessageDialog} title="Send the tech specs" subject=${`Tech specs for ${data.titleOf(booking)}`} message=${techSpecs(data, gig, booking)} onClose=${() => setSharing(false)} />`}<//>`;
}
