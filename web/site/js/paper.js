/*
 * Lays a paper from sums/documents.js out on A4 pages, the same four looks as
 * feature/paper/PaperPrinter.kt on the phone, so a quote looks the same whichever printed it. The
 * result is plain shapes in points, 72 to the inch, for screens/paper-view.js to draw on the screen
 * or send to the printer.
 */
import { filled } from './formats.js';
import { numbered } from './sums/documents.js';

export const PAPER_WIDTH = 595;
export const PAPER_HEIGHT = 842;
const MARGIN = 48, BOTTOM = PAPER_HEIGHT - 56, EDGE = PAPER_WIDTH - MARGIN, SIDEBAR = 158, SIDEBAR_PAD = 22;
const INK = '#17212B', FAINT = '#4B5865', LINE = '#CBD3DB', WHITE = '#FFFFFF', SPACING = 1.06;
const PAD = { width: 1000, height: 400 };

/** The phone keeps a colour as a signed number with its see-through part first. */
export const hex = colour => `#${(colour & 0xffffff).toString(16).padStart(6, '0').toUpperCase()}`;
export const asColour = text => (0xff000000 | parseInt(text.slice(1), 16)) | 0;
/** [colour] at [strength] over [base], solid because some printers handle see-through colours badly. */
export function mix(colour, base, strength) {
  const channel = at => Math.trunc(parseInt(colour.slice(at, at + 2), 16) * strength + parseInt(base.slice(at, at + 2), 16) * (1 - strength)).toString(16).padStart(2, '0');
  return `#${channel(1)}${channel(3)}${channel(5)}`.toUpperCase();
}

export const FACES = { sans: ['Harpy Sans', 400], sansBold: ['Harpy Sans', 700], serif: ['Harpy Serif', 700], serifItalic: ['Harpy Serif', 500, 'italic'] };
export const fontOf = (face, size) => { const [family, weight, slope = 'normal'] = FACES[face]; return `${slope} ${weight} ${size}px "${family}"`; };

/**
 * [measure] is (text, face, size) => {width, ascent, descent} in points, and [logo] is
 * {url, width, height} or null. Returns a list of pages, each a list of shapes.
 */
