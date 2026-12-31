/*
 * Gigs that the harpist puts on: what to do and by when, the plan for the day, who plays, the sound
 * gear, and how tickets and interest are going. The same as the plain functions in feature/gigs on the
 * phone. Every task is a number of days before the gig, so the whole list moves when the gig does.
 */
import { asLongDate, asMoney, asShortDate, asTime, count, distinct, distinctBy, filled, groupBy, most, sorted, sum, upper } from '../formats.js';
import { gigKindName } from '../words.js';
import { isActive } from './planning.js';

export const GIGS_TITLE = 'Originals Gigs';

// The to-do list

const task = (title, daysBefore, more) => ({ title, daysBefore, state: 'TO_DO', who: '', notes: '', minutes: 0, atMinute: null, alongside: 0, part: 'NONE', position: 0, ...more });
const weeks = (n, title, part = 'NONE') => task(title, n * 7, { part });
const onTheDay = (title, minutes, alongside = 0) => task(title, 0, { minutes, alongside });
/** What any gig needs: somewhere to play, someone to play, and an audience. */
const ANY_GIG = [
  weeks(12, 'Book the date', 'BOOKING'), weeks(12, 'Book the venue', 'BOOKING'), weeks(10, 'Book the musicians', 'MUSICIANS'),
  // The harpist wants the promo out 8 weeks before, and it needs the graphics.
  weeks(10, 'Design the graphics', 'PROMOTION'), ...['Facebook', 'Instagram', 'Humanitix', 'posters', 'flyers'].map(place => weeks(9, `Format graphics for ${place}`, 'PROMOTION')),
  weeks(8, 'Send out the promo', 'PROMOTION'), weeks(8, 'Book the sound guy', 'SOUND'), weeks(7, 'Write the set list', 'SET_LIST'), weeks(6, 'Make the demos', 'DEMOS'), weeks(5, 'Send out the demos', 'DEMOS'),
  weeks(4, 'Book the door person'), weeks(3, 'Do the tech specs', 'SOUND'),
];
/** Folk in the Yard is also a meal on rugs, so there is a kitchen to run and a yard to set out. */
const FOLK_IN_THE_YARD = [
  ...ANY_GIG, weeks(4, 'Book the kitchen helpers'), weeks(1, 'Buy plates, cups and cutlery'), task('Buy tea and coffee', 3), task('Do the food shopping', 1),
  onTheDay('Set out the carpets', 30), onTheDay('Set out the rugs and pillows', 30),
  // It is ready as the table is.
  onTheDay('Cook the food', 180, 1), onTheDay('Set up the food table', 30), onTheDay('Time of prayer', 15),
];
const numbered = tasks => sorted(tasks, t => -t.daysBefore).map((t, position) => ({ ...t, position }));
/** The list to start a gig of this kind with, in the order it is done. */
export const usualTasks = kind => numbered(kind === 'FOLK_IN_THE_YARD' ? FOLK_IN_THE_YARD : ANY_GIG);

/** The last gig of the same kind. The harpist has already put its list and its times right, so the next one starts from there. */
export function gigToFollow(data, kind, otherKind) {
  const name = gigKindName({ kind, otherKind }).toLowerCase();
  return most(data.gigs.filter(g => g.kind === kind && gigKindName(g).toLowerCase() === name && data.tasksFor(g.id).length), g => data.booking(g.bookingId)?.date ?? 0);
}
/**
 * The list to start with: what was done for the last one, all of it still to do, or else the usual one.
 * If the last one was planned at short notice, its dates were closed up to fit, so they are opened out again.
 */
