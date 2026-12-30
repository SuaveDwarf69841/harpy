/*
 * Starts the website: opens the records kept in this browser, keeps them in step with the phone, and
 * shows the screen named after the # in the address. Every screen is in screens/, and what they are
 * given is in the Harpy context below.
 */
import { html, render, useEffect, useMemo, useState } from '../lib/preact.js';
import { Store, InUse } from './store.js';
import { Sync } from './sync.js';
import { Data } from './data.js';
import { lower, minuteNow, todayNow, yearLabel } from './formats.js';
import { YearLocked, keepLockedYears } from './sums/tax.js';
import { Button, Confirm, Dialog, Harpy, Icon } from './ui.js';
import { Harp } from './harp.js';
import { ROUTES } from './routes.js';
import { Missing } from './screens/missing.js';
import { Start } from './screens/devices.js';

const store = new Store(), sync = new Sync(store);
store.check = (before, after) => keepLockedYears(dataOf(before), dataOf(after));
const dataOf = tables => Data.from(tables, t => store.one(t, tables));

const TABS = [['home', 'Home', 'home'], ['calendar', 'Calendar', 'calendar'], ['money', 'Money', 'money'], ['music', 'Music', 'music'], ['tax', 'Tax', 'tax']];
const PLACES = [['clients', 'Clients', 'people'], ['gigs', 'Originals Gigs', 'gig'], ['harps', 'Harps', 'care'], ['contracts', 'Contracts', 'contract'], ['expenses', 'Expenses', 'newExpense'], ['trips', 'Trip log', 'car'], ['search', 'Search', 'search'], ['settings', 'Settings', 'settings']];

