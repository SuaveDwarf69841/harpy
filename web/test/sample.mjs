/* A made-up harpist's business around [today], the same one as SampleData.kt in the app's tests and a little more. [[table, row]], parents first. */
import { yearOf } from '../site/js/formats.js';
import { fitted, usualTasks } from '../site/js/sums/gigs.js';

export function sample(today) {
  const rows = [], add = (table, prefix, list) => list.forEach((row, i) => rows.push([table, { id: `${prefix}${i + 1}`, ...row }])), year = yearOf(today);
  rows.push(['settings', {
    id: 1, businessName: 'Willow Harp', abn: '51 824 753 556', phone: '0400 000 000', email: 'hello@example.com', address: '1 Example Street, Fremantle WA 6160',
    paymentDetails: 'Willow Harp\nBSB 000-000\nAccount 00000000', travelFeeCentsPerKm: 150, defaultCar: 'Subaru Outback', nextQuoteNumber: 2, nextInvoiceNumber: 5,
  }]);
  add('clients', 'c', [
    { name: 'Priya Nair', phone: '0400 000 001', email: 'priya@example.com' }, { name: 'Tom Whitlam', phone: '0400 000 002', email: 'tom@example.com', notes: 'Lessons for his daughter Isla' },
    { name: 'Harbour View Events', phone: '08 5550 0000', email: 'events@example.com', address: '2 Example Road, Perth WA 6000', businessName: 'Harbour View Events Pty Ltd', abn: '10 000 000 000', invoiceEmail: 'accounts@example.com' },
  ]);
  add('students', 'st', [{ clientId: 'c2', name: 'Isla', level: 'Grade 2', goals: 'Play at the school concert in June', lessonCents: 5500 }]);
  const lesson = (day, more) => ({ title: '', type: 'LESSON', status: 'CONFIRMED', clientId: 'c2', studentId: 'st1', date: today + day, startMinute: 960, endMinute: 1005, seriesId: 'run1', ...more });
  add('bookings', 'b', [
    { type: 'WEDDING', status: 'CONFIRMED', clientId: 'c1', date: today + 1, startMinute: 900, endMinute: 1050, travelMinutes: 45, setupMinutes: 45, venue: 'Sandalford Estate', address: '3210 West Swan Road, Caversham WA', returnKmTenths: 620, feeCents: 110000, harp: 'PEDAL',
      runningOrder: '3:00 pm prelude as guests arrive\n3:30 pm processional\n4:15 pm drinks', dressCode: 'Black formal', accessNotes: 'Gravel path from the car park, no stairs. Marquee gives shade until 5 pm.', notes: 'Ask for Jo at the gate.' },
    lesson(3, { harp: 'LEVER' }), { title: 'Christmas in the atrium', type: 'EVENT', status: 'CONFIRMED', clientId: 'c3', date: today + 9, startMinute: 1110, endMinute: 1260, travelMinutes: 25, setupMinutes: 40, venue: 'Harbour View Hotel', returnKmTenths: 384, harp: 'PEDAL', paCents: 15000 },
    { type: 'FUNERAL', status: 'ENQUIRY', clientId: null, date: today + 9, startMinute: 660, endMinute: 720, travelMinutes: 30, setupMinutes: 30, venue: 'Karrakatta Chapel', feeCents: 35000, feeProposed: 1 },
    { type: 'EVENT', status: 'COMPLETED', clientId: 'c3', date: today - 12, startMinute: 1080, endMinute: 1260, travelMinutes: 25, setupMinutes: 40, venue: 'Harbour View Hotel', returnKmTenths: 384 },
    lesson(-4), lesson(-11), lesson(10), lesson(17), { title: '', type: 'OTHER', otherType: 'Recording session', status: 'CONFIRMED', clientId: 'c3', date: today + 9, startMinute: 780, endMinute: 900, travelMinutes: 20, setupMinutes: 20, venue: 'Studio on High' },
  ]);
  add('lesson_notes', 'n', [
    { studentId: 'st1', bookingId: 'b6', date: today - 4, covered: 'Bars 1 to 16 of Greensleeves, both hands', practice: 'Greensleeves to bar 24, slowly\nC major scale, two octaves' },
    { studentId: 'st1', bookingId: 'b7', date: today - 11, covered: 'Placing both hands before playing', practice: 'Greensleeves bars 1 to 16, hands apart' },
  ]);
  add('time_off', 'o', [{ firstDay: today + 20, lastDay: today + 27, title: 'Holiday in Albany' }]);
  add('packing_items', 'p', ['Harp and cover', 'Tuning key', 'Spare strings', 'Stool'].map((label, position) => ({ bookingId: 'b1', label, packed: position < 2 ? 1 : 0, position })));
  add('songs', 's', [
    { title: 'Canon in D', composer: 'Johann Pachelbel', tags: 'Ceremony, Processional, Classical', minutes: 5, notes: 'D major' }, { title: 'Clair de Lune', composer: 'Claude Debussy', tags: 'Romantic, Classical', minutes: 5, notes: 'D flat, pedal harp only' },
    { title: 'She Moved Through the Fair', composer: 'Traditional', tags: 'Celtic, Background', minutes: 4 }, { title: 'A Thousand Years', composer: 'Christina Perri', tags: 'Romantic, Pop, Processional', minutes: 4, notes: 'Lever change F sharp in bridge' },
  ]);
  add('set_list_items', 'sl', [
    { bookingId: 'b1', songId: 's1', title: 'Canon in D', moment: 'Processional', requestedByClient: 1, position: 0 }, { bookingId: 'b1', songId: 's4', title: 'A Thousand Years', moment: 'Signing', requestedByClient: 1, position: 1 },
    { bookingId: 'b1', songId: null, title: 'Theme from their favourite film', moment: 'Recessional', requestedByClient: 1, position: 2 },
  ]);
  add('packages', 'pk', [
    { name: 'Ceremony', description: 'Prelude, ceremony and signing, up to 1 hour', priceCents: 65000 }, { name: 'Ceremony and drinks', description: 'Up to 3 hours', priceCents: 110000 },
    { name: 'Cocktail hour', priceCents: 48000, pedalCents: 48000, leverCents: 38000 }, { name: 'PA system', description: 'Speaker, stand and microphone', priceCents: 15000, isPa: 1 },
  ]);
  const invoice = (number, status, incomeType, clientId, bookingId, issued, due, more) => ({ kind: number.startsWith('Q') ? 'QUOTE' : 'INVOICE', number, status, incomeType, clientId, bookingId, issueDate: today + issued, dueDate: today + due, ...more });
  add('invoices', 'i', [
    invoice('INV-0001', 'SENT', 'EVENTS', 'c1', 'b1', -30, 1, { depositCents: 30000, depositDueDate: today - 16 }), invoice('INV-0002', 'SENT', 'EVENTS', 'c3', 'b5', -20, -6), invoice('INV-0003', 'SENT', 'LESSONS', 'c2', null, -13, 6),
    invoice('INV-0004', 'DRAFT', 'EVENTS', 'c3', 'b3', 0, 14), invoice('Q-0001', 'SENT', 'EVENTS', 'c3', null, -2, 28),
  ]);
  const line = (invoiceId, description, quantity, unitCents, position = 0) => ({ invoiceId, description, quantity, unitCents, position });
  add('invoice_lines', 'l', [
    line('i1', 'Ceremony and drinks', 1, 110000), line('i1', 'Travel, 62 km', 1, 9300, 1), line('i2', 'Cocktail hour', 1, 48000), line('i3', '45 minute lesson', 4, 5500), line('i4', 'Atrium performance', 1, 72000), line('i5', 'New Year’s Eve, 4 hours', 1, 160000),
  ]);
  add('payments', 'y', [{ invoiceId: 'i1', date: today - 18, amountCents: 30000, method: 'Bank transfer' }, { invoiceId: 'i3', date: today - 3, amountCents: 22000, method: 'Cash' }]);
  add('expenses', 'e', [
    { date: today - 5, supplier: 'Harp Strings Direct', category: 'STRINGS', amountCents: 18450, businessPercent: 100 }, { date: today - 25, supplier: 'Musicians’ Insurance', category: 'INSURANCE', amountCents: 42000, businessPercent: 100 },
    { date: today - 40, supplier: 'Phone plan', category: 'PHONE', amountCents: 5500, businessPercent: 40 },
  ]);
  add('trips', 't', [
    { date: today - 40, purpose: 'Rehearsal', fromPlace: 'Home', toPlace: 'Fremantle', kmTenths: 215, car: 'Subaru Outback' },
    { date: today - 60, purpose: 'Strings from the luthier', fromPlace: '1 Example Street, Fremantle WA 6160', toPlace: '9 Example Lane, Midland WA', kmTenths: 384, car: 'Subaru Outback', returnTrip: 1 },
  ]);
  add('equipment', 'q', [
    { kind: 'HARP', name: 'Concert grand harp', serial: 'CG-47-0193', supplier: 'Lever and Pedal Harps', boughtDate: today - 900, amountCents: 3850000, businessPercent: 100, lastValueCents: 2290000, lastValueYear: year - 1 },
    { kind: 'HARP', name: 'Celtic harp', supplier: 'Lever and Pedal Harps', boughtDate: today - 60, amountCents: 389000, businessPercent: 80 }, { kind: 'SOUND', name: 'Battery amp', supplier: 'Fremantle Music', boughtDate: today - 200, amountCents: 64900, businessPercent: 100 },
  ]);
  rows.push(['harp_profiles', { equipmentId: 'q1', type: 'PEDAL', topString: 0, bottomString: 46, toBuy: '3C,4F' }], ['harp_profiles', { equipmentId: 'q2', type: 'LEVER', topString: 4, bottomString: 41 }]);
  const bass = '5G,5F,6E,6D,6C,6B,6A,6G,6F,7E,7D,7C';
  add('care_jobs', 'j', [
    { equipmentId: 'q1', title: 'Regulation', kind: 'REGULATION', everyMonths: 12, countFrom: today - 400 }, { equipmentId: 'q1', title: 'New bass wires', kind: 'STRINGS', everyMonths: 24, countFrom: today - 900, strings: bass },
    { equipmentId: 'q2', title: 'Lever regulation', kind: 'REGULATION', everyMonths: 36, countFrom: today - 60 },
  ]);
  const care = (day, kind, more) => ({ equipmentId: 'q1', jobId: null, date: today + day, kind, ...more });
  add('care_entries', 'ce', [
    care(-700, 'STRINGS', { strings: '0G,0F,1E,1D,1C,1B,1A,1G,1F', notes: 'Nylon' }), care(-350, 'STRINGS', { jobId: 'j2', title: 'New bass wires', strings: bass, doneBy: 'Rosa Keller' }), care(-350, 'REGULATION', { jobId: 'j1', title: 'Regulation', doneBy: 'Rosa Keller' }),
    care(-160, 'REPAIR', { title: 'Buzz on 5th octave A', doneBy: 'Rosa Keller', notes: 'New felt on the A pedal' }), care(-75, 'STRINGS', { strings: '2A,2G' }), care(-6, 'STRINGS', { strings: '3C,4F', notes: 'Gut, medium gauge' }),
  ]);
  add('other_income', 'oi', [{ date: today - 12, kind: 'TIPS', payer: 'Guests at the Harbour View', amountCents: 6000 }, { date: today - 90, kind: 'OTHER', otherKind: 'Prize money', payer: 'Perth Eisteddfod', amountCents: 25000 }]);
  add('home_hours', 'h', [{ date: today - 4, minutes: 45, work: 'TEACHING', bookingId: 'b6' }, { date: today - 2, minutes: 90, work: 'PRACTICE' }, { date: today - 1, minutes: 60, work: 'ADMIN', notes: 'Invoices and email' }]);
  add('contracts', 'k', [{ clientId: 'c1', bookingId: 'b1', kind: 'PERFORMANCE', status: 'SIGNED', date: today - 30, clauses: JSON.stringify([{ heading: 'The performance', text: 'Willow Harp will play for Priya Nair at Sandalford Estate, from 3 pm to 5:30 pm.' }, { heading: 'Payment', text: 'A deposit of $300.00 holds the date. The balance is due on the day.' }]),
    signerName: 'Priya Nair', signature: '100,250 180,120 240,280 320,140 400,260|430,200 520,190 600,240', signedDate: today - 28, signedMinute: 610, harpistName: 'Willow Harp', harpistSignature: '80,220 200,90 260,300 420,160 560,240' }]);
  return rows;
}