export function startingTasks(data, kind, otherKind) {
  const usual = usualTasks(kind), before = gigToFollow(data, kind, otherKind);
  if (!before) return usual;
  const last = data.tasksFor(before.id), first = tasks => Math.max(...tasks.map(t => t.daysBefore)), hurried = first(last) < first(usual);
  return numbered(last.map(({ id, gigId, ...t }) => ({
    ...t, state: t.state === 'NOT_NEEDED' ? t.state : 'TO_DO', who: '',
    daysBefore: Math.max(t.daysBefore, (hurried && t.daysBefore > 0 && usual.find(u => u.title === t.title)?.daysBefore) || 0),
  })));
}
/** The last week goes at its own pace however late the planning starts: food can't be bought a month ahead. */
const LAST_WEEK = 7;
/**
 * Closes up [tasks] to fit in the [daysLeft] until the gig, when the first of them should have been
 * done already. They keep their order, and the last week stays as it is unless less than that is left.
 */
export function fitted(tasks, daysLeft) {
  const first = Math.max(0, ...tasks.map(t => t.daysBefore)), left = Math.max(daysLeft, 0);
  if (first <= left) return tasks;
  return tasks.map(t => {
    const days = t.daysBefore <= LAST_WEEK || left <= LAST_WEEK ? Math.min(t.daysBefore, left) : LAST_WEEK + Math.floor(((t.daysBefore - LAST_WEEK) * (left - LAST_WEEK)) / (first - LAST_WEEK));
    // A job for the day stays on the day, and nothing else lands there while there is a day to spare.
    return { ...t, daysBefore: t.daysBefore > 0 && left > 0 ? Math.max(days, 1) : days };
  });
}
const dateOf = (data, gig) => data.booking(gig.bookingId)?.date;
/** What is still to do before the gig with its new date, for each that has to change. Nothing if it already fits. */
export function fittingIn(data, gig, today) {
  const date = dateOf(data, gig), left = data.tasksFor(gig.id).filter(t => t.state === 'TO_DO' && t.daysBefore > 0);
  return date === undefined || date <= today ? [] : fitted(left, date - today).filter((t, i) => t.daysBefore !== left[i].daysBefore).map(({ id, daysBefore }) => ({ id, daysBefore }));
}
/** How far before the gig, such as "6 weeks before". */
export const leadText = days => (days === 0 ? 'On the day' : days === 1 ? 'The day before' : days === 7 ? '1 week before' : days % 7 === 0 ? `${days / 7} weeks before` : `${days} days before`);
/** "due tomorrow" or "was due Thu 10 Dec", for the middle of a sentence. */
export const dueText = (day, today) => (day === today ? 'due today' : day === today + 1 ? 'due tomorrow' : `${day < today ? 'was due' : 'due'} ${asShortDate(day, today)}`);
/** Everything before the day itself, the first to do first, as {daysBefore, day, tasks} for what is due together. */
export function timeline(data, gig) {
  const date = dateOf(data, gig);
  return date === undefined ? [] : sorted([...groupBy(data.tasksFor(gig.id).filter(t => t.daysBefore > 0), t => t.daysBefore)], ([days]) => -days).map(([daysBefore, tasks]) => ({ daysBefore, day: date - daysBefore, tasks }));
}
/** What isn't needed isn't counted. */
export function gigProgress(data, gigId) {
  const tasks = data.tasksFor(gigId).filter(t => t.state !== 'NOT_NEEDED'), total = tasks.length, done = tasks.filter(t => t.state === 'DONE').length;
  return { done, total, text: !total ? 'Nothing to do yet' : done === total ? 'Everything is done' : `${done} of ${total} done` };
}
/** Still to do by [day], the first due first. Jobs for the day itself have times of their own. */
export function tasksDue(data, gig, day) {
  const date = dateOf(data, gig);
  return date === undefined ? [] : sorted(data.tasksFor(gig.id).filter(t => t.state === 'TO_DO' && t.daysBefore > 0 && date - t.daysBefore <= day), t => -t.daysBefore);
}

// The day itself

