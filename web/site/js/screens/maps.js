/* Google Maps: the harpist's key to it, and the venue, address and travel that it fills in on a form. */
import { Button, Confirm, Field, FormDialog, Panel, Quiet, Row, Rows, Screen, SectionTitle, html, useEffect, useHarpy, useLayoutEffect, useRef, useState } from '../ui.js';
import { count, filled } from '../formats.js';
import { ADDRESSES, DRIVES, PAGES, PLACES, addressOf, asTrouble, check, driveFor, near, placeOnMap, placesLike } from '../maps.js';
import { NO_LOOKUP, answered, choose, differs, driveStart, driveWords, found, playedBefore, question, sameQuestion, takeGoogles, typedAddress } from '../sums/drives.js';
import { onOneLine } from '../sums/expenses.js';

/** How long someone stops typing before Harpy asks Google. Every question counts towards their limit. */
const PAUSE = 400;
/** Fewer letters than this could be anywhere. */
const FEWEST = 3;
/** For a link that opens beside a form, which would otherwise lose what was typed on it. */
const mapsPage = () => `${location.href.split('#')[0]}#/maps`;

/**
 * Looks up the place and the drive for the [booking] on a form. Without a key to Google Maps it leaves everything to the harpist.
 * [edit] is given what to do with the latest booking, because an answer may come after something else has changed. There may be no booking, if it was deleted.
 */
export function usePlaces(booking, needsDate, edit) {
  const { data } = useHarpy(), key = data.settings.mapsKey, start = driveStart(data), [, redraw] = useState(0);
  // [typing] is the field that suggestions are for, and [trouble] is why the address or the drive didn't come.
  const it = useRef({ lookup: NO_LOOKUP, typing: '', trouble: null, tries: 0, waiting: false, gaveUp: false }).current, put = more => { Object.assign(it, more); redraw(n => n + 1); };
  const change = step => edit(latest => {
    const { booking: next, lookup } = step({ booking: latest, lookup: it.lookup });
    if (lookup.choosing !== it.lookup.choosing || lookup.to !== it.lookup.to) it.trouble = null;
    it.lookup = lookup;
    return next;
  });
  const asking = () => (key && booking ? question({ booking, lookup: it.lookup }, start, needsDate) : null), isAnswered = asked => sameQuestion(asked, it.lookup.answer?.question);
  /** Whether an address or a drive is still on its way. */
  const busy = () => { const asked = asking(); return Boolean(key && !it.trouble && (it.lookup.choosing || (asked && !isAnswered(asked)))); };
  /** Puts an answer from Google on the form, unless the form has asked something else before it comes. */
  const wait = (answer, step) => {
    let left = false;
    answer.then(a => { if (!left) { it.trouble = null; change(form => step(form, a)); } }, e => { if (!left) put({ trouble: asTrouble(e) }); });
    return () => { left = true; };
  };
  const { choosing } = it.lookup, asked = asking();
  useEffect(() => (choosing && key ? wait(addressOf(key, choosing.id), found) : undefined), [choosing, key, it.tries]);
  useEffect(() => {
    if (!asked || isAnswered(asked)) return undefined;
    let leave;
    const pause = setTimeout(() => { leave = wait(driveFor(key, asked), (form, drive) => answered(form, { question: asked, drive })); }, PAUSE);
    return () => { clearTimeout(pause); leave?.(); };
  }, [JSON.stringify(asked), key, it.tries]);

  const type = (line, more, looked) => { if (line) it.typing = line; change(form => ({ booking: { ...form.booking, ...more }, lookup: { ...form.lookup, ...looked } })); };
  /** The harpist has finished with whatever they were typing. */
  const finish = () => { const was = it.typing; if (was) put({ typing: '' }); if (was === 'ADDRESS') change(typedAddress); };
  return {
    key, start, change, finish, busy: busy(), trouble: it.trouble, typing: it.typing, waiting: it.waiting, form: { booking, lookup: it.lookup },
    typeVenue: venue => type('VENUE', { venue }), typeAddress: address => type('ADDRESS', { address }, { choosing: null }),
    typeMinutes: travelMinutes => type('', { travelMinutes }, { ownMinutes: true }), typeKm: returnKmTenths => type('', { returnKmTenths }, { ownKm: true }),
    /** Back at the venue. Its suggestions are there for as long as it has no address. */
    look: () => { if (key && !it.lookup.choosing && !booking.address.trim()) put({ typing: 'VENUE' }); },
    pick: place => { const under = it.typing === 'ADDRESS'; it.typing = ''; change(form => choose(form, place, under)); },
    playedAt: past => { it.typing = ''; change(form => playedBefore(form, past)); },
    tryAgain: () => put({ trouble: null, tries: it.tries + 1 }),
    /** Another type of booking has its own usual travel, but it isn't further away. */
    keepTravel: changed => (it.lookup.answer?.drive ? { ...changed, travelMinutes: booking.travelMinutes } : changed),
    /** Whether the form can be saved now. If not, SaveWhenFound does it in a moment. Pressing save again doesn't wait any longer. */
    readyToSave() { finish(); const waiting = busy() && !it.waiting; put({ waiting }); return !waiting; },
    /** Ends the wait, and says whether what it was for has come. Saved without, a booking would have travel that nobody worked out. */
    arrived() { put({ waiting: false, gaveUp: Boolean(it.trouble) }); return !it.trouble; },
    /** Something to say above the button that saves. */
    saveProblem: it.gaveUp && it.trouble ? 'Google Maps didn’t fill in the travel. Check it, then press again to save.' : '',
  };
}
/** Saves once the look-ups that it was waiting for are done. */
export function SaveWhenFound({ places, save }) {
  useEffect(() => { if (places.waiting && !places.busy && places.arrived()) save(); }, [places.waiting, places.busy]);
  return null;
}
/** What the button that saves says while it waits. */
export const WAITING_LABEL = 'Waiting for Google Maps';

