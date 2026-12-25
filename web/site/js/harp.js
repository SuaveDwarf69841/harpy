/*
 * The gilded concert harp on the green cover, the same drawing as ui/HarpShape.kt on the phone, in
 * centimetres: 188 tall and 100 from pillar to back. Draw a finger or the mouse across to play it.
 * It is only there to be looked at, so a screen reader passes over it.
 */
import { html, useEffect, useMemo, useRef } from '../lib/preact.js';

const PILLAR = 'M6.6,20 L12.4,20 L13,158 L6,158 Z M3,3.6 C6,1.8 13,1.8 16,3.6 C16.2,8 13.6,11.5 12.8,18 L6.2,18 C5.4,11.5 2.8,8 3,3.6 Z M5.4,17.4 H13.6 C14.3,17.4 14.3,20.4 13.6,20.4 H5.4 C4.7,20.4 4.7,17.4 5.4,17.4 Z M5,156.4 H14 C14.7,156.4 14.7,159.4 14,159.4 H5 C4.3,159.4 4.3,156.4 5,156.4 Z M6,159 L13,159 C13.4,165 15.6,168.5 17.4,172 L1.6,172 C3.4,168.5 5.6,165 6,159 Z';
const BASE = 'M2.4,171.4 H40 C43,171.4 44.6,173 44.8,175.6 L45.6,182 H0.4 L1,172.8 C1.1,171.9 1.5,171.4 2.4,171.4 Z M2.5,181.5 H10 V185 C10,186 9.5,186.4 8.6,186.4 H4 C3,186.4 2.5,186 2.5,185 Z M36,181.5 H43.5 V185 C43.5,186 43,186.4 42,186.4 H37.4 C36.4,186.4 36,186 36,185 Z';
const BODY = 'M14,172 L87,52 L97.4,47 C98.6,52 97.6,56.5 95.6,61.5 C83,93 66,136 43.8,172 Z';
const SOUNDBOARD = 'M13.6,172 L86.2,53 C87.2,51.4 89.8,51 91,51.4 L19.6,172 Z';
const NECK = 'M11,11.5 C20,9.8 28.5,10.4 35.5,18.6 C43,28 47.5,46.5 57,54.6 C65,61 72.5,50.5 78.5,42.2 C84.5,34 95,32.6 98.2,40.2 C100.2,45.4 98.4,52.8 94,55 L86.4,53.4 C87,49.6 85.4,49.4 83.4,51.8 C76.5,60 70.5,68 61,66.8 C49,65.2 43.4,49 36.4,35.6 C31,25.4 22,23 11,24 Z';
/** The middle of the neck, which hides the ends of the strings: how far down it is, at places across. */
const NECK_LINE = [[16, 18], [24, 18.4], [30, 21], [36, 27.5], [42, 39], [48, 51], [54, 58.5], [60, 61.5], [66, 60], [72, 55], [78, 48], [84, 44]];
const FIRST = 17, LAST = 83;

