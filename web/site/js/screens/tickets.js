/* How ticket sales and interest in a gig are going, website by website. The phone can fetch the numbers from Humanitix and Instagram, and any of them can be typed in here. */
import { Button, Field, Figure, FirstFew, FormDialog, MoneyField, Panel, Quiet, Row, Rows, Screen, SectionTitle, html, useFilledIn, useHarpy, useState } from '../ui.js';
import { asMoney, asRelativeDate, asShortDate, inSentence, sorted } from '../formats.js';
import { COUNT_SOURCES } from '../words.js';
import { LINKS, MEASURES, asCount, asNumber, change, countInWords, countsFrom, isEmptyCount, latest, webLink } from '../sums/gigs.js';
import { LinkField } from './demos.js';
import { Missing } from './missing.js';
import { GigLine } from './musicians.js';

const WHICH_LINK = { HUMANITIX: 'Your event’s page on Humanitix', FACEBOOK: 'Your Facebook event, or a post about the gig', INSTAGRAM: 'Your main post or reel about the gig' };
const WHERE_TO_LOOK = {
  HUMANITIX: 'They are on your event’s dashboard in Humanitix. Leave out any you don’t want.', FACEBOOK: 'They are on your event or post, under its insights. Leave out any you don’t want.',
  INSTAGRAM: 'They are under View insights on your post. Leave out any you don’t want.',
};