/** "booking/abc/edit?x=1" as {screen, id, x, ...}. */
function find(address) {
  const [path, query = ''] = address.split('?'), parts = path.split('/').map(decodeURIComponent);
  for (const [pattern, screen] of Object.entries(ROUTES)) {
    const wanted = pattern.split('/');
    if (wanted.length !== parts.length || !wanted.every((w, i) => w.startsWith(':') || w === parts[i])) continue;
    return { screen, tab: parts[0], params: { ...Object.fromEntries(new URLSearchParams(query)), ...Object.fromEntries(wanted.map((w, i) => [w.slice(1), parts[i]]).filter((_, i) => wanted[i].startsWith(':'))) } };
  }
  return null;
}
const here = () => location.hash.replace(/^#\/?/, '') || 'home';
const depth = () => history.state?.depth ?? 0;
const scrolled = new Map();
history.scrollRestoration = 'manual';

function App() {
  const [, redraw] = useState(0), again = () => redraw(n => n + 1);
  const [address, setAddress] = useState(here), [toast, setToast] = useState(null), [locked, setLocked] = useState(null), [leaving, setLeaving] = useState(null);
  const keep = useMemo(() => ({ unsaved: false, address: here(), depth: depth(), returnTo: 0 }), []);

  const tools = useMemo(() => {
    const show = (to, top) => {
      Object.assign(keep, { address: to, depth: depth(), unsaved: false, returnTo: top });
      setAddress(to);
      setToast(t => (t?.undo ? t : null));
    };
    const move = (to, replace) => {
      scrolled.set(keep.address, scrollY);
      history[replace ? 'replaceState' : 'pushState']({ depth: replace ? keep.depth : keep.depth + 1 }, '', `#/${to}`);
      show(to, 0);
    };
    /** Does it now, or once someone has said that what they were filling in can go. */
    const free = go => (keep.unsaved ? setLeaving({ go }) : go());
    const go = (to, { replace = false } = {}) => free(() => move(to, replace));
    /** Changes the address without opening anything, so that coming back here later shows the same. */
    const settle = to => { keep.address = to; history.replaceState(history.state, '', `#/${to}`); };
    const goBack = parent => free(() => (keep.depth > 0 ? history.back() : move(parent || 'home', true)));
    const say = (text, undo = null) => setToast({ text, undo, id: Math.random() });
    async function act(work, said) {
      try {
        const change = await store.change(work);
        if (said) say(said, change);
        return { done: true, result: change.result };
      } catch (e) {
        if (e instanceof YearLocked) setLocked(e.year);
        else if (e instanceof InUse) say('Something else still belongs to this, so it can’t be deleted.');
        else { console.error(e); say('That couldn’t be saved. Try again.'); }
        return { done: false };
      }
    }
    return {
      show, go, goBack, settle, say, act, guard: unsaved => { keep.unsaved = unsaved; },
      /** Saves a form and leaves it, for [to] in its place or back to where it was opened from. */
      async finish(work, to, parent) {
        const { done, result } = await act(work);
        if (!done) return;
        keep.unsaved = false;
        const next = typeof to === 'function' ? to(result) : to;
        if (next) move(next, true); else goBack(parent);
      },
      /** Deletes something, with a moment to put it back. [steps] is how many screens there were about it. */
      async remove(label, work, to) {
        const { done } = await act(work, `Deleted ${lower(label)}`);
        if (done && to !== undefined) { keep.unsaved = false; move(to, true); }
      },
    };
  }, []);

  useEffect(() => {
    store.onChange(mine => { if (mine) sync.soon(); again(); });
    sync.addEventListener('state', again);
    sync.resume();
    const popped = () => {
      const to = here();
      if (to === keep.address) return;
      if (keep.unsaved) {
        // The browser has already gone back, so stay where we were until they have answered.
        const back = depth() < keep.depth;
        history.pushState({ depth: keep.depth }, '', `#/${keep.address}`);
        setLeaving({ go: () => { keep.unsaved = false; if (back) history.go(-1); else tools.go(to); } });
        return;
      }
      scrolled.set(keep.address, scrollY);
      tools.show(to, scrolled.get(to) ?? 0);
    };
    addEventListener('popstate', popped);
    addEventListener('beforeunload', e => { if (keep.unsaved) e.preventDefault(); });
    document.addEventListener('click', e => {
      const link = e.target.closest?.('a[href^="#/"]');
      if (!link || e.defaultPrevented || e.button || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
      e.preventDefault();
      const to = link.getAttribute('href').slice(2);
      if (to !== keep.address) tools.go(to);
    });
    // The day turns over, and the phone may have changed something.
    const tick = () => { if (!document.hidden) { again(); sync.soon(0); } };
    const clock = setInterval(tick, 20_000);
    document.addEventListener('visibilitychange', tick);
    addEventListener('online', tick);
    return () => clearInterval(clock);
  }, []);
  useEffect(() => { scrollTo(0, keep.returnTo); }, [address]);
  useEffect(() => { if (toast) { const t = setTimeout(() => setToast(null), toast.undo ? 9000 : 4000); return () => clearTimeout(t); } }, [toast]);

  const today = todayNow(), minute = minuteNow(), data = useMemo(() => dataOf(store.tables), [store.version, store.tables]);
  const value = { ...tools, data, today, minute, store, sync };
  const isNew = !store.meta.code && !store.records().size, found = find(address);
  let screen;
  if (isNew || address.startsWith('join/')) screen = html`<${Start} key=${address} address=${address} isNew=${isNew} />`;
  else screen = html`<${Frame} tab=${found?.tab ?? ''}>${found ? html`<${found.screen} key=${address} ...${found.params} />` : html`<${Missing} />`}<//>`;
  return html`<${Harpy.Provider} value=${value}>
    ${screen}
    ${toast && html`<div class="toast" role="status" key=${toast.id}>${toast.text}${toast.undo && html`<button onClick=${async () => { setToast(null); try { await store.undo(toast.undo); tools.say('Put back'); } catch { tools.say('That can’t be put back any more.'); } }}>Undo</button>`}</div>`}
    ${leaving && html`<${Confirm} title="Leave without saving?" yes="Leave" no="Keep editing" onClose=${() => setLeaving(null)} onYes=${() => { keep.unsaved = false; setLeaving(null); leaving.go(); }}>What you’ve changed here will be lost.<//>`}
    ${locked !== null && html`<${Dialog} title=${`${yearLabel(locked)} is locked`} onClose=${() => setLocked(null)} buttons=${html`<${Button} kind="main" onClick=${() => setLocked(null)}>OK<//>`}>
      <p>You’ve finished that financial year, and this would change its figures, so nothing was changed. If it has to, unlock the year first on the Tax tab, under Year-end checklist.</p><//>`}
  <//>`;
}

const SYNC_WORDS = { off: 'Not connected to a phone', busy: 'Syncing', ok: 'Up to date', offline: 'No connection', problem: 'Sync needs a look' };
function Frame({ tab, children }) {
  const link = ([to, label, icon], filled) => html`<a href=${`#/${to}`} aria-current=${tab === to ? 'page' : undefined}><${Icon} name=${filled && tab === to ? `${icon}On` : icon} />${label}</a>`;
  const bad = sync.state === 'problem' || sync.state === 'offline';
  return html`<div class="frame">
    <nav class="side" aria-label="Places">
      <div class="mark"><${Harp} strings=${9} still />Harpy</div>
      ${TABS.map(t => link(t, true))}<hr />${PLACES.map(p => link(p))}
      <span class="space"></span>
      <a class=${bad ? 'sync bad' : 'sync'} href="#/devices"><${Icon} name=${sync.state === 'busy' ? 'sync' : sync.state === 'ok' ? 'synced' : 'offline'} />${SYNC_WORDS[sync.state]}</a>
    </nav>
    <main>${children}</main>
    <nav class="tabs" aria-label="Tabs">${TABS.map(t => link(t, true))}</nav>
  </div>`;
}

try {
  await store.open();
  render(html`<${App} />`, document.getElementById('app'));
  navigator.storage?.persist?.();
} catch (e) {
  console.error(e);
  document.getElementById('app').textContent = 'Harpy can’t keep records in this browser. Private windows often don’t allow it, so try an ordinary one.';
}
// So that it opens without the internet. The worker missed everything this first page loaded, so it is told.
navigator.serviceWorker?.register('sw.js').then(() => navigator.serviceWorker.ready).then(({ active }) => {
  active.postMessage({ keep: [location.origin + location.pathname, ...performance.getEntriesByType('resource').map(r => r.name)] });
}).catch(() => {});