/**
 * [jobs] in the order they are done, ready by [ready], each as {task, start, end} in minutes after
 * midnight. A start below 0 is the evening before. One with a time of its own keeps it, and the others
 * go around it. One that someone else does alongside takes none of the harpist's time: it ends along
 * with the job after it. In the order they start.
 */
export function planFor(jobs, ready) {
  const fixed = jobs.filter(t => t.atMinute !== null).map(t => ({ task: t, start: t.atMinute, end: t.atMinute + t.minutes }));
  let free = ready, nextEnds = ready;
  const placed = jobs.filter(t => t.atMinute === null).reverse().map(t => {
    if (t.alongside) return { task: t, start: nextEnds - t.minutes, end: nextEnds };
    let end = free;
    // Moving in front of one fixed time can run into the one before it.
    for (;;) {
      const inTheWay = fixed.filter(f => f.start < end && end - t.minutes < f.end).map(f => f.start);
      if (!inTheWay.length) break;
      end = Math.min(...inTheWay);
    }
    free = end - t.minutes;
    nextEnds = end;
    return { task: t, start: free, end };
  });
  return sorted([...placed.reverse(), ...fixed], j => j.start, j => j.end);
}
/**
 * The jobs in their new order when [job] is done one [step] earlier (-1) or later (1), or null when it can't be.
 * One that goes on alongside takes up no time, so the harpist's own jobs change places past it.
 */
export function moved(jobs, job, step) {
  if (job.atMinute !== null) return null;
  const others = jobs.filter(t => t.id === job.id || (t.atMinute === null && t.state !== 'NOT_NEEDED' && (job.alongside || !t.alongside))), other = others[others.findIndex(t => t.id === job.id) + step];
  return other ? jobs.map(t => (t.id === job.id ? other : t.id === other.id ? job : t)) : null;
}
/** When everything has to be ready: as the doors open, or when the music starts if nobody has said. */
export const readyMinute = (data, gig) => gig.doorsMinute ?? data.booking(gig.bookingId)?.startMinute ?? 0;
export const jobsOnTheDay = (data, gig) => data.tasksFor(gig.id).filter(t => t.daysBefore === 0);
export const gigDayPlan = (data, gig) => planFor(jobsOnTheDay(data, gig).filter(t => t.state !== 'NOT_NEEDED'), readyMinute(data, gig));
/** Jobs with a time of their own that aren't over when the doors open. */
export const tooLate = (plan, ready) => plan.filter(j => j.task.atMinute !== null && j.end > ready);
export const dayTime = minute => (minute < 0 ? `${asTime(minute)} the day before` : asTime(minute));

// Coming up

/** Gigs still to come with their bookings, the next one first. */
export const gigsAhead = (data, today) => sorted(gigsWithBookings(data).filter(({ booking: b }) => isActive(b) && b.date >= today), g => g.booking.date, g => g.booking.startMinute);
export const gigsWithBookings = data => data.gigs.map(gig => ({ gig, booking: data.booking(gig.bookingId) })).filter(g => g.booking);
/** What to do next for a gig, such as "Next: Book the sound guy, due Fri 2 Jan". */
export function nextTaskText(data, gig, booking, today) {
  const [next] = tasksDue(data, gig, booking.date);
  return next ? `Next: ${next.title}, ${dueText(booking.date - next.daysBefore, today)}` : '';
}
/** What is still to do for a gig is mentioned this many days before it is due. */
const SOON_DAYS = 3;
/** What Home says about gigs coming up: one line for each, however much there is to do. */
export const gigAttention = (data, today) => gigsAhead(data, today).flatMap(({ gig, booking }) => {
  const due = tasksDue(data, gig, today + SOON_DAYS), late = due.filter(t => booking.date - t.daysBefore < today).length, [first] = due, title = data.titleOf(booking), route = `gig/${gig.id}`;
  const jobs = booking.date === today ? gigDayPlan(data, gig).filter(j => j.task.state === 'TO_DO') : [], found = [];
  if (jobs.length) found.push({ title: `${jobs.length === 1 ? '1 job' : `${jobs.length} jobs`} left today for ${title}`, detail: `${jobs[0].task.title} at ${asTime(jobs[0].start)}`, route, urgent: true });
  if (first) {
    const when = dueText(booking.date - first.daysBefore, today), more = due.length === 1 ? '' : late > 1 && late < due.length ? `. ${late} are late.` : late > 1 ? '. All of them are late.' : '';
    found.push({ title: due.length === 1 ? `${first.title} for ${title}` : `${due.length} things to do for ${title}`, detail: due.length === 1 ? upper(when) : `${first.title}, ${when}${more}`, route, urgent: late > 0 });
  }
  return found;
});

