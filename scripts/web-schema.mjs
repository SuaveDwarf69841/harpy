// Writes web/site/js/schema.js from the newest database schema that Room exported, so that the
// website knows the same tables as the phone. Run it after raising the database version:
//   node scripts/web-schema.mjs
import { readFileSync, readdirSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('..', import.meta.url));
const folder = `${root}app/schemas/app.harpy.data.HarpyDb/`;
const newest = Math.max(...readdirSync(folder).map(f => parseInt(f)));
const { database } = JSON.parse(readFileSync(`${folder}${newest}.json`, 'utf8'));

// The same lists as in feature/sync/Shape.kt.
const NOT_SYNCED = ['deleted_records'];
const SOFT_LINKS = {
  'bookings.studentId': { to: 'students', gone: 'SET NULL' },
  'bookings.invoiceClientId': { to: 'clients', gone: 'RESTRICT' },
  'bookings.packageId': { to: 'packages', gone: 'SET NULL' },
  'invoices.quoteId': { to: 'invoices', gone: 'SET NULL' },
  'payments.creditInvoiceId': { to: 'invoices', gone: 'SET NULL' },
};

const value = text => (text === undefined ? undefined : /^'.*'$/.test(text) ? text.slice(1, -1).replaceAll("''", "'") : text === 'NULL' ? null : Number(text));
const tables = {};
for (const e of database.entities) {
  if (NOT_SYNCED.includes(e.tableName)) continue;
  const auto = e.primaryKey.autoGenerate;
  const links = {};
  for (const k of e.foreignKeys ?? []) links[k.columns[0]] = { to: k.table, gone: k.onDelete };
  for (const [name, link] of Object.entries(SOFT_LINKS)) {
    const [table, column] = name.split('.');
    if (table === e.tableName) links[column] = link;
  }
  const columns = {};
  for (const f of e.fields) {
    if (auto && f.columnName === 'id') continue;
    columns[f.columnName] = value(f.defaultValue) ?? (f.notNull ? (f.affinity === 'TEXT' ? '' : 0) : null);
  }
  tables[e.tableName] = { key: auto ? null : e.primaryKey.columnNames, links, columns };
}
// Parents before the tables that point at them.
const order = [];
while (order.length < Object.keys(tables).length) {
  const ready = Object.keys(tables).filter(t => !order.includes(t) && Object.values(tables[t].links).every(l => l.to === t || order.includes(l.to)));
  if (!ready.length) throw new Error('These tables point at each other');
  order.push(...ready);
}
const text = `// Written by scripts/web-schema.mjs from version ${newest} of the phone's database. Don't edit it here.
export const VERSION = ${newest};
/** key: the columns that name a row, or null when it has an id of its own. links: what a column points at, and what happens when that goes. columns: what each starts as. */
export const TABLES = {
${order.map(t => `  ${t}: ${JSON.stringify(tables[t])},`).join('\n')}
};
`;
writeFileSync(`${root}web/site/js/schema.js`, text);
console.log(`Wrote ${order.length} tables from version ${newest}`);
