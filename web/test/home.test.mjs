import test from 'node:test';
import assert from 'node:assert/strict';
import { Data } from '../site/js/data.js';
import { dayOf } from '../site/js/formats.js';
import { firstMove } from '../site/js/sums/planning.js';

/* The top of Home. The same cases as CoverTest.kt on the phone. */

test('says when to leave, or whatever else comes first', () => {
  const today = dayOf(2026, 12, 24), gig = { id: 'a', type: 'WEDDING', status: 'CONFIRMED', clientId: 'c', venue: 'Hall', address: '', date: today + 1, startMinute: 900, endMinute: 1020, travelMinutes: 45, setupMinutes: 45 };
  const says = (more, ...others) => { const booking = { ...gig, ...more }; return firstMove(new Data({ bookings: [booking, ...others] }), booking, today); };
  assert.equal(says({}), 'Leave tomorrow at 1:30 pm');
  assert.equal(says({ date: today + 9 }), 'Leave Sat 2 Jan 2027 at 1:30 pm');
  assert.equal(says({ startMinute: 15, endMinute: 75 }), 'Leave today at 10:45 pm', 'it starts just after midnight');
  assert.equal(says({ travelMinutes: 0 }), 'Set up tomorrow at 2:15 pm');
  assert.equal(says({ travelMinutes: 0, setupMinutes: 0 }), 'Starts tomorrow at 3:00 pm');
  const earlier = { ...gig, id: 'b', startMinute: 780, endMinute: 840 };
  assert.equal(says({}, earlier), 'Starts tomorrow at 3:00 pm', 'they are already there');
  assert.equal(says({}, { ...earlier, venue: 'Chapel' }), 'Leave tomorrow at 1:30 pm', 'they were somewhere else');
});