// A new gig

/** Doors open this long before the music, until the harpist says otherwise. */
export const DOORS_BEFORE = 30;
/** Somewhere to start: the same place and times as the last gig of this kind, which is never invoiced and has no travel until it is given some. */
export function newGig(data, kind, otherKind, today) {
  const last = gigToFollow(data, kind, otherKind), before = last && data.booking(last.bookingId), startMinute = before?.startMinute ?? 18 * 60;
  return {
    gig: { kind, otherKind, doorsMinute: last ? last.doorsMinute : Math.max(0, startMinute - DOORS_BEFORE), tickets: last?.tickets ?? 0, humanitixLink: '', facebookLink: '', instagramLink: '', humanitixEvent: '' },
    booking: {
      title: before?.title ?? '', type: 'EVENT', status: 'CONFIRMED', clientId: null, date: today, startMinute, endMinute: before?.endMinute ?? 21 * 60, travelMinutes: before?.travelMinutes ?? 0, setupMinutes: before?.setupMinutes ?? 0,
      venue: before?.venue ?? '', address: before?.address ?? '', returnKmTenths: before?.returnKmTenths ?? 0, accessNotes: before?.accessNotes ?? '', noCharge: 1,
    },
    needsDate: true,
  };
}

// Musicians

/** Who is at a gig, as {player, musician}, by name. */
export const playersWithNames = (data, gigId) => sorted(data.playersAt(gigId).map(player => ({ player, musician: data.musician(player.musicianId) })).filter(p => p.musician), p => p.musician.name.toLowerCase());
/** "3 confirmed, 1 requested". */
export function playersSummary(data, gigId) {
  const players = data.playersAt(gigId), confirmed = players.filter(p => p.booked).length, requested = players.length - confirmed;
  return [confirmed > 0 && `${confirmed} confirmed`, requested > 0 && `${requested} requested`].filter(Boolean).join(', ') || 'Nobody yet';
}

// Sound gear

/** Offered in the menu, along with anything the harpist has typed before. */
export const SOUND_GEAR = [
  'Vocal microphone', 'Instrument microphone', 'Clip-on microphone', 'Microphone stand', 'DI box', 'Guitar amp', 'Bass amp', 'Keyboard amp',
  'PA speaker', 'Speaker stand', 'Foldback speaker', 'Subwoofer', 'Mixing desk', 'Microphone lead', 'Guitar lead', 'Speaker lead', 'Extension lead', 'Power board',
  'Drum kit', 'Keyboard stand', 'Music stand', 'Stool',
];
const plain = item => item.trim().toLowerCase();
export const sameGear = (a, b) => plain(a) === plain(b);
/** Gear the harpist has typed that isn't in SOUND_GEAR, to be offered again. */
export const ownGear = data => distinctBy([...data.musicianGear, ...data.gigGear].map(g => g.item.trim()).filter(item => item && !SOUND_GEAR.some(g => sameGear(g, item))), plain).sort();
/** "2 × Vocal microphone". */
export const gearText = ({ item, quantity }) => (quantity === 1 ? item : `${quantity} × ${item}`);
const listed = gear => gear.map(gearText).join(', ');
export const gearOf = (data, musicianId, brings) => data.gearOf(musicianId).filter(g => Boolean(g.brings) === brings);
/** What the musicians at a gig need from the harpist, whether they have said yes yet or not, as {item, quantity, whose}. */
export const gearNeeded = (data, gigId) => [...groupBy(data.playersAt(gigId).flatMap(p => gearOf(data, p.musicianId, false).map(gear => ({ gear, name: data.musician(p.musicianId).name }))), n => plain(n.gear.item)).values()]
  .map(same => ({ item: same[0].gear.item, quantity: sum(same, n => n.gear.quantity), whose: distinct(same.map(n => n.name)) }));
