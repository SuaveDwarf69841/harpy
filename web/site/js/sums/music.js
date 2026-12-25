/* Songs, their tags and set lists. The same as feature/music/{Repertoire,SetLists}.kt on the phone. */
import { asDuration, asLongDate, count, distinctBy, groupBy, sorted, sum, upper } from '../formats.js';
import { searchable } from '../words.js';
import { isActive, startOf, upcoming } from './planning.js';

export const TAG_GROUPS = {
  OCCASION: { label: 'Occasion', common: ['Ceremony', 'Prelude', 'Processional', 'Signing', 'Recessional', 'Drinks', 'Dinner', 'Background', 'Funeral', 'Christmas'] },
  MOOD: { label: 'Mood and style', common: ['Romantic', 'Joyful', 'Calm', 'Reflective', 'Elegant', 'Lively', 'Classical', 'Celtic', 'Folk', 'Pop', 'Film', 'Jazz', 'Sacred'] },
  OWN: { label: 'Your own tags', common: [] },
};
const COMMON = new Map(Object.values(TAG_GROUPS).flatMap(g => g.common).map(t => [searchable(t), t]));
export const tagList = song => song.tags.split(',').map(t => t.trim()).filter(Boolean);
/** Drops blanks and repeats, and spells common tags the usual way: "pop, Pop , harbour" gives Pop and harbour. */
export const cleanTags = tags => distinctBy(tags.flatMap(t => t.split(',')).map(t => t.trim()).filter(Boolean).map(t => COMMON.get(searchable(t)) ?? t), searchable);
/** Tags on at least one of these songs, under their headings. Common tags keep their usual order. */
export function tagsInUse(songs) {
  const groups = groupBy(cleanTags(songs.flatMap(tagList)), tag => Object.keys(TAG_GROUPS).find(g => TAG_GROUPS[g].common.includes(tag)) ?? 'OWN');
  return Object.entries(TAG_GROUPS).filter(([key]) => groups.has(key)).map(([key, { label, common }]) => ({ label, tags: key === 'OWN' ? sorted(groups.get(key), searchable) : common.filter(t => groups.get(key).includes(t)) }));
}
const words = text => searchable(text).split(/\s+/).filter(Boolean);
/** Songs that have every one of these tags and every word somewhere in the title, composer, tags or notes. */
export function searchSongs(songs, text, tags = []) {
  const wanted = words(text), having = tags.map(searchable);
  return songs.filter(song => {
    const has = tagList(song).map(searchable), all = searchable(`${song.title} ${song.composer} ${song.tags} ${song.notes}`);
    return having.every(t => has.includes(t)) && wanted.every(w => all.includes(w));
  });
}
/** What was typed in a search box, as a title. Nobody bothers with capitals when searching. */
export function asTitle(text) {
  const title = text.trim().split(/\s+/).join(' ');
  return title === title.toLowerCase() ? title.split(' ').map(upper).join(' ') : title;
}
/** Songs with this exact title, ignoring case and accents. There can be two, such as Schubert's and Gounod's Ave Maria. */
export const titled = (songs, title) => songs.filter(s => searchable(s.title) === searchable(title));
/** The song that an item with this title should point to: the one it has already, or the only one with that title. */
export function matchSong(data, title, currentSongId = null) {
  const matches = titled(data.songs, title);
  return (matches.find(s => s.id === currentSongId) ?? (matches.length === 1 ? matches[0] : null))?.id ?? null;
}

export function setListTotals(data, bookingId) {
  const items = data.setListFor(bookingId), lengths = items.map(i => data.song(i.songId)?.minutes ?? 0);
  return { songs: items.length, minutes: sum(lengths), withoutLength: lengths.filter(m => m === 0).length, requests: items.filter(i => i.requestedByClient).length, notInRepertoire: items.filter(i => i.songId === null).length };
}
/** One line about a booking's set list, such as "3 songs, 9 min, 1 not in your repertoire". */
export function setListSummary(data, bookingId) {
  const { songs, minutes, notInRepertoire } = setListTotals(data, bookingId);
  if (!songs) return 'Nothing on the set list yet';
  return [songCount(songs), minutes > 0 && asDuration(minutes), notInRepertoire > 0 && `${notInRepertoire} not in your repertoire`].filter(Boolean).join(', ');
}
export const songCount = n => count(n, 'song', 'songs');
/** Bookings to choose music for, soonest first. Lessons are left out unless they already have a set list. */
export const bookingsNeedingMusic = (data, today) => upcoming(data.bookings, today).filter(b => b.type !== 'LESSON' || data.setListFor(b.id).length);
/** Finished bookings that have a set list, latest first. */
export function earlierSetLists(data, today) {
  const ahead = new Set(upcoming(data.bookings, today).map(b => b.id));
  return sorted(data.bookings.filter(b => isActive(b) && !ahead.has(b.id) && data.setListFor(b.id).length), b => -startOf(b));
}
/** Bookings with this song on their set list, latest first. */
export function bookingsWith(data, songId) {
  const ids = new Set(data.setListItems.filter(i => i.songId === songId).map(i => i.bookingId));
  return sorted(data.bookings.filter(b => ids.has(b.id) && isActive(b)), b => -startOf(b));
}
/** Set lists that can be copied to a booking, latest first. */
export const setListsToCopy = (data, bookingId) => sorted(data.bookings.filter(b => b.id !== bookingId && data.setListFor(b.id).length), b => -startOf(b));
/** Usual names for the parts of each kind of booking, offered when saying where a song is played. */
export const MOMENTS = {
  WEDDING: ['Prelude', 'Processional', 'Signing', 'Recessional', 'Drinks', 'Dinner'], FUNERAL: ['Arrival', 'Entrance', 'Reflection', 'Farewell'],
  EVENT: ['Arrival', 'Drinks', 'Dinner', 'Background'], OTHER: ['Arrival', 'Drinks', 'Dinner', 'Background'], LESSON: [],
};
/** The set list as a message to the client. Playing notes stay private. */
export function setListText(data, booking) {
  const lines = data.setListFor(booking.id).map(i => {
    const composer = data.song(i.songId)?.composer.trim();
    return `${i.moment.trim() ? `${i.moment}: ` : ''}${i.title}${composer ? ` (${composer})` : ''}`;
  });
  return [`Set list for ${data.titleOf(booking)}`, asLongDate(booking.date), '', ...lines].join('\n');
}
