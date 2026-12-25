/*
 * Setting up sync. The code is made here, and is the key to everything: whoever has it can read the
 * records, and the server never sees it. In a link it comes after the #, which browsers don't send.
 */
import { qrcode } from '../../lib/qrcode.js';
import { Button, Confirm, Fact, Field, Panel, Quiet, Row, Rows, Screen, SectionTitle, html, useCopy, useEffect, useHarpy, useMemo, useState } from '../ui.js';
import { asShortDate, asTime, count, dayOf, sum } from '../formats.js';
import { newCode, readCode, showCode } from '../crypt.js';
import { SyncProblem } from '../sync.js';
import { Harp } from '../harp.js';

const site = () => location.origin + location.pathname.replace(/index\.html$/, '');
const linkFor = code => `${site()}#/join/${code}`;
const onAndroid = /Android/.test(navigator.userAgent);
const inApp = code => `harpy://join/${location.host}/${code}`;

function Qr({ text }) {
  const path = useMemo(() => {
    const qr = qrcode(0, 'M');
    qr.addData(text);
    qr.make();
    const n = qr.getModuleCount(), on = [];
    for (let y = 0; y < n; y++) for (let x = 0; x < n; x++) if (qr.isDark(y, x)) on.push(`M${x} ${y}h1v1h-1z`);
    return { n, d: on.join('') };
  }, [text]);
  return html`<svg class="qr" viewBox=${`0 0 ${path.n} ${path.n}`} role="img" aria-label="Code to scan with the phone’s camera" shape-rendering="crispEdges"><path d=${path.d} fill="#17212B" /></svg>`;
}
/** Runs something slow that can fail with a SyncProblem, and keeps the words for it. */
function useTry() {
  const [busy, setBusy] = useState(false), [problem, setProblem] = useState('');
  return [async work => {
    setBusy(true); setProblem('');
    try { return await work(); } catch (e) { if (!(e instanceof SyncProblem)) console.error(e); setProblem(e instanceof SyncProblem ? e.message : 'That didn’t work. Try again.'); return false; } finally { setBusy(false); }
  }, busy, problem];
}
function EnterCode({ onJoin, busy }) {
  const [typed, setTyped] = useState(''), [tried, setTried] = useState(false), code = readCode(typed);
  return html`<${Field} label="Sync code" capitals="characters" value=${typed} onChange=${setTyped} help="24 letters and numbers. The dashes don’t matter." error=${tried && !code && 'That isn’t a whole sync code. Check it and try again.'} />
    <div class="buttons-row"><${Button} kind="main" disabled=${busy} onClick=${() => { setTried(true); if (code) onJoin(code); }}>${busy ? 'Connecting' : 'Connect'}<//></div>`;
}

