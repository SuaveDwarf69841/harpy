/* Photos and PDFs: choosing one from this computer, making it small enough to keep, and showing it. */
import { Button, Quiet, html, useEffect, useHarpy, useRef, useState } from '../ui.js';

const MOST_BYTES = 40_000_000;

/** A kept file by its path on the phone. undefined while it is fetched, and null if it hasn't got here yet. */
export function useFile(path) {
  const { sync } = useHarpy(), [found, setFound] = useState();
  useEffect(() => {
    if (!path) { setFound(null); return; }
    let url = null, left = false;
    setFound(was => (was === null ? null : undefined));
    sync.file(path).then(blob => {
      if (left) return;
      url = blob && URL.createObjectURL(blob);
      setFound(blob && { blob, url });
    }, () => !left && setFound(null));
    return () => { left = true; if (url) URL.revokeObjectURL(url); };
  // Look again after a sync, in case the phone has sent it since.
  }, [path, found === null && sync.lastSynced]);
  return found;
}
const picture = blob => new Promise((done, fail) => { const url = URL.createObjectURL(blob), img = new Image(); img.onload = () => done([img, url]); img.onerror = () => { URL.revokeObjectURL(url); fail(new Error('unreadable')); }; img.src = url; });
/** A copy of a picture no longer than [side] on its longest side, or null if this browser can't open it. */
export async function shrink(file, side, type, quality) {
  let img, url;
  try { [img, url] = await picture(file); } catch { return null; }
  const scale = Math.min(1, side / Math.max(img.naturalWidth, img.naturalHeight)), canvas = document.createElement('canvas');
  canvas.width = Math.max(1, Math.round(img.naturalWidth * scale));
  canvas.height = Math.max(1, Math.round(img.naturalHeight * scale));
  const ctx = canvas.getContext('2d');
  // A clear background would come out black in a JPEG.
  if (type === 'image/jpeg') { ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, canvas.width, canvas.height); }
  ctx.drawImage(img, 0, 0, canvas.width, canvas.height);
  URL.revokeObjectURL(url);
  return new Promise(done => canvas.toBlob(done, type, quality));
}
export const isPdf = file => file.type === 'application/pdf' || /\.pdf$/i.test(file.name ?? '');
/** What is wrong with a chosen file, or nothing. */
export const tooBig = file => (file.size > MOST_BYTES ? 'That file is too big. Try one under 40 MB.' : '');

/** Opens this computer's file chooser, and takes files dropped on it. */
export function PickFile({ label, accept, onFile, busy, hint, multiple }) {
  const box = useRef(), [over, setOver] = useState(false), take = async files => { for (const f of [...files].slice(0, multiple ? undefined : 1)) await onFile(f); };
  return html`<div class=${over ? 'drop over' : 'drop'} onDragOver=${e => { e.preventDefault(); setOver(true); }} onDragLeave=${() => setOver(false)} onDrop=${e => { e.preventDefault(); setOver(false); take(e.dataTransfer.files); }}>
    <${Button} icon="upload" disabled=${busy} onClick=${() => box.current.click()}>${busy ? 'Adding' : label}<//>${hint && html`<${Quiet}>${hint}<//>`}
    <input type="file" hidden ref=${box} accept=${accept} multiple=${multiple} aria-label=${label} onChange=${e => { take(e.target.files); e.target.value = ''; }} /></div>`;
}
/** A kept photo or PDF, or why it can't be seen yet. */
export function ShowFile({ path, label }) {
  const file = useFile(path);
  if (file === undefined) return html`<${Quiet}>Opening…<//>`;
  if (!file) return html`<${Quiet}>This file is still on the phone. It comes across the next time Harpy is open there.<//>`;
  return path.endsWith('.pdf')
    ? html`<iframe class="sheet" src=${file.url} title=${label}></iframe><div class="buttons-row"><${Button} icon="open" href=${file.url}>Open in a new tab<//></div>`
    : html`<a href=${file.url} target="_blank" rel="noopener"><img class="thumb" src=${file.url} alt=${label} /></a>`;
}