export function Tickets({ id }) {
  const { data, today } = useHarpy(), gig = data.gig(id), booking = gig && data.booking(gig.bookingId), [counting, setCounting] = useState(null), [linking, setLinking] = useState(null);
  if (!booking) return html`<${Missing} />`;
  const taken = latest(countsFrom(data, id, 'HUMANITIX'), 'takenCents');
  return html`<${Screen} title="Tickets and engagement" back=${`gig/${id}`}>
    <${GigLine} booking=${booking} />
    <${Quiet}>Harpy on your phone can keep the Humanitix and Instagram numbers up to date by itself, and they show here too. Connect them there, in Settings.<//>
    ${Object.keys(COUNT_SOURCES).map(source => html`<${Website} key=${source} ...${{ gig, source }} onLink=${() => setLinking(source)} onCount=${day => setCounting({ source, day })} />`)}
    ${taken !== null && booking.date <= today && html`<${SectionTitle}>Ticket money<//><${Rows}><${Row} title="Add it to your income" detail="Harpy only counts it once you do. Check the amount against what Humanitix paid you." href=${`#/other-income/new?cents=${taken}`} /><//>`}
    ${counting && html`<${CountDialog} ...${{ gig, ...counting }} onClose=${() => setCounting(null)} />`}
    ${linking && html`<${LinkDialog} ...${{ gig, source: linking }} onClose=${() => setLinking(null)} />`}<//>`;
}
function Website({ gig, source, onLink, onCount }) {
  const { data, today } = useHarpy(), name = COUNT_SOURCES[source], link = gig[LINKS[source]], counts = countsFrom(data, gig.id, source), known = MEASURES[source].filter(m => latest(counts, m.column) !== null), taken = latest(counts, 'takenCents'), doneToday = counts.some(c => c.day === today);
  return html`<${SectionTitle} action=${html`<${Button} kind="plain" onClick=${onLink}>${link.trim() ? 'Change link' : 'Add its link'}<//>`}>${name}<//>
    ${counts.length > 0 && html`<${Panel}><div class="figures">
        ${known.map(m => html`<${Figure} label=${html`${m.label}${change(counts, m.column, today) && html`<br />${change(counts, m.column, today)}`}`} value=${`${asNumber(latest(counts, m.column))}${m.column === 'sold' && gig.tickets > 0 ? ` of ${gig.tickets}` : ''}`} />`)}
        ${taken !== null && html`<${Figure} label="Ticket sales" value=${asMoney(taken)} />`}</div>
      ${known.length > 0 && html`<${Trend} counts=${counts} measure=${known[0]} />`}<//>`}
    <div class="buttons-row"><${Button} kind="plain" onClick=${() => onCount(today)}>${doneToday ? 'Change today’s numbers' : 'Add today’s numbers'}<//>${link.trim() && html`<${Button} kind="plain" icon="open" href=${link}>Open ${name}<//>`}</div>
    ${(counts.length > 1 || (counts.length > 0 && !doneToday)) && html`<${FirstFew} items=${counts} more=${`Show all ${counts.length} days`}>${c => html`<${Row} key=${c.day} title=${asRelativeDate(c.day, today)} detail=${countInWords(c)} onClick=${() => onCount(c.day)} />`}<//>`}`;
}
const POINTS_FOR_A_LINE = 3;
/** The website's main number over time. The days under it say the same in words. */
function Trend({ counts, measure: { column, label } }) {
  const { today } = useHarpy(), points = sorted(counts.filter(c => c[column] !== null), c => c.day), first = points[0], last = points.at(-1), high = Math.max(1, ...points.map(c => c[column]));
  if (points.length < POINTS_FOR_A_LINE) return null;
  const x = c => `${(100 * (c.day - first.day)) / (last.day - first.day)}%`, y = c => 66 - (58 * c[column]) / high, said = c => `${asNumber(c[column])} on ${asShortDate(c.day, today)}`;
  return html`<div class="trend"><small>${label} over time</small>
    <svg role="img" aria-label=${`${label} went from ${said(first)} to ${said(last)}`}><line class="floor" x1="0" x2="100%" y1="66" y2="66" />
      ${points.slice(1).map((c, i) => html`<line x1=${x(points[i])} y1=${y(points[i])} x2=${x(c)} y2=${y(c)} />`)}${points.map(c => html`<g><title>${said(c)}</title><circle class="touch" cx=${x(c)} cy=${y(c)} r="14" /><circle cx=${x(c)} cy=${y(c)} r="5" /></g>`)}</svg>
    <div><small>${asShortDate(first.day, today)}</small><small>${asShortDate(last.day, today)}</small></div></div>`;
}
/** What a website said on one [day]. */
function CountDialog({ gig, source, day, onClose }) {
  const { data, today, act, remove } = useHarpy(), counts = countsFrom(data, gig.id, source), stored = counts.find(c => c.day === day), before = counts.filter(c => c.day < day), name = COUNT_SOURCES[source];
  const [draft, set] = useFilledIn(() => stored ?? { gigId: gig.id, source, day, takenCents: null, ...Object.fromEntries(MEASURES[source].map(m => [m.column, null])) }, stored);
  return html`<${FormDialog} title=${`${name}, ${inSentence(day, today)}`} canSave=${!isEmptyCount(draft)} onSave=${() => { onClose(); act(s => s.put('gig_counts', draft)); }} onClose=${onClose}
      onDelete=${stored && (() => { onClose(); remove(`${name} numbers, ${asShortDate(day, today)}`, s => s.remove('gig_counts', stored.id)); })}>
    <${Quiet}>${WHERE_TO_LOOK[source]}<//>
    ${MEASURES[source].map(({ column, label }) => { const last = before.find(c => c[column] !== null); return html`<${Field} key=${column} label=${label} inputmode="numeric" value=${draft[column] === null ? '' : String(draft[column])} onChange=${typed => set({ [column]: asCount(typed) })} help=${last && `${asNumber(last[column])} on ${asShortDate(last.day, today)}`} />`; })}
    ${source === 'HUMANITIX' && html`<${MoneyField} label="Ticket sales" cents=${draft.takenCents ?? 0} onChange=${cents => set({ takenCents: cents > 0 ? cents : null })} />`}<//>`;
}
function LinkDialog({ gig, source, onClose }) {
  const { act } = useHarpy(), [link, setLink] = useState(gig[LINKS[source]]), [tried, setTried] = useState(false);
  const save = () => { setTried(true); const address = webLink(link); if (address !== null) { onClose(); act(s => s.put('gigs', { id: gig.id, [LINKS[source]]: address })); } };
  return html`<${FormDialog} title=${`${COUNT_SOURCES[source]} link`} onSave=${save} onClose=${onClose}><${LinkField} link=${link} onChange=${setLink} tried=${tried} help=${WHICH_LINK[source]} /><//>`;
}