/** Where string [i] of [count] starts and ends, counting from the longest, beside the pillar. */
export function stringLine(i, count) {
  const x = count < 2 ? (FIRST + LAST) / 2 : FIRST + ((LAST - FIRST) * i) / (count - 1), n = NECK_LINE.findIndex(([at]) => x <= at), [x1, y1] = NECK_LINE[n - 1], [x2, y2] = NECK_LINE[n];
  // Just inside the soundboard, which runs from the foot of the pillar up to the shoulder.
  return { x, top: y1 + ((y2 - y1) * (x - x1)) / (x2 - x1), end: 172 - ((x - 15) * (172 - 53)) / (87.7 - 15) };
}
let drawn = 0;
/** The frame, with [children] between the soundbox behind them and the neck in front. */
export function HarpFrame({ children, ...more }) {
  const id = useMemo(() => `harp${++drawn}`, []), sheen = html`<stop offset="0" stop-color="#EDD091" /><stop offset=".5" stop-color="#E2B75E" /><stop offset="1" stop-color="#AC853C" />`;
  return html`<svg class="harp" viewBox="-1 0 102 188" ...${more}>
    <defs>
      <linearGradient id=${`${id}neck`} gradientUnits="userSpaceOnUse" x1="10" y1="8" x2="98" y2="60">${sheen}</linearGradient>
      <linearGradient id=${`${id}base`} gradientUnits="userSpaceOnUse" x1="0" y1="171" x2="46" y2="187">${sheen}</linearGradient>
      <linearGradient id=${`${id}body`} gradientUnits="userSpaceOnUse" x1="30" y1="172" x2="98" y2="60"><stop offset="0" stop-color="#CAA04F" /><stop offset="1" stop-color="#906C2A" /></linearGradient>
      <linearGradient id=${`${id}pillar`} gradientUnits="userSpaceOnUse" x1="3" y1="0" x2="16" y2="0"><stop offset="0" stop-color="#C79E4D" /><stop offset=".35" stop-color="#EDD091" /><stop offset="1" stop-color="#BC9446" /></linearGradient>
    </defs>
    <path d=${BODY} fill=${`url(#${id}body)`} /><path d=${SOUNDBOARD} fill="#EDD091" />
    ${children}
    <path d=${NECK} fill=${`url(#${id}neck)`} /><path d=${BASE} fill=${`url(#${id}base)`} /><path d=${PILLAR} fill=${`url(#${id}pillar)`} />
  </svg>`;
}
const pathOf = ({ x, top, end }, bend) => `M${x},${top}Q${x + bend * 2},${(top + end) / 2} ${x},${end}`;

let greeted = false;
export function Harp({ strings = 26, still }) {
  const paths = useRef([]), sway = useRef(new Map()), frame = useRef(0), last = useRef(-1), lines = useMemo(() => [...Array(strings).keys()].map(i => stringLine(i, strings)), [strings]);
  /** Each string swings for about a second, and less each time. */
  const play = now => {
    for (const [i, { from, strength }] of sway.current) {
      const t = now - from, bend = t < 0 ? 0 : strength * 2.4 * Math.exp(-t / 260) * Math.cos(t / 17);
      if (t > 1500) sway.current.delete(i);
      paths.current[i]?.setAttribute('d', pathOf(lines[i], t > 1500 ? 0 : bend));
    }
    frame.current = sway.current.size ? requestAnimationFrame(play) : 0;
  };
  const pluck = (i, strength, wait = 0) => {
    sway.current.set(i, { from: performance.now() + wait, strength });
    frame.current ||= requestAnimationFrame(play);
  };
  useEffect(() => {
    // One sweep across the strings the first time it is seen.
    if (!still && !greeted && !matchMedia('(prefers-reduced-motion: reduce)').matches) for (let i = 0; i < strings; i++) pluck(i, 0.6, i * 18);
    greeted = true;
    return () => cancelAnimationFrame(frame.current);
  }, []);
  const over = e => {
    const box = e.currentTarget.getBoundingClientRect(), cm = ((e.clientX - box.left) / box.width) * 102 - 1, here = Math.min(strings - 1, Math.max(0, Math.round(((cm - FIRST) / (LAST - FIRST)) * (strings - 1))));
    // A quick hand skips strings, but a real one would sound them all.
    if (last.current < 0) pluck(here, 1);
    else for (let i = last.current; i !== here;) { i += Math.sign(here - i); pluck(i, 1); }
    last.current = here;
  };
  const hands = still ? {} : { onPointerEnter: over, onPointerMove: over, onPointerLeave: () => { last.current = -1; } };
  // Counting from the lowest string, which is a C, as on the real thing. Bass strings are thicker.
  return html`<${HarpFrame} aria-hidden="true" ...${hands}><g fill="none">${lines.map((l, i) => html`<path ref=${p => { paths.current[i] = p; }} d=${pathOf(l, 0)}
    stroke=${i % 7 === 0 ? 'var(--c-string)' : i % 7 === 3 ? 'var(--f-string)' : 'rgb(246 241 228 / .75)'} stroke-width=${Math.max(0.5, (0.95 - (0.45 * i) / strings) * (still ? 1.8 : 1))} />`)}</g><//>`;
}
