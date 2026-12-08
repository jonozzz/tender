// The relay's state in D1 (schema.sql): the subscriptions, and tokens shared by all instances.
// D1 has one primary, so a subscription can be used right after it is made; KV can take a
// minute to show a new key elsewhere, and a push that finds nothing answers 410, which makes
// Frigate drop the subscription for good.

export async function getSubscription(env, id) {
  return (await env.DB.prepare('SELECT * FROM subscriptions WHERE id = ?').bind(id).first()) ?? undefined;
}

export async function putSubscription(env, id, sub) {
  await env.DB.prepare(
    'INSERT OR REPLACE INTO subscriptions (id, platform, environment, token, vapid, secret, created) VALUES (?, ?, ?, ?, ?, ?, ?)',
  ).bind(id, sub.platform, sub.environment ?? null, sub.token, sub.vapid, sub.secret, sub.created).run();
}

export async function removeSubscription(env, id) {
  await env.DB.prepare('DELETE FROM subscriptions WHERE id = ?').bind(id).run();
}

export async function countSubscriptions(env) {
  return (await env.DB.prepare('SELECT COUNT(*) AS n FROM subscriptions').first('n')) ?? 0;
}

// A value kept for `seconds` across all of the Worker's instances, made by `make` when there
// is none (or it is too old). make may return { value, seconds } to set its own lifetime.
const memory = new Map();
export async function cached(env, key, seconds, make) {
  const now = Date.now();
  const hit = memory.get(key);
  if (hit && hit.until > now) return hit.value;
  const row = await env.DB.prepare('SELECT value, until FROM state WHERE key = ?').bind(key).first();
  if (row && row.until > now) {
    memory.set(key, row);
    return row.value;
  }
  let value = await make();
  if (typeof value === 'object') ({ value, seconds } = value);
  const fresh = { value, until: now + seconds * 1000 };
  await env.DB.prepare('INSERT OR REPLACE INTO state (key, value, until) VALUES (?, ?, ?)').bind(key, value, fresh.until).run();
  memory.set(key, fresh);
  return value;
}
