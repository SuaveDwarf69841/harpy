import test, { beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { addGig, reorder, saveMusician } from '../site/js/actions.js';
import { Data } from '../site/js/data.js';
import { dayOf } from '../site/js/formats.js';
import { mailto } from '../site/js/screens/parts.js';
import { countsSummary, demosAt, fitted, gearMissing, gigAttention, gigDayPlan, jobsOnTheDay, moved, newGig, startingTasks, timeline } from '../site/js/sums/gigs.js';
import { openStore } from './browser.mjs';
import { gigs, sample } from './sample.mjs';

// What the website saves about a gig, looked at the way its screens then read it. The sums themselves are checked against the phone's in figures.test.mjs.

const today = dayOf(2026, 12, 25);
let store, data;
const look = () => { data = Data.from(store.tables, t => store.one(t)); };
const act = async work => { const change = await store.change(work); look(); return change; };
beforeEach(async () => { store = await openStore(); await act(step => { for (const [table, row] of [...sample(today), ...gigs(today)]) step.put(table, row); }); });

test('a new gig goes in the calendar, with the list from the last one still to do', async () => {
  const form = newGig(data, 'FOLK_IN_THE_YARD', '', today), booking = { ...form.booking, title: ' ', date: today + 100 };
  const { result: id } = await act(s => addGig(s, { gig: form.gig, booking }, fitted(startingTasks(data, 'FOLK_IN_THE_YARD', ''), 100))), gig = data.gig(id), made = data.booking(gig.bookingId);
  assert.deepEqual([made.title, made.type, made.status, made.noCharge, made.venue, made.clientId], ['Folk in the Yard', 'EVENT', 'CONFIRMED', 1, 'The Yard', null]);
  const tasks = data.tasksFor(id);
  assert.equal(tasks.length, data.tasksFor('g1').length);
  assert.deepEqual(tasks.filter(t => t.state !== 'TO_DO').map(t => t.title), ['Format graphics for posters']);
  assert.ok(tasks.every(t => t.who === '' && t.id !== undefined));
  assert.equal(timeline(data, gig)[0].day, today + 16);
  // The to-do list moves when the gig does.
  await act(s => s.put('bookings', { id: made.id, date: today + 107 }));
  assert.equal(timeline(data, gig)[0].day, today + 23);
});

test('an event that is in the calendar already keeps its own details', async () => {
  const before = data.booking('b3');
  const { result: id } = await act(s => addGig(s, { gig: { ...newGig(data, 'OTHER', '', today).gig, otherKind: ' album launch ' }, booking: before }, startingTasks(data, 'OTHER', '')));
  assert.deepEqual([data.gig(id).bookingId, data.gig(id).otherKind], ['b3', 'album launch']);
  assert.deepEqual(data.booking('b3'), before);
});

test('a gig goes with its booking, and comes back with it', async () => {
  const count = () => [data.gigs, data.gigTasks, data.gigMusicians, data.gigGear, data.gigCounts, data.musicians, data.demos].map(l => l.length), before = count();
  const change = await act(s => s.remove('bookings', 'gb1'));
  assert.deepEqual([data.gigOf('gb1'), data.tasksFor('g1').length, data.playersAt('g1').length, data.gearFor('g1').length, data.countsFor('g1').length], [null, 0, 0, 0, 0]);
  assert.deepEqual([data.musicians.length, data.demos.length], [4, 2]);
  await store.undo(change);
  look();
  assert.deepEqual(count(), before);
});

test('a musician is saved with all of their gear, and only that', async () => {
  const [mic] = data.gearOf('m1');
  await act(s => saveMusician(s, { ...data.musician('m1'), name: ' Asha Verma ' }, [{ ...mic, quantity: 2 }, { item: 'DI box', quantity: 1, brings: 0 }]));
  assert.equal(data.musician('m1').name, 'Asha Verma');
  assert.deepEqual(data.gearOf('m1').map(g => [g.item, g.quantity, g.position]), [['Vocal microphone', 2, 0], ['DI box', 1, 1]]);
  assert.deepEqual(data.gearOf('m2').map(g => g.item), ['Instrument microphone', 'Stool']);
  // The gig's own list has one vocal microphone.
  assert.deepEqual(gearMissing(data, 'g1').map(n => [n.item, n.quantity]), [['Vocal microphone', 1], ['DI box', 2], ['Instrument microphone', 2]]);
  const { result: id } = await act(s => saveMusician(s, { name: 'Remy Achebe', instruments: 'Whistle', phone: '', email: '', notes: '' }, [], 'g1'));
  assert.deepEqual(data.playersAt('g1').find(p => p.musicianId === id), { gigId: 'g1', musicianId: id, booked: 0, demosSentOn: null, id: `g1|${id}` });
});

test('a job on the day changes places, and the times follow', async () => {
  const names = () => gigDayPlan(data, data.gig('g1')).map(j => j.task.title), jobs = jobsOnTheDay(data, data.gig('g1')), rugs = jobs.find(t => t.title === 'Set out the rugs and pillows');
  assert.deepEqual(names(), ['Cook the food', 'Set out the carpets', 'Set out the rugs and pillows', 'Set up the food table', 'Time of prayer']);
  await act(s => reorder(s, 'gig_tasks', moved(jobs, rugs, -1)));
  assert.deepEqual(names(), ['Cook the food', 'Set out the rugs and pillows', 'Set out the carpets', 'Set up the food table', 'Time of prayer']);
});

test('a song that is deleted leaves its demo, and Home says what is late', async () => {
  assert.deepEqual(demosAt(data, data.gig('g1')).toMake, ['A Thousand Years']);
  await act(s => s.remove('songs', 's3'));
  assert.equal(data.demos.find(d => d.id === 'd1').songId, null);
  assert.deepEqual(gigAttention(data, today).map(a => [a.title, a.urgent]), [['4 things to do for Folk in the Yard, summer', true], ['2 things to do for Album launch', false]]);
  assert.equal(countsSummary(data, data.gig('g3')), 'Link your Humanitix, Facebook and Instagram pages');
});

test('one email can go to several people', () => {
  assert.equal(mailto(['a@example.com', 'b+c@example.com'], 'Demos', 'Hi & hello'), 'mailto:a@example.com,b%2Bc@example.com?subject=Demos&body=Hi%20%26%20hello');
  assert.equal(mailto([], 'Demos'), 'mailto:?subject=Demos&body=');
});
