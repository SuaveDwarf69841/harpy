/* The repertoire, its sheet music, and the set list for each booking. */
import { Button, Chips, Confirm, Dialog, Empty, Fact, Field, FormDialog, IconButton, Labelled, NumberIn, Panel, Quiet, Row, Rows, Screen, SearchBox, SectionTitle, Suggestions, Switch, at, cx, html, useDraft, useFilledIn, useHarpy, useState } from '../ui.js';
import { asDuration, asRelativeDate, asShortDate, asTime, count, filled } from '../formats.js';
import { genreNames } from '../words.js';
import { nextPlace, reorder, saveSong } from '../actions.js';
import { playingMinutes, timeBlock } from '../sums/planning.js';
import { MOMENTS, TAG_GROUPS, asTitle, bookingsNeedingMusic, bookingsWith, cleanTags, earlierSetLists, matchSong, searchSongs, setListSummary, setListText, setListTotals, setListsToCopy, songCount, tagList, tagsInUse, titled } from '../sums/music.js';
import { Moves } from './booking.js';
import { SongDemos } from './demos.js';
import { PickFile, ShowFile, isPdf, shrink, tooBig } from './files.js';
import { Missing } from './missing.js';
import { DELETED_NOTE, MessageDialog } from './parts.js';
import { printThis } from './paper-view.js';

const DAY = 1440;
/** The longest side a photo of a page is kept at, the same as on the phone. */
const PAGE_SIDE = 2800;
let tab = 'songs', looking = { text: '', tags: [] };