/** The venue and its address, which Google Maps fills in from what is typed. [children] go under the venue. */
export function PlaceFields({ places, venueHelp, children }) {
  const { key, typing, trouble, pick, finish, form: { booking, lookup } } = places, looking = lookup.choosing && places.busy;
  return html`<${PlaceField} label="Venue" capitals="words" value=${booking.venue} onChange=${places.typeVenue} help=${venueHelp} open=${typing === 'VENUE'} onPick=${pick} onLook=${places.look} onLeave=${finish}>${children}<//>
    ${!key && !booking.address.trim() && html`<${Button} kind="plain" href=${mapsPage()}>Connect Google Maps to fill in the address and travel<//>`}
    <${PlaceField} label="Address" lines=${2} capitals="words" value=${booking.address} onChange=${places.typeAddress} help=${looking && 'Looking up the address on Google Maps'} open=${typing === 'ADDRESS'} onPick=${pick} onLeave=${finish} />
    ${lookup.choosing && trouble && html`<${TroubleText} trouble=${trouble} onAgain=${places.tryAgain} />`}
    ${lookup.placeAddress && booking.address.includes(lookup.placeAddress) && html`<${Button} kind="plain" icon="place" href=${placeOnMap(filled([booking.venue, booking.address]).join(', '), lookup.place)}>See it on Google Maps<//>`}`;
}
/** What Google Maps says about the drive, beside the figures it filled in. It [offers] to work out one to an address that was there already. */
export function TravelNote({ places, offers = true }) {
  const [asking, setAsking] = useState(false), { change, form, form: { booking, lookup } } = places, ask = () => setAsking(true);
  if (!places.key || lookup.choosing) return null;
  let note;
  if (!lookup.to) note = offers && booking.address.trim() && places.typing !== 'ADDRESS' && html`<${Button} kind="plain" icon="car" onClick=${() => change(typedAddress)}>Work out the drive with Google Maps<//>`;
  else if (!places.start) note = html`<${Panel}><p>Harpy can work out the drive once it knows where you set off from.</p><div class="buttons-row"><${Button} onClick=${ask}>Add where you set off from<//></div><//>`;
  else if (places.trouble) note = html`<${TroubleText} trouble=${places.trouble} onAgain=${places.tryAgain} />`;
  else if (places.busy) note = html`<p class="quiet" role="status">Working out the drive with Google Maps</p>`;
  else note = html`<${Panel}><p role="status">${driveWords(lookup)}</p>
    <div class="buttons-row end">${differs(form) && html`<${Button} kind="plain" onClick=${() => change(takeGoogles)}>Use Google’s figures<//>`}<${Button} kind="plain" onClick=${ask}>Set off from somewhere else<//></div><//>`;
  return html`${note}${asking && html`<${StartDialog} onClose=${() => setAsking(false)} />`}`;
}
/** Asks where the harpist sets off from, for every drive from now on. */
function StartDialog({ onClose }) {
  const { data, act } = useHarpy(), key = data.settings.mapsKey, [address, setAddress] = useState(() => driveStart(data)), [typing, setTyping] = useState(false), [choosing, setChoosing] = useState(null), [trouble, setTrouble] = useState(null);
  useEffect(() => {
    if (!choosing) return undefined;
    let left = false;
    addressOf(key, choosing.id).then(a => { setAddress(was => (left ? was : a)); return null; }, asTrouble).then(t => { if (!left) { setTrouble(t); setChoosing(null); } });
    return () => { left = true; };
  }, [choosing]);
  return html`<${FormDialog} title="Where do you set off from?" onClose=${onClose} canSave=${!choosing} onSave=${() => { onClose(); act(s => s.put('settings', { id: 1, startAddress: onOneLine(address) })); }}>
    <p>Harpy works out every drive from here. It isn’t printed on your invoices.</p>
    <${PlaceField} label="Start address" lines=${2} capitals="words" value=${address} onChange=${a => { setAddress(a); setTyping(true); }} help=${choosing && 'Looking up the address on Google Maps'} open=${typing} onPick=${place => { setTyping(false); setChoosing(place); }} />
    ${trouble && html`<${TroubleText} trouble=${trouble} />`}<//>`;
}