/** What the harpist's list for the gig is still short of. */
export function gearMissing(data, gigId) {
  const list = data.gearFor(gigId);
  return gearNeeded(data, gigId).map(need => ({ ...need, quantity: need.quantity - sum(list.filter(g => sameGear(g.item, need.item)), g => g.quantity) })).filter(need => need.quantity > 0);
}
/** One line for the gig's own screen. */
export function soundSummary(data, gigId) {
  const list = data.gearFor(gigId), missing = sum(gearMissing(data, gigId), n => n.quantity);
  return [!list.length ? 'Nothing on the list yet' : `${list.filter(g => g.ready).length} of ${list.length} ready`, missing > 0 && `${missing} more needed by the musicians`].filter(Boolean).join(', ');
}
/** The tech specs as a message for whoever does the sound. */
export function techSpecs(data, gig, booking) {
  const list = data.gearFor(gig.id), players = playersWithNames(data, gig.id);
  return [
    `Tech specs for ${data.titleOf(booking)}\n${[asLongDate(booking.date), `Music from ${asTime(booking.startMinute)} to ${asTime(booking.endMinute)}`, booking.venue].filter(t => t.trim()).join('\n')}`,
    list.length > 0 && `Sound gear\n${list.map(g => gearText(g) + (g.source.trim() ? ` (${g.source.trim()})` : '')).join('\n')}`,
    players.length > 0 && `Musicians\n${players.map(({ musician: m }) => {
      const needs = listed(gearOf(data, m.id, false)), brings = listed(gearOf(data, m.id, true));
      return [[m.name, m.instruments].filter(t => t.trim()).join(', '), needs && `  Needs: ${needs}`, brings && `  Brings: ${brings}`].filter(Boolean).join('\n');
    }).join('\n')}`,
  ].filter(Boolean).join('\n\n');
}

// Demos

const songsAt = (data, gig) => distinct(data.setListFor(gig.bookingId).map(i => i.songId).filter(Boolean));
/** The demos of the songs on a gig's set list, and the titles that still need one. */
export function demosAt(data, gig) {
  const songs = songsAt(data, gig);
  return { ready: songs.flatMap(id => data.demosOf(id)), toMake: songs.filter(id => !data.demosOf(id).length).map(id => data.song(id)?.title).filter(t => t !== undefined) };
}
/** One line for the gig's own screen. */
export function demosSummary(data, gig) {
  const songs = songsAt(data, gig), players = data.playersAt(gig.id), sent = players.filter(p => p.demosSentOn !== null).length;
  return [!data.demos.length ? 'No demos yet' : !songs.length ? count(data.demos.length, 'demo', 'demos') : `${songs.filter(id => data.demosOf(id).length).length} of ${songs.length} songs have a demo`, sent > 0 && `sent to ${sent} of ${players.length}`].filter(Boolean).join(', ');
}
/** The words to go with [demos], with a link for each that has one. */
export function demoMessage(data, demos, gig) {
  const booking = gig && data.booking(gig.bookingId), links = demos.filter(d => d.link.trim()).map(d => `${d.title}: ${d.link}`);
  return [booking ? `Here are the demos for ${data.titleOf(booking)} on ${asLongDate(booking.date)}.` : 'Here are my demos.', links.join('\n'), data.settings.businessName.trim() && data.settings.businessName].filter(Boolean).join('\n\n');
}