/** Search and tags over a list of songs, each shown by [children]. */
function SongBrowser({ songs, look, onLook, onAdd, children: row }) {
  const found = searchSongs(songs, look.text, look.tags), narrowed = Boolean(look.text.trim() || look.tags.length), title = asTitle(look.text);
  const toggle = tag => onLook({ ...look, tags: look.tags.includes(tag) ? look.tags.filter(t => t !== tag) : [...look.tags, tag] });
  return html`<${SearchBox} hint="Search songs, composers, moods" value=${look.text} onChange=${text => onLook({ ...look, text })} />
    ${tagsInUse(songs).map(g => html`<${TagChips} key=${g.label} label=${g.label} options=${g.tags} chosen=${look.tags} onToggle=${toggle} />`)}
    ${narrowed && html`<div class="buttons-row"><b>${songCount(found.length)}</b><${Button} kind="plain" onClick=${() => onLook({ text: '', tags: [] })}>Clear filters<//></div>`}
    ${found.length ? html`<${Rows}>${found.map(row)}<//>` : html`<${Empty} title="No songs match" action=${title && !titled(songs, title).length && { label: `Add “${title}”`, run: () => onAdd(title) }}>Try fewer filters or a different word.<//>`}`;
}
const TagChips = ({ label, options, chosen, onToggle }) => options.length > 0 && html`<div class="tags"><small>${label}</small><div class="chips">${options.map(t => html`
  <button type="button" key=${t} aria-pressed=${chosen.includes(t)} class=${cx('chip', chosen.includes(t) && 'on')} onClick=${() => onToggle(t)}>${t}</button>`)}</div></div>`;
const songDetail = song => filled([song.composer, tagList(song).join(', ')]).join('\n');

export function Music() {
  const { data, today, go } = useHarpy(), [shown, setShown] = useState(tab), [look, setLook] = useState(looking);
  const show = t => { tab = t; setShown(t); }, onLook = l => { looking = l; setLook(l); }, ahead = bookingsNeedingMusic(data, today), earlier = earlierSetLists(data, today);
  const list = b => html`<${Row} key=${b.id} title=${data.titleOf(b)} detail=${setListSummary(data, b.id)} trailing=${asRelativeDate(b.date, today)} string=${b.type.toLowerCase()} href=${`#/set-list/${b.id}`} />`;
  return html`<${Screen} title="Music" add=${shown === 'songs' && data.songs.length > 0 && { label: 'Add song', run: () => go('song/new') }}>
    <${Chips} label="What to show" value=${shown} choices=${[['songs', 'Repertoire'], ['lists', 'Set lists']]} onChange=${show} />
    ${shown === 'songs' ? (!data.songs.length ? html`<${Empty} title="No songs yet" action=${{ label: 'Add song', run: () => go('song/new') }}>Add the pieces you play, with the moods and occasions they suit, and find them here.<//>`
      : html`<${SongBrowser} songs=${data.songs} look=${look} onLook=${onLook} onAdd=${title => go(at('song/new', { title }))}>${song => {
        const pages = data.sheetsFor(song.id).reduce((n, s) => n + s.pages, 0);
        return html`<${Row} key=${song.id} title=${song.title} detail=${songDetail(song)} trailing=${song.minutes > 0 && asDuration(song.minutes)} under=${pages > 0 && count(pages, 'page', 'pages')} href=${`#/song/${song.id}`} />`;
      }}<//>`)
      : !ahead.length && !earlier.length ? html`<${Empty} title="No set lists yet">Each booking has its own set list. Add a wedding, event or funeral to start one.<//>`
        : html`<${Rows}>${ahead.map(list)}<//>${earlier.length > 0 && html`<${SectionTitle}>Earlier<//><${Rows}>${earlier.map(list)}<//>`}`}<//>`;
}

export function Song({ id }) {
  const { data, today } = useHarpy(), song = data.song(id);
  if (!song) return html`<${Missing} />`;
  const lists = bookingsWith(data, id), tags = tagList(song);
  return html`<${Screen} title=${song.title} back="music" actions=${html`<${IconButton} icon="edit" label="Edit song" href=${`#/song/${id}/edit`} />`}>
    ${song.composer && html`<p class="lead-in">${song.composer}</p>`}
    ${tags.length > 0 && html`<${Quiet}>${tags.join(', ')}<//>`}
    ${(song.minutes > 0 || song.notes.trim()) && html`<${Panel}>${song.minutes > 0 && html`<${Fact} label="Length" value=${asDuration(song.minutes)} />`}<${Labelled} label="Playing notes">${song.notes}<//><//>`}
    <${Sheets} song=${song} /><${SongDemos} song=${song} />
    ${lists.length > 0 && html`<${SectionTitle}>On these set lists<//><${Rows}>${lists.map(b => html`<${Row} key=${b.id} title=${data.titleOf(b)} detail=${filled(data.setListFor(b.id).filter(i => i.songId === id).map(i => i.moment)).join(', ')} trailing=${asRelativeDate(b.date, today)}
      string=${b.type.toLowerCase()} href=${`#/set-list/${b.id}`} />`)}<//>`}<//>`;
}
/** The files the song is played from. They come up on the music stand in the phone app. */
function Sheets({ song }) {
  const { data, sync, act, remove } = useHarpy(), sheets = data.sheetsFor(song.id), [open, setOpen] = useState(null), [busy, setBusy] = useState(false), [problem, setProblem] = useState(''), [removing, setRemoving] = useState(null);
  const shown = open === null ? sheets[0]?.id : open;
  let page = 1;
  const add = async file => {
    setProblem(tooBig(file));
    if (tooBig(file)) return;
    setBusy(true);
    try {
      const pdf = isPdf(file), blob = pdf ? file : await shrink(file, PAGE_SIDE, 'image/jpeg', 0.85);
      if (!blob) { setProblem(`${file.name} can’t be opened. Try a PDF, JPEG or PNG.`); return; }
      const name = await sync.addFile('sheets', 'sheet', pdf ? 'pdf' : 'jpg', blob);
      await act(s => s.put('sheets', { songId: song.id, file: name, pages: 1, position: nextPlace(s.all('sheets').filter(x => x.songId === song.id)) }));
    } finally { setBusy(false); }
  };
  return html`<${SectionTitle}>Sheet music<//>
    ${!sheets.length && html`<${Quiet}>Add a PDF or photos of the pages here, then play from them on your phone or tablet.<//>`}
    <div class="rows">${sheets.map((sheet, i) => {
      const from = page, pdf = sheet.file.endsWith('.pdf');
      page += sheet.pages;
      return html`<div key=${sheet.id}><div class="row"><button type="button" class="words" aria-expanded=${shown === sheet.id} onClick=${() => setOpen(shown === sheet.id ? 0 : sheet.id)}><b>${sheet.pages === 1 ? (pdf ? `Part ${i + 1}` : `Page ${from}`) : `Pages ${from} to ${page - 1}`}</b><span>${pdf ? 'PDF' : 'Photo'}, ${shown === sheet.id ? 'hide' : 'show'}</span></button>
        <${Moves} rows=${sheets} i=${i} table="sheets" name="this sheet" /><${IconButton} icon="close" label="Remove this sheet" onClick=${() => setRemoving(sheet)} /></div>
        ${shown === sheet.id && html`<${ShowFile} path=${`sheets/${sheet.file}`} label=${`Sheet music for ${song.title}`} />`}</div>`;
    })}</div>
    <${PickFile} label="Add PDF or photos" accept="application/pdf,image/*" multiple busy=${busy} hint="Or drop them here" onFile=${add} />
    ${problem && html`<p class="error" role="alert">${problem}</p>`}
    ${removing && html`<${Confirm} title="Remove this sheet music?" yes="Remove" danger onClose=${() => setRemoving(null)} onYes=${() => { setRemoving(null); remove(`Sheet music, ${song.title}`, s => s.remove('sheets', removing.id)); }}>
      It will be deleted from Harpy, with anything you pencilled on it. Your original file isn’t touched. ${DELETED_NOTE}<//>`}`;
}

const NEW_SONG = { title: '', composer: '', tags: '', minutes: 0, notes: '' };
/** With a [booking], the new song goes straight on its set list. */
export function EditSong({ id, booking, title = '' }) {
  const { data, finish, remove } = useHarpy(), stored = data.song(id), [draft, edit] = useDraft(() => ({ ...(stored ?? { ...NEW_SONG, title }), own: '' }), stored), [tried, setTried] = useState(false), [asking, setAsking] = useState(false);
  if (id && !stored) return html`<${Missing} />`;
  const tags = cleanTags(tagList(draft)), setTags = list => edit({ tags: cleanTags(list).join(', ') }), toggle = t => setTags(tags.includes(t) ? tags.filter(x => x !== t) : [...tags, t]);
  const common = Object.values(TAG_GROUPS).flatMap(g => g.common), addOwn = () => edit({ tags: cleanTags([...tags, draft.own]).join(', '), own: '' });
  const twin = draft.title.trim() && titled(data.songs, draft.title).find(s => s.id !== id), lists = new Set(data.setListItems.filter(i => i.songId === id).map(i => i.bookingId)).size;
  const save = () => {
    setTried(true);
    if (!draft.title.trim()) return;
    const { own, ...song } = draft, whole = { ...song, title: song.title.trim(), composer: song.composer.trim(), notes: song.notes.trim(), tags: cleanTags([...tags, own]).join(', ') };
    finish(s => {
      const songId = saveSong(s, data, whole);
      if (booking) s.put('set_list_items', { bookingId: booking, songId, title: whole.title, moment: '', requestedByClient: 0, position: nextPlace(data.setListFor(booking)) });
      return songId;
    }, booking ? `set-list/${booking}` : !id ? songId => `song/${songId}` : null, id ? `song/${id}` : 'music');
  };
  return html`<${Screen} title=${id ? 'Edit song' : 'Add song'} back=${booking ? `set-list/${booking}` : id ? `song/${id}` : 'music'} save=${{ label: booking ? 'Add to set list' : 'Save song', run: save, problem: tried && !draft.title.trim() && 'Give the song a title' }}>
    <${Field} label="Title" capitals="words" value=${draft.title} onChange=${t => edit({ title: t })} error=${tried && !draft.title.trim() && 'Give the song a title'} help=${twin && `You already have this title${twin.composer.trim() ? `, by ${twin.composer}` : ''}`} />
    <${Field} label="Composer or artist" capitals="words" value=${draft.composer} onChange=${composer => edit({ composer })} />
    <${NumberIn} label="Length" suffix="min" most=${600} value=${draft.minutes} onChange=${minutes => edit({ minutes })} help="Used to add up set lists. Leave at 0 if you’re not sure." />
    ${Object.entries(TAG_GROUPS).map(([key, g]) => html`<${TagChips} key=${key} label=${g.label} options=${key === 'OWN' ? tags.filter(t => !common.includes(t)) : g.common} chosen=${tags} onToggle=${toggle} />`)}
    <form class="buttons-row" onSubmit=${e => { e.preventDefault(); addOwn(); }}><div style="flex: 1"><${Field} label="Add your own tag" value=${draft.own} onChange=${own => edit({ own })} /></div><button class="btn tonal" disabled=${!draft.own.trim()}>Add</button></form>
    <${Field} label="Notes" lines=${3} value=${draft.notes} onChange=${notes => edit({ notes })} help="Key, lever or pedal changes, where the music is kept" />
    ${id && html`<div><${Button} kind="danger plain" icon="delete" onClick=${() => setAsking(true)}>Delete song<//></div>`}
    ${asking && html`<${Confirm} title=${`Delete ${stored.title}?`} yes="Delete" danger onClose=${() => setAsking(false)} onYes=${() => { setAsking(false); remove(`Song, ${stored.title}`, s => s.remove('songs', id), 'music'); }}>
      It will be removed from your repertoire${data.sheetsFor(id).length ? ', with its sheet music.' : '.'}${lists === 1 ? ' The set list it is on will keep its title.' : lists > 1 ? ` The ${lists} set lists it is on will keep its title.` : ''} ${DELETED_NOTE}<//>`}<//>`;
}

/** What will be played at one booking, in order, with the client's requests. */
export function SetList({ id }) {
  const { data, today, act, go } = useHarpy(), booking = data.booking(id), [picking, setPicking] = useState(false), [open, setOpen] = useState(null), [copying, setCopying] = useState(false), [sharing, setSharing] = useState(false);
  if (!booking) return html`<${Missing} />`;
  const items = data.setListFor(id), totals = setListTotals(data, id), block = timeBlock(booking), others = setListsToCopy(data, id), hour = m => asTime(((m % DAY) + DAY) % DAY);
  const add = rows => act(s => rows.forEach((r, i) => s.put('set_list_items', { bookingId: id, songId: null, moment: '', requestedByClient: 0, ...r, position: nextPlace(items) + i })));
  const print = () => printThis(html`<h1>Set list for ${data.titleOf(booking)}</h1><p>${asShortDate(booking.date, today)}, ${hour(block.start)} to ${hour(block.end)}</p><ol>${items.map(i => { const song = data.song(i.songId); return html`<li><b>${i.title}</b>${song?.composer.trim() ? `, ${song.composer}` : ''}${i.moment.trim() ? ` (${i.moment})` : ''}${song?.notes.trim() ? html`<br /><small>${song.notes}</small>` : ''}</li>`; })}</ol>`, `Set list for ${data.titleOf(booking)}`, true);
  return html`<${Screen} title="Set list" back=${`booking/${id}`} actions=${items.length > 0 && html`<${IconButton} icon="print" label="Print set list" onClick=${print} /><${IconButton} icon="send" label="Send set list" onClick=${() => setSharing(true)} />`}>
    <${Rows}><${Row} title=${data.titleOf(booking)} detail=${`Play ${hour(block.start)} to ${hour(block.end)}${genreNames(booking) && `\nGenre requested: ${genreNames(booking)}`}`} trailing=${asRelativeDate(booking.date, today)} string=${booking.type.toLowerCase()} href=${`#/booking/${id}`} /><//>
    ${totals.songs > 0 && html`<${Panel}><${Fact} label="Music so far" value=${totals.minutes ? `${songCount(totals.songs)}, ${asDuration(totals.minutes)}` : songCount(totals.songs)} /><${Fact} label="Booked to play" value=${asDuration(playingMinutes(booking))} />
      ${totals.withoutLength > 0 && html`<${Quiet}>${totals.withoutLength === 1 ? '1 song has no length, so it isn’t counted in the time.' : `${totals.withoutLength} songs have no length, so they aren’t counted in the time.`}<//>`}<//>`}
    ${!items.length && html`<${Empty} title="Nothing on the set list yet" action=${others.length > 0 && { label: 'Copy another set list', run: () => setCopying(true) }}>Add songs from your repertoire, or what the client has asked for.<//>`}
    <div class="rows">${items.map((item, i) => { const song = data.song(item.songId); return html`<div class="row" key=${item.id}><span class="place">${i + 1}</span><button type="button" class="words" onClick=${() => setOpen(item)}><b>${item.title}</b>
      <span>${filled([item.moment, item.requestedByClient && 'Client request', song?.minutes > 0 && asDuration(song.minutes)]).join(' · ')}</span>${!song ? html`<span class="warning">Not in your repertoire</span>` : song.notes.trim() && html`<small>${song.notes}</small>`}</button>
      <${Moves} rows=${items} i=${i} table="set_list_items" name=${item.title} /></div>`; })}</div>
    <div class="buttons-row"><${Button} kind="main" icon="add" onClick=${() => (data.songs.length ? setPicking(true) : go(at('song/new', { booking: id })))}>Add songs<//><${Button} onClick=${() => setOpen({ title: '', moment: '', songId: null, requestedByClient: 1 })}>Client request<//></div>
    ${picking && html`<${SongPicker} booking=${id} onSet=${new Set(items.map(i => i.songId))} onClose=${() => setPicking(false)} onDone=${songs => { setPicking(false); add(songs.map(s => ({ songId: s.id, title: s.title }))); }} />`}
    ${open && html`<${ItemForm} booking=${booking} item=${open} onAdd=${row => add([row])} onClose=${() => setOpen(null)} />`}
    ${sharing && html`<${MessageDialog} title="Send the set list" client=${data.client(booking.clientId)} subject=${`Set list for ${data.titleOf(booking)}`} message=${setListText(data, booking)} onClose=${() => setSharing(false)} />`}
    ${copying && html`<${Dialog} title="Copy another set list" onClose=${() => setCopying(false)} buttons=${html`<${Button} kind="plain" onClick=${() => setCopying(false)}>Cancel<//>`}><${Rows}>${others.map(o => html`<${Row} key=${o.id} title=${data.titleOf(o)} detail=${setListSummary(data, o.id)}
      trailing=${asRelativeDate(o.date, today)} string=${o.type.toLowerCase()} onClick=${() => { setCopying(false); add(data.setListFor(o.id).map(i => ({ songId: i.songId, title: i.title, moment: i.moment }))); }} />`)}<//><//>`}<//>`;
}
/** The repertoire with tick boxes. Songs go on in the order they were ticked. */
function SongPicker({ booking, onSet, onDone, onClose }) {
  const { data, go } = useHarpy(), [ticked, setTicked] = useState([]), [look, setLook] = useState({ text: '', tags: [] }), toggle = id => setTicked(ticked.includes(id) ? ticked.filter(t => t !== id) : [...ticked, id]);
  return html`<${Dialog} wide title="Add songs" onClose=${onClose} buttons=${html`<${Button} kind="plain" class="first" onClick=${() => { onClose(); go(at('song/new', { booking })); }}>New song<//><${Button} kind="plain" onClick=${onClose}>Cancel<//>
    <${Button} kind="main" disabled=${!ticked.length} onClick=${() => onDone(ticked.map(id => data.song(id)).filter(Boolean))}>${ticked.length ? `Add ${songCount(ticked.length)}` : 'Add'}<//>`}>
    <${SongBrowser} songs=${data.songs} look=${look} onLook=${setLook} onAdd=${title => { onClose(); go(at('song/new', { booking, title })); }}>${song => html`<label class="row" key=${song.id}><input class="tick" type="checkbox" checked=${ticked.includes(song.id)} onChange=${() => toggle(song.id)} />
      <span class="words"><b>${song.title}</b><span>${songDetail(song)}</span>${onSet.has(song.id) && html`<small class="good">Already on this set list</small>`}</span></label>`}<//><//>`;
}
/** Adds a client request, or changes something already on the set list. */
function ItemForm({ booking, item, onAdd, onClose }) {
  const { data, act, go, remove } = useHarpy(), now = data.setListFor(booking.id).find(i => i.id === item.id), [draft, set] = useFilledIn(() => now ?? item, now), [tried, setTried] = useState(false), [removing, setRemoving] = useState(false), song = data.song(draft.songId);
  const cleaned = { ...draft, title: draft.title.trim(), moment: draft.moment.trim() }, like = song || draft.title.trim().length < 2 ? [] : searchSongs(data.songs, draft.title).slice(0, 4), named = s => filled([s.title, s.composer]).join(', ');
  const save = (then = () => {}) => {
    setTried(true);
    if (!cleaned.title) return;
    onClose();
    if (item.id) act(s => { s.put('set_list_items', cleaned); return then(s); }).then(({ done, result }) => done && result && go(result)); else onAdd(cleaned);
  };
  if (removing) return html`<${Confirm} title=${`Remove ${item.title}?`} yes="Remove" danger onClose=${() => setRemoving(false)} onYes=${() => { onClose(); remove(`From a set list, ${item.title}`, s => s.remove('set_list_items', item.id)); }}>It will come off this set list.${item.songId && ' It stays in your repertoire.'}<//>`;
  return html`<${Dialog} title=${item.id ? 'Change song' : 'Client request'} onClose=${onClose} buttons=${html`${item.id && html`<${Button} kind="danger plain" class="first" onClick=${() => setRemoving(true)}>Remove<//>`}<${Button} kind="plain" onClick=${onClose}>Cancel<//><${Button} kind="main" onClick=${() => save()}>${item.id ? 'Save' : 'Add request'}<//>`}>
    <${Field} label="Song" capitals="words" autofocus value=${draft.title} onChange=${title => set({ title, songId: matchSong(data, title, draft.songId) })} error=${tried && !cleaned.title && 'Say which song'} help=${cleaned.title && (!song ? 'Not in your repertoire' : `In your repertoire${song.composer.trim() ? `, by ${song.composer}` : ''}`)} />
    ${like.length > 0 && html`<div class="tags"><small>From your repertoire</small><${Suggestions} words=${like.map(named)} onPick=${w => { const s = like.find(x => named(x) === w); set({ title: s.title, songId: s.id }); }} /></div>`}
    <${Field} label="When to play it" value=${draft.moment} onChange=${moment => set({ moment })} />${!draft.moment.trim() && html`<${Suggestions} words=${MOMENTS[booking.type]} onPick=${moment => set({ moment })} />`}
    <${Switch} label="The client asked for it" on=${draft.requestedByClient} onChange=${on => set({ requestedByClient: on ? 1 : 0 })} />
    ${item.id && html`<${Rows}>${song ? html`<${Row} title="Open in repertoire" detail="Sheet music, length and playing notes" onClick=${() => save(() => `song/${song.id}`)} />`
      : html`<${Row} title="Add to repertoire" detail="Then add its sheet music, length and playing notes" onClick=${() => save(s => { const songId = s.put('songs', { ...NEW_SONG, title: cleaned.title }); s.put('set_list_items', { id: item.id, songId }); return `song/${songId}`; })} />`}<//>`}<//>`;
}