const NOTHING = { list: [], nowhere: false, trouble: null };
/** A field that is typed in, with the places on Google Maps that match it while it is [open]. [children] go between the two. The arrow keys go down into the list, and Tab goes on to the next field, as they do on Google Maps itself. */
function PlaceField({ open, onPick, onLook, onLeave, children, ...field }) {
  const { data } = useHarpy(), key = data.settings.mapsKey, start = driveStart(data), text = open && key ? onOneLine(field.value) : '', box = useRef(), [{ list, nowhere, trouble }, setPlaces] = useState(NOTHING);
  useEffect(() => {
    setPlaces(was => (text.length < FEWEST ? NOTHING : { ...was, nowhere: false }));
    if (text.length < FEWEST) return undefined;
    let left = false;
    const pause = setTimeout(() => near(key, start).then(spot => placesLike(key, text, spot)).then(l => ({ ...NOTHING, list: l, nowhere: !l.length }), e => ({ ...NOTHING, trouble: asTrouble(e) })).then(now => { if (!left) setPlaces(now); }), PAUSE);
    return () => { left = true; clearTimeout(pause); };
  }, [text, key]);
  const shown = text ? list : [], typed = () => box.current.querySelector('input, textarea');
  // The list is over what comes next, so that nothing jumps, but a short window may end before it does. What they are typing stays in sight above all.
  useLayoutEffect(() => { if (shown.length) for (const it of [box.current.querySelector('.place-list'), typed()]) it.scrollIntoView({ block: 'nearest' }); }, [list, shown.length]);
  const pick = place => { typed().focus(); onPick(place); };
  const keys = e => {
    if (!shown.length) return;
    const stops = [typed(), ...box.current.querySelectorAll('.place-list button')], to = stops[stops.indexOf(document.activeElement) + { ArrowDown: 1, ArrowUp: -1 }[e.key]];
    if (to) { e.preventDefault(); to.focus(); } else if (e.key === 'Escape' && onLeave) { typed().focus(); onLeave(); }
  };
  return html`<div class="place-field" ref=${box} onKeyDown=${keys} onfocusin=${e => { if (e.target === typed() && !box.current.contains(e.relatedTarget)) onLook?.(); }} onfocusout=${e => { if (!box.current.contains(e.relatedTarget)) onLeave?.(); }}>
    <${Field} ...${field} />${children}<p class="unseen" role="status">${shown.length > 0 && `${count(shown.length, 'place', 'places')} on Google Maps. Press the down arrow to choose one.`}</p>
    ${text && nowhere && html`<p class="quiet" role="status">Google Maps doesn’t know a place like that. You can type the address yourself.</p>`}
    ${text && trouble && html`<${TroubleText} trouble=${trouble} />`}
    ${shown.length > 0 && html`<div class="place-list" role="group" aria-label="Places on Google Maps" onMouseDown=${e => e.preventDefault()}>
      ${shown.map(p => html`<button type="button" key=${p.id} tabindex="-1" onClick=${() => pick(p)}><b>${p.name}</b>${p.area && html`<small>${p.area}</small>`}</button>`)}<p translate="no">Google Maps</p></div>`}
  </div>`;
}
/** What went wrong, with what to do about it. */
const TroubleText = ({ trouble, onAgain }) => html`<div><p class="error" role="alert">${trouble.text}</p>${(onAgain || trouble.needsKey) && html`<div class="buttons-row">
  ${onAgain && html`<${Button} kind="plain" onClick=${onAgain}>Try again<//>`}${trouble.needsKey && html`<${Button} kind="plain" href=${mapsPage()}>Google Maps settings<//>`}</div>`}</div>`;