/** The first time this browser opens Harpy, or when it was sent here by a link with a code in it. */
export function Start({ address, isNew }) {
  const { sync, go, store } = useHarpy(), [attempt, busy, problem] = useTry(), given = address.startsWith('join/') ? readCode(address.slice(5)) : null, [typing, setTyping] = useState(false);
  const join = code => attempt(async () => { await sync.start(code, { join: true }); go('home', { replace: true }); });
  const make = () => attempt(async () => { await sync.start(newCode()); go('devices', { replace: true }); });
  useEffect(() => { document.title = 'Harpy'; }, []);
  let inside;
  if (given && sync.code === given) inside = html`<h1>You’re already connected</h1><p class="start-words">This browser is in step with your other devices.</p><${Panel}>${onAndroid && html`<${Button} kind="main" href=${inApp(given)}>Connect the Harpy app<//>`}<${Button} href="#/home">Open Harpy here<//><//>`;
  else if (given && sync.code) inside = html`<h1>This browser has another Harpy</h1><p class="start-words">It is already connected with a different code. To change over, take Harpy off this browser first, under Phone and other devices.</p><${Panel}><${Button} href="#/devices">Phone and other devices<//><//>`;
  else if (given) inside = html`<h1>${onAndroid ? 'Connect this phone' : 'Connect this browser'}</h1>
    <p class="start-words">${onAndroid ? 'The Harpy app and the website will keep the same bookings, invoices and records.' : 'Your bookings, invoices and records will show here, and stay in step with your phone.'}</p>
    <${Panel}>${problem && html`<p class="error" role="alert">${problem}</p>`}
      ${onAndroid && html`<${Button} kind="main" href=${inApp(given)}>Connect the Harpy app<//><${Quiet}>If nothing happens, update the Harpy app first. You can also open Settings in the app, choose Website and sync, and type this code:<//><p class="code">${showCode(given)}</p>`}
      <${Button} kind=${onAndroid ? 'plain' : 'main'} disabled=${busy} onClick=${() => join(given)}>${busy ? 'Connecting' : onAndroid ? 'Use the website on this phone instead' : 'Connect'}<//>
      ${!isNew && html`<${Quiet}>What is already in this browser is added to the rest.<//>`}<//>`;
  else inside = html`<h1>Harpy on your computer</h1><p class="start-words">Bookings, invoices, music and tax records on a bigger screen, in step with the app on your phone.</p>
    <${Panel}>${problem && html`<p class="error" role="alert">${problem}</p>`}
      ${address.startsWith('join/') && html`<p class="error" role="alert">That link is missing part of its code. Scan it again, or type the code.</p>`}
      ${typing ? html`<${EnterCode} onJoin=${join} busy=${busy} /><${Button} kind="plain" onClick=${() => setTyping(false)}>Go back<//>` : html`
        <h3>First time here?</h3><p>Harpy makes a private code for you. Next you connect your phone with it, and your records come across.</p>
        <div class="buttons-row"><${Button} kind="main" disabled=${busy} onClick=${make}>${busy ? 'Setting up' : 'Set up sync'}<//></div>
        <h3>Already set up on another computer or phone?</h3><p>Use the code from there, so this one shows the same records.</p>
        <div class="buttons-row"><${Button} onClick=${() => setTyping(true)}>I have a code<//></div>`}<//>
    <${Quiet}>Everything is locked with your code before it leaves this computer, so only your own devices can read it.<//>`;
  return html`<main class="start"><div class="inner"><${Harp} /><div>${inside}</div></div></main>`;
}