/** Gigs for the business above, the same ones as SampleGigs.kt in the app's tests: a Folk in the Yard under way (g1), one that is over (g2), and an album launch (g3). */
export function gigs(today) {
  const rows = [], add = (table, prefix, list) => list.forEach((row, i) => rows.push([table, { id: `${prefix}${i + 1}`, ...row }]));
  const yard = { type: 'EVENT', status: 'CONFIRMED', clientId: null, startMinute: 1110, endMinute: 1260, venue: 'The Yard', address: '3 Example Lane, Fremantle WA', noCharge: 1 };
  add('bookings', 'gb', [{ ...yard, title: 'Folk in the Yard, summer', date: today + 29 }, { ...yard, title: 'Folk in the Yard', status: 'COMPLETED', date: today - 120 }, { ...yard, title: 'Album launch', date: today + 50, startMinute: 1140, endMinute: 1320, venue: '', address: '' }]);
  add('gigs', 'g', [
    { bookingId: 'gb1', kind: 'FOLK_IN_THE_YARD', doorsMinute: 1080, tickets: 80, humanitixLink: 'https://events.humanitix.com/example', facebookLink: 'https://www.facebook.com/events/1', instagramLink: 'https://www.instagram.com/p/example/' },
    { bookingId: 'gb2', kind: 'FOLK_IN_THE_YARD', doorsMinute: 1080, tickets: 60 }, { bookingId: 'gb3', kind: 'OTHER', otherKind: 'Album launch' },
  ]);
  const done = { 'Book the musicians': '', 'Design the graphics': '', 'Send out the promo': '', 'Book the sound guy': 'Kit Marlow', 'Make the demos': '' };
  add('gig_tasks', 'gt', [
    ...usualTasks('FOLK_IN_THE_YARD').map(t => ({ ...t, gigId: 'g1', state: t.title === 'Format graphics for posters' ? 'NOT_NEEDED' : t.title in done || t.daysBefore >= 84 || t.title.startsWith('Format') ? 'DONE' : 'TO_DO', who: done[t.title] ?? '', atMinute: t.title === 'Time of prayer' ? 1040 : null })),
    ...usualTasks('FOLK_IN_THE_YARD').map(t => ({ ...t, gigId: 'g2', state: 'DONE' })), ...fitted(usualTasks('OTHER'), 50).map(t => ({ ...t, gigId: 'g3' })),
  ]);
  add('musicians', 'm', [
    { name: 'Asha Verma', instruments: 'Fiddle and vocals', phone: '0400 000 011', email: 'asha@example.com', notes: 'Can’t start before 5 pm on a Friday' }, { name: 'Ben Okoro', instruments: 'Cajon and shakers', phone: '0400 000 012', email: 'ben@example.com' },
    { name: 'Noor Haddad', instruments: 'Oud', email: 'noor@example.com' }, { name: 'Wren Doyle' },
  ]);
  const gear = (musicianId, item, quantity, brings = 0) => ({ musicianId, item, quantity, brings, position: brings });
  add('musician_gear', 'mg', [gear('m1', 'Vocal microphone', 1), gear('m1', 'Clip-on microphone', 1, 1), gear('m2', 'Instrument microphone', 2), gear('m2', 'Stool', 1, 1), gear('m3', 'DI box', 1), gear('m3', 'Oud stand', 1, 1)]);
  for (const [gigId, musicianId, booked, demosSentOn] of [['g1', 'm1', 1, today - 3], ['g1', 'm2', 1, null], ['g1', 'm3', 0, null], ['g2', 'm1', 1, null]]) rows.push(['gig_musicians', { gigId, musicianId, booked, demosSentOn }]);
  add('gig_gear', 'gg', [
    { gigId: 'g1', item: 'PA speaker', quantity: 2, source: 'Kit, the sound guy', ready: 1, position: 0 }, { gigId: 'g1', item: 'Mixing desk', quantity: 1, source: 'Kit, the sound guy', position: 1 },
    { gigId: 'g1', item: 'Vocal microphone', quantity: 1, source: 'Mine', position: 2 }, { gigId: 'g1', item: 'Fairy lights', quantity: 3, position: 3 },
  ]);
  add('set_list_items', 'gs', [{ bookingId: 'gb1', songId: 's3', title: 'She Moved Through the Fair', moment: 'Opener', position: 0 }, { bookingId: 'gb1', songId: 's4', title: 'A Thousand Years', position: 1 }]);
  add('demos', 'd', [{ songId: 's3', title: 'She Moved Through the Fair', file: 'demo-1.mp3', notes: 'In D, slower than the recording everyone knows' }, { songId: null, title: 'Yard Song', link: 'https://soundcloud.com/example/yard-song' }]);
  for (const [source, day, more] of [
    ['HUMANITIX', -9, { sold: 4, takenCents: 10_000 }], ['HUMANITIX', -5, { sold: 11, takenCents: 27_500 }], ['HUMANITIX', -2, { sold: 26, takenCents: 65_000 }], ['HUMANITIX', 0, { sold: 31, takenCents: 77_500 }],
    ['FACEBOOK', -5, { going: 12, interested: 48, reach: 910 }], ['FACEBOOK', -1, { going: 19, interested: 73, reach: 1640 }], ['INSTAGRAM', -1, { likes: 86, comments: 9, shares: 14, reach: 1205 }],
  ]) rows.push(['gig_counts', { gigId: 'g1', source, day: today + day, ...more }]);
  return rows;
}
