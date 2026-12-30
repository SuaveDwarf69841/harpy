/* Recordings of the harpist's songs, kept in Harpy or linked to, and sending them to the musicians at a gig. */
import { Button, Dialog, Empty, Field, FormDialog, Icon, IconButton, Panel, Quiet, Rows, Screen, SectionTitle, html, useCopy, useFilledIn, useHarpy, useState } from '../ui.js';
import { filled, inSentence } from '../formats.js';
import { matchSong } from '../sums/music.js';
import { demoMessage, demosAt, playersWithNames, webLink } from '../sums/gigs.js';
import { PickFile, tooBig, useFile } from './files.js';
import { Missing } from './missing.js';
import { mailto } from './parts.js';
import { GigLine } from './musicians.js';

const NOT_HERE = 'This recording is still on the phone. It comes across the next time Harpy is open there.';
const endingOf = name => name.split('.').pop().toLowerCase();
const isRecording = file => file.type.startsWith('audio/') || /\.(mp3|m4a|aac|wav|flac|ogg|opus)$/i.test(file.name);

/** For a gig, the ones on its set list come first and can be sent to its musicians. */
export function Demos({ id }) {
  const { data, act, sync } = useHarpy(), gig = data.gig(id), booking = gig && data.booking(gig.bookingId), [busy, setBusy] = useState(false), [problem, setProblem] = useState(''), [open, setOpen] = useState(null), [sending, setSending] = useState(false);
  if (id && !booking) return html`<${Missing} />`;
  const here = gig && demosAt(data, gig), rest = data.demos.filter(d => !here?.ready.includes(d)), row = d => html`<${DemoRow} key=${d.id} demo=${d} onEdit=${() => setOpen(d)} />`, stored = open?.id && data.demos.find(d => d.id === open.id);
  const add = async file => {
    const wrong = isRecording(file) ? tooBig(file) : `${file.name} isn’t a recording. Choose an MP3 or another recording.`;
    setProblem(wrong);
    if (wrong) return;
    setBusy(true);
    try {
      const ending = /^[a-z0-9]{2,4}$/.test(endingOf(file.name)) ? endingOf(file.name) : 'mp3', title = file.name.replace(/\.[^.]*$/, '').replaceAll('_', ' ').trim(), name = await sync.addFile('demos', 'demo', ending, file);
      await act(s => s.put('demos', { songId: matchSong(data, title), title, file: name, link: '', notes: '' }));
    } finally { setBusy(false); }
  };
  return html`<${Screen} title="Demos" back=${id ? `gig/${id}` : 'gigs'}>
    ${booking && html`<${GigLine} booking=${booking} />`}
    <${PickFile} label="Add MP3s" accept="audio/*" multiple busy=${busy} hint="Or drop them here" onFile=${add} />
    ${problem && html`<p class="error" role="alert">${problem}</p>`}
    <div class="buttons-row"><${Button} icon="link" onClick=${() => setOpen({})}>Add a link<//>${data.demos.length > 0 && html`<${Button} kind="main" icon="send" onClick=${() => setSending(true)}>Send demos<//>`}</div>
    ${!data.demos.length && html`<${Empty} title="No demos yet">Add recordings of your songs, or links to them on SoundCloud, Dropbox or anywhere else. Then send them to your musicians from here.<//>`}
    ${here?.ready.length > 0 && html`<${SectionTitle}>On the set list<//><${Rows}>${here.ready.map(row)}<//>`}
    ${here?.toMake.length > 0 && html`<${SectionTitle}>Still to make<//><${Panel}>${here.toMake.map(t => html`<p>${t}</p>`)}<//>`}
    ${rest.length > 0 && html`${gig && html`<${SectionTitle}>Other demos<//>`}<${Rows}>${rest.map(row)}<//>`}
    ${open && (stored || !open.id) && html`<${DemoDialog} key=${open.id} stored=${stored} onClose=${() => setOpen(null)} />`}
    ${sending && html`<${SendDialog} gig=${gig} booking=${booking} onClose=${() => setSending(false)} />`}<//>`;
}
/** On a song's own page, to play them from there. */
export function SongDemos({ song }) {
  const { data } = useHarpy(), demos = data.demosOf(song.id), [open, setOpen] = useState(null), stored = demos.find(d => d.id === open);
  return demos.length > 0 && html`<${SectionTitle}>${demos.length === 1 ? 'Demo' : 'Demos'}<//><${Rows}>${demos.map(d => html`<${DemoRow} key=${d.id} demo=${d} onEdit=${() => setOpen(d.id)} />`)}<//>
    ${stored && html`<${DemoDialog} stored=${stored} onClose=${() => setOpen(null)} />`}`;
}
function DemoRow({ demo, onEdit }) {
  const [playing, setPlaying] = useState(false);
  return html`<div><div class="row"><span class="words"><b>${demo.title}</b><span>${filled([demo.file && 'Recording in Harpy', demo.link, demo.notes]).join('\n')}</span></span>
      ${demo.file && html`<${IconButton} icon=${playing ? 'close' : 'play'} label=${playing ? `Stop ${demo.title}` : `Play ${demo.title}`} onClick=${() => setPlaying(!playing)} />`}
      ${demo.link.trim() && html`<a class="round" href=${demo.link} target="_blank" rel="noopener" aria-label=${`Open the link to ${demo.title}`} title=${`Open the link to ${demo.title}`}><${Icon} name="open" /></a>`}
      <${IconButton} icon="edit" label=${`Edit ${demo.title}`} onClick=${onEdit} /></div>
    ${playing && html`<${Player} demo=${demo} />`}</div>`;
}
function Player({ demo }) {
  const file = useFile(`demos/${demo.file}`);
  if (file === undefined) return html`<${Quiet}>Opening…<//>`;
  return file ? html`<audio class="player" controls autoplay src=${file.url} aria-label=${demo.title}></audio>` : html`<${Quiet}>${NOT_HERE}<//>`;
}

const LINK_PROBLEM = 'That doesn’t look like a web address. Copy the link from the website and paste it here.';
/** A field for a web address that says when it isn't one. */
export const LinkField = ({ link, onChange, tried, help }) => html`<${Field} label="Link" type="url" value=${link} onChange=${onChange} help=${help} error=${tried && webLink(link) === null && LINK_PROBLEM} />`;

/** A new link, or any demo's title, link and notes. */
function DemoDialog({ stored, onClose }) {
  const { data, act, remove } = useHarpy(), [draft, set] = useFilledIn(() => ({ songId: null, title: '', file: null, link: '', notes: '', ...stored }), stored), [tried, setTried] = useState(false);
  // Without a recording, a link is all there is.
  const title = draft.title.trim(), link = webLink(draft.link), linkMissing = !draft.file && link === '', songId = matchSong(data, title, draft.songId);
  const save = () => { setTried(true); if (title && link !== null && !linkMissing) { onClose(); act(s => s.put('demos', { ...draft, title, link, notes: draft.notes.trim(), songId })); } };
  return html`<${FormDialog} title=${stored ? 'Edit demo' : 'Link to a demo'} onSave=${save} onClose=${onClose} onDelete=${stored && (() => { onClose(); remove(`Demo, ${stored.title}`, s => s.remove('demos', stored.id)); })}>
    <${Field} label="Song" capitals="words" autofocus=${!stored} value=${draft.title} onChange=${t => set({ title: t })} error=${tried && !title && 'Say which song it is.'} help=${title && (songId ? 'In your repertoire' : 'Not in your repertoire, so Harpy can’t match it to a set list')} />
    <${LinkField} link=${draft.link} onChange=${l => set({ link: l })} tried=${tried} help=${tried && linkMissing ? 'Paste the link to the recording.' : draft.file && 'Optional, because the recording is in Harpy'} />
    <${Field} label="Notes" lines=${2} help="Such as the key, or what to listen for" value=${draft.notes} onChange=${notes => set({ notes })} /><//>`;
}

/** Chooses which demos to send, and for a gig, who to. A web page can't attach a file to an email, so the recordings are saved to this computer first. */
function SendDialog({ gig, booking, onClose }) {
  const { data, today, act, sync, say } = useHarpy(), copy = useCopy(), players = gig ? playersWithNames(data, gig.id) : [], likely = gig ? demosAt(data, gig).ready : [];
  const [chosen, choose] = useState(() => (likely.length ? likely : data.demos).map(d => d.id)), [people, setPeople] = useState(() => players.filter(p => p.player.demosSentOn === null).map(p => p.musician.id)), [saving, setSaving] = useState(false);
  const demos = data.demos.filter(d => chosen.includes(d.id)), to = players.filter(p => people.includes(p.musician.id)), recordings = demos.filter(d => d.file), message = demoMessage(data, demos, gig), flip = (list, id) => (list.includes(id) ? list.filter(x => x !== id) : [...list, id]);
  // Harpy can't see whether it was sent, and it is easily put right on the gig's musicians.
  const sent = () => { if (to.length) act(s => to.forEach(({ player }) => s.put('gig_musicians', { gigId: player.gigId, musicianId: player.musicianId, demosSentOn: today }))); };
  const write = () => { location.href = mailto(to.map(p => p.musician.email.trim()).filter(Boolean), `Demos${booking ? ` for ${data.titleOf(booking)}` : ''}`, message); sent(); };
  const saveAll = async () => {
    setSaving(true);
    let missing = 0;
    for (const d of recordings) {
      const blob = await sync.file(`demos/${d.file}`);
      if (!blob) { missing++; continue; }
      const url = URL.createObjectURL(blob), a = Object.assign(document.createElement('a'), { href: url, download: `${d.title.replace(/[\\/:*?"<>|]/g, ' ').trim() || 'Demo'}.${endingOf(d.file)}` });
      a.click();
      setTimeout(() => URL.revokeObjectURL(url), 60_000);
    }
    setSaving(false);
    if (missing) say(missing === 1 ? NOT_HERE : `${missing} recordings are still on the phone. They come across the next time Harpy is open there.`);
  };
  const tick = (label, detail, on, onChange) => html`<label class="row"><input class="tick" type="checkbox" checked=${on} onChange=${onChange} /><span class="words"><b>${label}</b><span>${detail}</span></span></label>`;
  return html`<${Dialog} title="Send demos" onClose=${onClose} buttons=${html`<${Button} kind="plain" onClick=${onClose}>Close<//><${Button} icon="copy" disabled=${!demos.length} onClick=${async () => { if (await copy(message, 'Message copied')) sent(); }}>Copy the message<//>
    <${Button} kind="main" icon="mail" disabled=${!demos.length} onClick=${write}>Write the email<//>`}>
    ${players.length > 0 && html`<h3>Who to</h3><${Rows}>${players.map(({ player, musician: m }) => tick(m.name, player.demosSentOn !== null ? `Sent ${inSentence(player.demosSentOn, today)}` : m.email.trim() || 'No email address yet', people.includes(m.id), () => setPeople(flip(people, m.id))))}<//>`}
    <h3>Which demos</h3><${Rows}>${data.demos.map(d => tick(d.title, d.file ? 'Recording' : 'Link', chosen.includes(d.id), () => choose(flip(chosen, d.id))))}<//>
    ${recordings.length > 0 && html`<${Panel}><p>${recordings.length === 1 ? 'A website can’t attach the recording for you. Save it to this computer, then add it to the email.' : 'A website can’t attach recordings for you. Save them to this computer, then add them to the email.'} Harpy on your phone does this by itself.</p>
      <div class="buttons-row"><${Button} icon="download" disabled=${saving} onClick=${saveAll}>${saving ? 'Saving' : recordings.length === 1 ? 'Save the recording' : `Save ${recordings.length} recordings`}<//></div><//>`}<//>`;
}