const when = (ms, today) => { const d = new Date(ms), day = dayOf(d.getFullYear(), d.getMonth() + 1, d.getDate()), time = asTime(d.getHours() * 60 + d.getMinutes()); return day === today ? time : `${asShortDate(day, today)}, ${time}`; };
export function Devices() {
  const { data, today, sync, store } = useHarpy(), copy = useCopy(), [asking, setAsking] = useState(''), [attempt, busy, problem] = useTry(), [space, setSpace] = useState(null), { code } = sync, empty = !store.records().size;
  useEffect(() => { if (code) sync.space().then(({ files }) => setSpace(sum(files, f => f.bytes)), () => {}); }, [code]);
  // While waiting for the phone, look often.
  useEffect(() => { if (code && empty) { const t = setInterval(() => sync.now(), 4000); return () => clearInterval(t); } }, [code, empty]);
  const has = [[data.bookings, 'booking', 'bookings'], [data.clients, 'client', 'clients'], [data.invoices, 'invoice or quote', 'invoices and quotes']].map(([list, one, many]) => count(list.length, one, many));
  const forget = async () => { await store.forgetAll(); location.replace(site()); };
  if (!code) return html`<${Screen} title="Phone and other devices" back="settings">
    <p>This browser keeps its own records, and isn’t connected to a phone.</p>${problem && html`<p class="error" role="alert">${problem}</p>`}
    <${Panel}><h3>Start syncing</h3><p>Harpy makes a new code, and you connect your phone and other computers with it.</p><div class="buttons-row"><${Button} kind="main" disabled=${busy} onClick=${() => attempt(() => sync.start(newCode()))}>Set up sync<//></div><//>
    <${Panel}><h3>Use a code from another device</h3><${EnterCode} busy=${busy} onJoin=${c => attempt(() => sync.start(c, { join: true }))} /><//>
    <${Leave} ...${{ asking, setAsking, forget, code }} /><//>`;
  return html`<${Screen} title="Phone and other devices" back="settings">
    ${empty ? html`<${Panel}><h3>Waiting for your phone</h3><p>Connect the Harpy app with the code below. Its records show here a moment later, so you can leave this page open.</p><//>`
      : html`<${Panel}><${Fact} label="On this computer" value=${has.join(', ')} /><${Fact} label="Last synced" value=${sync.lastSynced ? when(sync.lastSynced, today) : 'Not yet'} />${space !== null && html`<${Fact} label="Photos and PDFs online" value=${`${Math.ceil(space / 100_000) / 10} MB`} />`}
        ${sync.problem && html`<p class="error" role="alert">${sync.problem.message}</p>`}<div class="buttons-row end"><${Button} icon="sync" kind="plain" disabled=${sync.state === 'busy'} onClick=${() => sync.now()}>${sync.state === 'busy' ? 'Syncing' : 'Sync now'}<//></div><//>`}
    <${SectionTitle}>${empty ? 'Connect your phone' : 'Connect another device'}<//>
    ${onAndroid && html`<${Panel}><p>Is the Harpy app on this phone? Connect it from here.</p><div class="buttons-row"><${Button} kind=${empty ? 'main' : undefined} href=${inApp(code)}>Connect the Harpy app<//></div><//>`}
    <${Panel}><div class="connect"><${Qr} text=${linkFor(code)} /><ol>
        <li>Point the phone’s camera at this square, and open the link it shows.</li><li>Choose <b>Connect the Harpy app</b>.</li><li>Leave Harpy open on the phone until it says it’s finished.</li></ol></div>
      <${Quiet}>Or type these in the Harpy app. A new phone asks when Harpy first opens, and later it’s in Settings, under Website and sync:<//>
      <${Fact} label="Website" value=${location.host} /><p class="code">${showCode(code)}</p>
      <div class="buttons-row"><${Button} icon="copy" onClick=${() => copy(showCode(code), 'Code copied')}>Copy the code<//><${Button} icon="link" onClick=${() => copy(linkFor(code), 'Link copied')}>Copy the link<//></div>
      <${Quiet}>For another computer, open the link there. Anyone with this code can see all of your records, so only share it with someone who helps run the business. Write it down somewhere safe too.<//><//>
    <${Leave} ...${{ asking, setAsking, forget, code }} />
    ${problem && html`<p class="error" role="alert">${problem}</p>`}
    ${asking === 'STOP' && html`<${Confirm} title="Stop syncing everywhere?" yes="Stop syncing" danger onClose=${() => setAsking('')} onYes=${() => { setAsking(''); attempt(async () => { await sync.close(); await store.remember({ code: null, seq: 0, syncedAt: 0 }); }); }}>
      The online copy is removed. This computer and your phone each keep the records they have now, and stop following each other. To sync again later, set it up with a new code.<//>`}<//>`;
}
function Leave({ asking, setAsking, forget, code }) {
  const { store } = useHarpy(), unsent = store.unsent().length;
  return html`<${SectionTitle}>Leaving<//><${Rows}>
      <${Row} title="Take Harpy off this browser" detail=${code ? 'For a computer you no longer use. Your phone and the online copy keep everything.' : 'Removes every record kept in this browser.'} onClick=${() => setAsking('FORGET')} />
      ${code && html`<${Row} title="Stop syncing everywhere" detail="Removes the online copy. Each device keeps its own records." onClick=${() => setAsking('STOP')} />`}<//>
    ${asking === 'FORGET' && html`<${Confirm} title="Take Harpy off this browser?" yes="Remove" danger onClose=${() => setAsking('')} onYes=${forget}>
      ${!code ? 'These records aren’t kept anywhere else, so they would be gone for good.' : unsent ? 'Some changes made here haven’t been sent yet, and they would be lost. Sync first if you want to keep them.' : 'Everything here has been sent, so nothing is lost. You can connect it again with your code.'}<//>`}`;
}
