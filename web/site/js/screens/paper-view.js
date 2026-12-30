/* Quotes, invoices, receipts and contracts as the pages a client gets: on the screen, and printed. */
import { render } from '../../lib/preact.js';
import { Button, Dialog, IconButton, Quiet, Screen, html, useEffect, useHarpy, useMemo, useState } from '../ui.js';
import { lower } from '../formats.js';
import { FACES, PAPER_HEIGHT, PAPER_WIDTH, fontOf, layOut } from '../paper.js';
import { paperName, paperSubject } from '../sums/documents.js';
import { MessageButtons } from './parts.js';
import { shrink, useFile } from './files.js';

const ink = document.createElement('canvas').getContext('2d');
function measure(text, face, size) {
  ink.font = fontOf(face, size);
  const { width, fontBoundingBoxAscent: ascent, fontBoundingBoxDescent: descent } = ink.measureText(text);
  return { width, ascent, descent };
}
let ready = false;
const loading = Promise.all(Object.keys(FACES).map(face => document.fonts.load(fontOf(face, 12)))).then(() => { ready = true; });

/** The saved logo as {url, width, height}. null without one, and undefined while it is fetched. */
export function useLogo(name) {
  const file = useFile(name && `brand/${name}`), [logo, setLogo] = useState();
  useEffect(() => {
    if (!file) { setLogo(file); return; }
    let left = false;
    // Kept inside the page, so that printing never has to wait for it.
    shrink(file.blob, 900, 'image/png').then(async blob => {
      const url = blob && await new Promise(done => { const reader = new FileReader(); reader.onload = () => done(reader.result); reader.readAsDataURL(blob); });
      if (!url) return !left && setLogo(null);
      const img = new Image();
      img.onload = () => !left && setLogo({ url, width: img.naturalWidth, height: img.naturalHeight });
      img.src = url;
    });
    return () => { left = true; };
  }, [file]);
  return name ? logo : null;
}
const ANCHORS = { start: 'start', middle: 'middle', end: 'end' };
function Shape({ s }) {
  if (s.kind === 'line') return html`<line x1=${s.x1} y1=${s.y1} x2=${s.x2} y2=${s.y2} stroke=${s.colour} stroke-width=${s.thick} />`;
  if (s.kind === 'rect') return html`<rect x=${s.x} y=${s.y} width=${s.width} height=${s.height} rx=${s.round} fill=${s.colour} />`;
  if (s.kind === 'image') return html`<image href=${s.url} x=${s.x} y=${s.y} width=${s.width} height=${s.height} />`;
  if (s.kind === 'signature') return html`<path d=${s.path} transform=${`translate(${s.x} ${s.y}) scale(${s.scale})`} fill="none" stroke=${s.colour} stroke-width="7" stroke-linecap="round" stroke-linejoin="round" />`;
  const [family, weight, slope] = FACES[s.face];
  return html`<text x=${s.x} y=${s.y} text-anchor=${ANCHORS[s.align]} fill=${s.colour} font-family=${family} font-weight=${weight} font-style=${slope} font-size=${s.size} style="white-space:pre">${s.text}</text>`;
}
const pagesOf = (paper, logo) => layOut(paper, measure, logo).map((shapes, i, all) => html`<svg class="page" viewBox=${`0 0 ${PAPER_WIDTH} ${PAPER_HEIGHT}`} role="img" aria-label=${`Page ${i + 1} of ${all.length}, ${paper.title} ${paper.number}`}>${shapes.map(s => html`<${Shape} s=${s} />`)}</svg>`);
/** The pages, just as they print. [few] is for the first one or so. */
export function Pages({ paper, logo, few }) {
  const [fonts, setFonts] = useState(ready);
  useEffect(() => { loading.then(() => setFonts(true)); }, []);
  // Not worked out again each time the clock ticks.
  const key = JSON.stringify(paper), pages = useMemo(() => (fonts && logo !== undefined ? pagesOf(paper, logo) : []), [key, logo, fonts]);
  return few ? pages.slice(0, few) : pages;
}
/** Opens the browser's print window, where any computer or phone can also save it as a PDF. */
export async function printPaper(paper, logo) {
  await loading;
  printThis(pagesOf(paper, logo ?? null), paperName(paper));
}
export function printThis(content, name, plain = false) {
  const box = document.getElementById('print'), before = document.title;
  render(null, box);
  render(html`${content}`, box);
  box.className = plain ? 'plain' : '';
  // Browsers offer the page's title as the name of the file.
  document.title = name;
  const back = () => { document.title = before; removeEventListener('afterprint', back); };
  addEventListener('afterprint', back);
  print();
}

/** Both halves of sending something: the PDF, and the message to go with it. [sent] is what to do once it has gone. */
export function SendDialog({ paper, client, to, message, note, sent, onClose, children }) {
  const { data } = useHarpy(), logo = useLogo(data.branding.logoFile);
  return html`<${Dialog} title=${client ? `Send to ${client.name}` : 'Send'} onClose=${onClose} buttons=${sent
    ? html`<${Button} kind="plain" onClick=${onClose}>Not yet<//><${Button} kind="main" onClick=${sent}>Yes, it’s sent<//>` : html`<${Button} kind="plain" onClick=${onClose}>Close<//>`}>
    <h3>1. Save the PDF</h3>
    <${Quiet}>In the print window, choose “Save as PDF” as the printer.<//>
    <div class="buttons-row"><${Button} icon="print" disabled=${logo === undefined} onClick=${() => printPaper(paper, logo)}>Save or print<//></div>
    <h3>2. Send it with a message</h3>
    <p class="words-only">${message}</p>
    <${MessageButtons} client=${client} to=${to} subject=${paperSubject(paper)} message=${message} />
    <${Quiet}>Add the PDF to the email before you send it.<//>${children}
    ${sent && html`<h3>Did you send it?</h3><${Quiet}>${note}<//>`}<//>`;
}
/** What the client will get. [toFix] is something that still has to be filled in. */
export function PaperScreen({ title, back, paper, toFix, actions, save }) {
  const { data } = useHarpy(), logo = useLogo(data.branding.logoFile);
  return html`<${Screen} title=${title} back=${back} save=${save} actions=${html`<${IconButton} icon="print" label="Save or print" onClick=${() => printPaper(paper, logo)} /><${IconButton} icon="palette" label="Change the look" href="#/branding" />${actions}`}>
    ${toFix && html`<p>Before you can save: ${lower(toFix)}.</p>`}
    <div class="pages"><${Pages} paper=${paper} logo=${logo} /></div><//>`;
}
