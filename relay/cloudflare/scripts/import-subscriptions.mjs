// Turns the Node relay's data/subscriptions.json into SQL for the Worker's D1 database.
// Subscriptions already there are left alone, so it can run again after a later copy.
//
//   node scripts/import-subscriptions.mjs subscriptions.json > subscriptions.sql.import
//   npx wrangler d1 execute tender-relay --remote --file=subscriptions.sql.import

import fs from 'node:fs';

const file = process.argv[2];
if (!file) { console.error('usage: node scripts/import-subscriptions.mjs <subscriptions.json>'); process.exit(1); }
const subs = JSON.parse(fs.readFileSync(file, 'utf8'));
const q = (v) => (v === undefined || v === null ? 'NULL' : `'${String(v).replace(/'/g, "''")}'`);
for (const [id, s] of Object.entries(subs)) {
  console.log(`INSERT OR IGNORE INTO subscriptions (id, platform, environment, token, vapid, secret, created) VALUES (${[id, s.platform, s.environment, s.token, s.vapid, s.secret, s.created].map(q).join(', ')});`);
}
console.error(`${Object.keys(subs).length} subscriptions`);