// Tickets and engagement

const LABELS = { sold: 'Tickets sold', checkedIn: 'Checked in', going: 'Going', interested: 'Interested', reach: 'Reach', likes: 'Likes', comments: 'Comments', shares: 'Shares' };
const measures = (...columns) => columns.map(column => ({ column, label: LABELS[column] }));
/** The numbers each website gives, the one that matters most first. */
export const MEASURES = { HUMANITIX: measures('sold', 'checkedIn'), FACEBOOK: measures('going', 'interested', 'reach', 'likes', 'comments', 'shares'), INSTAGRAM: measures('likes', 'comments', 'shares', 'reach') };
export const LINKS = { HUMANITIX: 'humanitixLink', FACEBOOK: 'facebookLink', INSTAGRAM: 'instagramLink' };
/** With a comma in the thousands, like money. */
export const asNumber = n => n.toLocaleString('en-AU');
/** What was typed for a number, or null when there isn't one. */
export const asCount = text => { const digits = text.replace(/\D/g, '').slice(0, 9); return digits ? Number(digits) : null; };
/** One website's days, the latest first. */
export const countsFrom = (data, gigId, source) => sorted(data.countsFor(gigId).filter(c => c.source === source), c => -c.day);
/** The latest that is known of one number, or null. */
export const latest = (counts, column) => counts.find(c => c[column] !== null)?.[column] ?? null;
/** "Up 5 since Sat 3 Jan", or empty when there is nothing earlier to compare with. */
export function change(counts, column, today) {
  const [now, before] = counts.filter(c => c[column] !== null);
  if (!before) return '';
  const more = now[column] - before[column], since = asShortDate(before.day, today);
  return more > 0 ? `Up ${asNumber(more)} since ${since}` : more < 0 ? `Down ${asNumber(-more)} since ${since}` : `The same as ${since}`;
}
/** Whether nothing was filled in. */
export const isEmptyCount = c => c.takenCents === null && MEASURES[c.source].every(m => c[m.column] === null);
/** One day's numbers, each on its own line, such as "Tickets sold: 42". */
export const countInWords = c => [...MEASURES[c.source].filter(m => c[m.column] !== null).map(m => `${m.label}: ${asNumber(c[m.column])}`), ...(c.takenCents === null ? [] : [`Ticket sales: ${asMoney(c.takenCents)}`])].join('\n');
/** "42 of 80 tickets sold for $1,050.00", or empty when nobody has said. */
export function ticketText(data, gig) {
  const counts = countsFrom(data, gig.id, 'HUMANITIX'), sold = latest(counts, 'sold'), taken = latest(counts, 'takenCents');
  if (sold === null) return gig.tickets > 0 ? `${gig.tickets} tickets` : '';
  return (gig.tickets > 0 ? `${sold} of ${gig.tickets} tickets sold` : `${count(sold, 'ticket', 'tickets')} sold`) + (taken !== null ? ` for ${asMoney(taken)}` : '');
}
/** One line for each website on the gig's own screen. */
export function countsSummary(data, gig) {
  const going = latest(countsFrom(data, gig.id, 'FACEBOOK'), 'going'), likes = latest(countsFrom(data, gig.id, 'INSTAGRAM'), 'likes');
  return filled([ticketText(data, gig), going !== null && `${going} going on Facebook`, likes !== null && `${count(likes, 'like', 'likes')} on Instagram`]).join('\n') || 'Link your Humanitix, Facebook and Instagram pages';
}
/** What was typed or pasted, as a web address, or null when it isn't one. */
export function webLink(typed) {
  const text = typed.trim(), link = /^https?:\/\//i.test(text) ? text : `https://${text}`;
  return !text ? '' : /^https?:\/\/[^\s/?#@]+\.[^\s/?#@]{2,}([/?#]\S*)?$/i.test(link) ? link : null;
}