// The key

/** For the row in Settings. */
export const mapsSummary = data => (!data.settings.mapsKey ? 'Fills in a venue’s address and the travel for you' : driveStart(data) ? `Connected, setting off from ${driveStart(data)}` : 'Connected. Add where you set off from.');
const saveKey = (act, mapsKey) => act(s => s.put('settings', { id: 1, mapsKey }));
const Step = ({ href, label, children }) => html`<li><p>${children}</p>${href && html`<${Button} kind="plain" href=${href}>${label}<//>`}</li>`;
/** What is wrong, each with Google's page for putting it right. */
const PutRight = ({ troubles }) => troubles.map(t => html`<p>${t.text}</p>${t.page && html`<div class="buttons-row"><${Button} href=${t.page[0]}>${t.page[1]}<//></div>`}`);

/** Where the harpist gives Harpy a key to Google Maps, or takes it back. */
export function Maps() {
  const { data } = useHarpy(), [again, setAgain] = useState(false), connected = Boolean(data.settings.mapsKey);
  return html`<${Screen} title="Google Maps" back="settings">
    ${connected && !again ? html`<${Connected} onAgain=${() => setAgain(true)} />` : html`<${Connect} onConnected=${() => setAgain(false)} />`}
    ${connected && again && html`<${Button} kind="plain" onClick=${() => setAgain(false)}>Keep the key I have<//>`}
    <${Quiet}>Google gets the venues and addresses you type, where you set off from, and when you need to be there. It doesn’t get your clients’ names or what you charge. The key syncs to your phone, and isn’t in Harpy’s backups.<//><//>`;
}
/** From developers.google.com/maps/demo-key, checked in December 2026. */
function Connect({ onConnected }) {
  const { act } = useHarpy(), [key, setKey] = useState(''), [tried, setTried] = useState(false), [busy, setBusy] = useState(false), [troubles, setTroubles] = useState([]);
  const connect = async () => {
    const given = key.replace(/\s/g, '');
    setTried(true);
    if (!given) return;
    setBusy(true); setTroubles([]);
    const wrong = await check(given);
    setBusy(false); setTroubles(wrong);
    if (!wrong.length && (await saveKey(act, given)).done) onConnected();
  };
  return html`<p>Harpy can fill in a venue’s address and work out the drive there by itself. It asks Google Maps, and Google wants you to have a key of your own for that.</p>
    <${Panel}><ol class="steps">
      <${Step} href=${PAGES.DEMO} label="Open Google’s page">Open Google’s page and press “Get a Demo Key”. Sign in with your own Google account. You don’t need a card.<//>
      <${Step}>Agree to Google’s terms and copy the key, which is a long line of letters and numbers.<//><${Step}>Paste it below.<//></ol><//>
    ${troubles.length > 0 && html`<${Panel}><b class="error" role="alert">That didn’t work</b><${PutRight} troubles=${troubles} /><//>`}
    <${Field} label="Google Maps key" capitals="none" value=${key} onChange=${setKey} error=${tried && !key.trim() && 'Paste the key here.'} />
    <${Button} kind="main" disabled=${busy} onClick=${connect}>${busy ? 'Checking the key' : 'Connect Google Maps'}<//>
    <${Quiet}>It’s free, with up to 100 look-ups of each kind a day, and Google means it for trying things out. Once it’s connected, Harpy shows you how to keep it.<//>`;
}
/** From developers.google.com/maps/billing-and-pricing, checked in December 2026. */
function Connected({ onAgain }) {
  const { data, act } = useHarpy(), key = data.settings.mapsKey, [asking, setAsking] = useState(''), [checks, setChecks] = useState(0), [troubles, setTroubles] = useState(null), close = () => setAsking('');
  useEffect(() => { let left = false; setTroubles(null); check(key).then(t => { if (!left) setTroubles(t); }); return () => { left = true; }; }, [key, checks]);
  return html`<${Panel}><b class=${troubles?.length ? 'error' : ''} role="status">${!troubles ? 'Checking your key' : troubles.length ? 'Google Maps isn’t working' : 'Connected and working'}</b>
      ${troubles?.length > 0 && html`<${PutRight} troubles=${troubles} /><div class="buttons-row"><${Button} kind="plain" onClick=${() => setChecks(checks + 1)}>Check again<//></div>`}
      <p>On a new booking, type the venue and choose it from the list. Harpy fills in the address, the travel and the return trip.</p><//>
    <${Rows}><${Row} icon="home" title="Where you set off from" detail=${driveStart(data) || 'Harpy needs this to work out the drive'} onClick=${() => setAsking('START')} /><//>
    <${SectionTitle}>Keep it for good<//>
    <p>Google’s demo key is for trying things out. To use it for work, Google wants a billing account with a card. Harpy’s look-ups are free until you make more than 5,000 in a month, and with a limit it can’t come to that.</p>
    <${Panel}><ol class="steps">
      <${Step} href=${PAGES.KEEP} label="Add a billing account">Add a billing account to your key. Choose “Pay as you go”, which has no monthly fee. You don’t need a subscription.<//>
      <${Step} href=${PAGES.LIMITS} label="Open your limits">Set a limit of 100 requests a day on ${PLACES.label}, ${ADDRESSES.label} and ${DRIVES.label}.<//>
      <${Step} href=${PAGES.KEYS} label="Open your keys">Restrict the key to those three, so that it’s no use to anyone else. Application restrictions stay on None.<//></ol><//>
    <div class="buttons-row"><${Button} kind="plain" onClick=${onAgain}>Use another key<//><${Button} kind="danger plain" onClick=${() => setAsking('LEAVE')}>Disconnect Google Maps<//></div>
    ${asking === 'START' && html`<${StartDialog} onClose=${close} />`}
    ${asking === 'LEAVE' && html`<${Confirm} title="Disconnect Google Maps?" yes="Disconnect" danger onClose=${close} onYes=${() => { close(); saveKey(act, ''); }}>
      Harpy forgets the key, here and on your phone. The addresses and travel you have stay. To be sure nobody else can use the key, delete it on Google’s page too.<//>`}`;
}