export function layOut(paper, measure, logo = null) {
  const { brand } = paper, { style } = brand, accent = hex(brand.colour), tint = mix(accent, WHITE, 0.09), strings = style === 'STRINGS', band = style === 'BAND', centred = style === 'CENTRED';
  const ink = (size, face = 'sans', colour = INK) => ({ size, face, colour });
  const body = ink(11.5), faint = ink(11.5, 'sans', FAINT), small = ink(10, 'sans', FAINT), label = ink(10, 'sansBold', accent), name = ink(15, 'sansBold'), total = ink(14, 'sansBold'), title = ink(27, 'sansBold', accent);
  const strong = ink(centred ? 13 : 12, centred ? 'serif' : 'sansBold', accent);
  const left = strings ? SIDEBAR + 26 : MARGIN, right = strings ? PAPER_WIDTH - 40 : EDGE, width = right - left, amountWidth = strings ? 70 : 80, descriptionWidth = width - 2 * amountWidth - (strings ? 34 : 42) - 10;
  const pages = [];
  let y = 0;

  const add = shape => pages.at(-1).push(shape);
  const line = (x1, y1, x2, y2, colour, thick) => add({ kind: 'line', x1, y1, x2, y2, colour, thick });
  const rect = (x, top, w, h, colour, round = 0) => add({ kind: 'rect', x, y: top, width: w, height: h, colour, round });
  const wide = (text, i) => measure(text, i.face, i.size).width;

  // Text
  /** Wrapped lines. One word that is too long for a line is broken. */
  function wrap(text, i, space) {
    return text.split('\n').flatMap(part => {
      const lines = [];
      let now = '';
      for (const word of part.split(/(?<= )(?! )/)) {
        if (wide((now + word).trimEnd(), i) <= space) { now += word; continue; }
        if (now.trim()) lines.push(now.trimEnd());
        now = word;
        while (wide(now.trimEnd(), i) > space && now.length > 1) {
          let fits = now.length - 1;
          while (fits > 1 && wide(now.slice(0, fits), i) > space) fits--;
          lines.push(now.slice(0, fits));
          now = now.slice(fits);
        }
      }
      return [...lines, now.trimEnd()];
    });
  }
  function lay(text, i, space) {
    const lines = wrap(text, i, space), { ascent, descent } = measure('x', i.face, i.size), step = (ascent + descent) * SPACING;
    return { lines, ink: i, ascent, step, height: step * (lines.length - 1) + ascent + descent };
  }
  function text(words, x, baseline, i, align = 'start') { if (words) add({ kind: 'text', text: words, x, y: baseline, ...i, align }); }
  function place(words, x, space, align = 'start') {
    const at = align === 'middle' ? x + space / 2 : align === 'end' ? x + space : x;
    words.lines.forEach((l, n) => text(l, at, y + words.ascent + n * words.step, words.ink, align));
    y += words.height;
  }
  const column = (words, i, x, space, align) => place(lay(words, i, space), x, space, align);
  /** Text ending at [end], on the line starting at [top]. */
  const ending = (words, i, end, top) => text(words, end, top + measure('x', i.face, i.size).ascent, i, 'end');
  /** Full-width text of any length, carried over to the next page line by line. */
  function flow(words, i) {
    const { lines, ascent, step, height } = lay(words, i, width), last = height - step * (lines.length - 1);
    lines.forEach((l, n) => {
      const tall = n === lines.length - 1 ? last : step;
      room(tall);
      text(l, left, y + ascent, i);
      y += tall;
    });
  }

  // Pages
  function newPage() {
    pages.push([]);
    y = MARGIN;
    if (strings) rect(0, 0, SIDEBAR, PAPER_HEIGHT, tint);
    if (pages.length === 1) return;
    if (strings) harpStrings(PAPER_HEIGHT * 0.25);
    if (band) rect(0, 0, PAPER_WIDTH, 14, accent);
    column(`${filled([paper.title, paper.number]).join(' ')}, page ${pages.length}`, small, left, width);
    y += 12;
  }
  const room = height => { if (y + height > BOTTOM) newPage(); };

  // Four ways to start the first page
  const headers = {
    /** Title and dates on the left, the business on the right. */
    CLASSIC() {
      const half = width / 2 - 10, other = left + half + 20;
      column(paper.title, title, left, half);
      y += 10;
      facts(left, half);
      const leftEnd = y;
      y = MARGIN + 4;
      picture(other, half, 62);
      business(other, half);
      y = Math.max(y, leftEnd) + 20;
      client(left, width);
      y += 12;
    },
    /** The business in white on a band of colour across the top. */
    BAND() {
      const titleWidth = 150, plate = logo ? 66 : 0;
      // As wide as the logo needs, so a long one isn't shrunk to a line.
      const plateWidth = logo ? Math.min(150, Math.max(plate - 12, ((plate - 12) * logo.width) / logo.height)) + 12 : 0;
      const textLeft = left + (logo ? plateWidth + 16 : 0), textWidth = right - titleWidth - 12 - textLeft;
      const nameLines = lay(brand.name || ' ', ink(24, 'sansBold', WHITE), textWidth), tagline = brand.tagline && lay(brand.tagline, ink(12, 'sans', mix(WHITE, accent, 0.88)), textWidth);
      const textHeight = nameLines.height + (tagline ? tagline.height : 0), content = Math.max(plate, textHeight), deep = content + 52;
      rect(0, 0, PAPER_WIDTH, deep, accent);
      if (logo) {
        // Logos often have a white background, so give every logo a white plate to sit on.
        const top = 26 + (content - plate) / 2, scale = Math.min((plateWidth - 12) / logo.width, (plate - 12) / logo.height), across = logo.width * scale, down = logo.height * scale;
        rect(left, top, plateWidth, plate, WHITE, 8);
        add({ kind: 'image', url: logo.url, x: left + (plateWidth - across) / 2, y: top + (plate - down) / 2, width: across, height: down });
      }
      y = 26 + (content - textHeight) / 2;
      const baseline = y + nameLines.ascent;
      place(nameLines, textLeft, textWidth);
      if (tagline) place(tagline, textLeft, textWidth);
      const titleLines = lay(paper.title, ink(22, 'sansBold', WHITE), titleWidth);
      y = baseline - titleLines.ascent;
      place(titleLines, right - titleWidth, titleWidth, 'end');
      y = deep + 22;
      const top = y;
      client(left, 168);
      let end = y;
      y = top;
      column('Details', label, left + 182, 170);
      facts(left + 182, 178);
      end = Math.max(end, y);
      if (brand.details.length) {
        y = top;
        column('From', label, left + 370, 129);
        brand.details.forEach(d => column(d, faint, left + 370, 129));
      }
      y = Math.max(end, y) + 18;
    },
    /** Everything on the centre line, with a serif for the names, like a wedding invitation. */
    CENTRED() {
      y = MARGIN - 8;
      picture(left, width, 72, true);
      if (brand.name) column(brand.name, ink(27, 'serif', accent), left, width, 'middle');
      if (brand.tagline) column(brand.tagline, ink(14, 'serifItalic', FAINT), left, width, 'middle');
      y += 5;
      if (brand.details.length) column(brand.details.map(d => d.replaceAll('\n', ' ')).join('  ·  '), small, left + 40, width - 80, 'middle');
      y += 12;
      const middle = left + width / 2;
      line(left, y, middle - 12, y, accent, 0.7);
      line(middle + 12, y, right, y, accent, 0.7);
      // Three strings between the lines, the middle one longest.
      for (const [dx, reach] of [[-4, 5], [0, 8], [4, 5]]) line(middle + dx, y - reach, middle + dx, y + reach, accent, 0.7);
      y += 16;
      column(paper.title, ink(20, 'serif'), left, width, 'middle');
      y += 14;
      const top = y;
      client(left, width / 2 - 20);
      const end = y;
      y = top;
      facts(left + width / 2 + 24, width / 2 - 24);
      y = Math.max(y, end) + 16;
    },
    /** The business and dates in a tinted column down the left, over a run of harp strings. */
    STRINGS() {
      const inner = SIDEBAR - 2 * SIDEBAR_PAD;
      picture(SIDEBAR_PAD, inner, 80);
      if (brand.name) column(brand.name, ink(17, 'sansBold', accent), SIDEBAR_PAD, inner);
      if (brand.tagline) column(brand.tagline, small, SIDEBAR_PAD, inner);
      y += 8;
      brand.details.forEach(d => column(d, small, SIDEBAR_PAD, inner));
      y += 16;
      numbered(paper).forEach(f => {
        column(f.label, label, SIDEBAR_PAD, inner);
        column(f.value, body, SIDEBAR_PAD, inner);
        y += 5;
      });
      harpStrings(y + 24);
      y = MARGIN - 4;
      column(paper.title, title, left, width);
      y += 14;
      client(left, width);
      y += 14;
    },
  };
  /** Strings shorten towards the treble, and as on a harp every C and F stands out. */
  function harpStrings(from) {
    const many = 12, gap = (SIDEBAR - 2 * SIDEBAR_PAD) / (many - 1), tallest = Math.min(PAPER_HEIGHT * 0.5, PAPER_HEIGHT - from);
    if (tallest < 60) return;
    for (let i = 0; i < many; i++) line(SIDEBAR_PAD + gap * i, PAPER_HEIGHT - tallest * (1 - 0.068 * i), SIDEBAR_PAD + gap * i, PAPER_HEIGHT, mix(accent, WHITE, i % 7 === 1 || i % 7 === 4 ? 0.75 : 0.28), 2 - 0.11 * i);
  }

  // Parts of a page
  function facts(x, space, list = numbered(paper)) {
    list.forEach(f => {
      const top = y;
      column(f.label, faint, x, 70);
      const end = y;
      y = top;
      column(f.value, body, x + 70, space - 70);
      y = Math.max(y, end);
    });
  }
  function business(x, space) {
    if (brand.name) column(brand.name, name, x, space);
    if (brand.tagline) column(brand.tagline, faint, x, space);
    brand.details.forEach(d => column(d, faint, x, space));
  }
  function client(x, space) {
    if (!paper.client.length) return;
    column('For', label, x, space);
    paper.client.forEach((l, i) => column(l, i ? faint : name, x, space));
  }
  function tableHead() {
    const i = band ? label : small, height = lay('Item', i, 100).height, inset = band ? 8 : 0;
    if (band) rect(left, y, width, height + 10, tint);
    const top = y + (band ? 5 : 0);
    y = top;
    column('Item', i, left + inset, descriptionWidth);
    ending('Qty', i, right - 2 * amountWidth, top);
    ending('Each', i, right - amountWidth, top);
    ending('Amount', i, right - inset, top);
    y += band ? 5 : 4;
    if (!band) line(left, y, right, y, LINE, 0.8);
    y += 7;
  }
  function table() {
    tableHead();
    const inset = band ? 8 : 0;
    paper.rows.forEach(row => {
      if (y + lay(row.description, body, descriptionWidth - inset).height + 14 > BOTTOM) { newPage(); tableHead(); }
      const top = y;
      column(row.description, body, left + inset, descriptionWidth - inset);
      ending(row.quantity, body, right - 2 * amountWidth, top);
      ending(row.each, body, right - amountWidth, top);
      ending(row.amount, body, right - inset, top);
      y += 6;
      line(left, y, right, y, LINE, 0.8);
      y += 8;
    });
  }
  function totals() {
    const last = paper.totals.findLastIndex(t => t.strong);
    paper.totals.forEach((f, n) => {
      // The amount that matters most is picked out in colour.
      const boxed = n === last && band, i = boxed ? ink(14, 'sansBold', WHITE) : n === last ? ink(14, 'sansBold', accent) : f.strong ? total : body, height = lay(f.label, i, 200).height + 4;
      room(height + (boxed ? 12 : 0));
      if (boxed) { rect(right - 252, y, 252, height + 8, accent, 5); y += 6; }
      const top = y;
      ending(f.value, i, right - (band ? 8 : 0), top);
      ending(f.label, i, right - amountWidth - 24, top);
      y = top + height + (boxed ? 4 : 0);
    });
  }
  function signatures() {
    const space = (width - 28) / 2, padHeight = (space * PAD.height) / PAD.width;
    room(padHeight + 92);
    y += 22;
    const top = y;
    let end = y;
    paper.signatures.forEach((signed, i) => {
      const x = left + i * (space + 28);
      y = top;
      column(signed.role, label, x, space);
      if (signed.strokes.length) add({ kind: 'signature', path: signaturePath(signed.strokes), x, y, scale: space / PAD.width, colour: INK });
      y += padHeight + 2;
      line(x, y, x + space, y, FAINT, 0.8);
      y += 4;
      column(signed.name.trim() || 'Name:', body, x, space);
      column(signed.note, small, x, space);
      end = Math.max(end, y);
    });
    y = end;
  }
  function picture(x, space, height, middle = false) {
    if (!logo) return;
    const scale = Math.min(space / logo.width, height / logo.height), across = logo.width * scale;
    add({ kind: 'image', url: logo.url, x: middle ? x + (space - across) / 2 : x, y, width: across, height: logo.height * scale });
    y += logo.height * scale + 8;
  }

  newPage();
  headers[style]();
  if (paper.occasion) { column(paper.occasion, body, left, width); y += paper.work.length ? 5 : 14; }
  if (paper.work.length) { facts(left, width, paper.work); y += 14; }
  if (paper.rows.length) table();
  totals();
  paper.sections.forEach(s => {
    // Keep a heading with the first lines under it.
    room(52);
    y += 11;
    if (s.heading) { column(s.heading, strong, left, width); y += 1; }
    flow(s.text, s.heading ? body : small);
  });
  if (paper.signatures.length) signatures();
  return pages;
}

/** Smooth lines through the points that a finger drew. */
export function signaturePath(strokes) {
  return strokes.map(dots => {
    const [[x, y]] = dots;
    if (dots.length === 1) return `M${x},${y}h0.1`;
    let path = `M${x},${y}`;
    for (let i = 1; i < dots.length; i++) {
      const [ax, ay] = dots[i - 1], [bx, by] = dots[i];
      path += `Q${ax},${ay} ${(ax + bx) / 2},${(ay + by) / 2}`;
    }
    return `${path}L${dots.at(-1)}`;
  }).join('');
}
