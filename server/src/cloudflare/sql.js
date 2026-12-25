// Storage in the Durable Object's built-in SQLite database.
import { FamilyStore } from '../store.js';

/** Same interface as FamilyStore; each family is one row. */
export class SqlFamilyStore extends FamilyStore {
  constructor(sql) {
    super(null);
    this.sql = sql;
    sql.exec('CREATE TABLE IF NOT EXISTS families (seq INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT UNIQUE NOT NULL, data TEXT NOT NULL)');
    this.families = sql.exec('SELECT data FROM families ORDER BY seq').toArray().map((r) => JSON.parse(r.data));
  }

  save(fam) {
    this.sql.exec('INSERT INTO families (id, data) VALUES (?, ?)', fam.familyId, JSON.stringify(fam));
  }
}

/** Same interface as RateLimiter, but it survives the object being unloaded when idle. */
export class SqlRateLimiter {
  constructor(sql, name, max, windowMs) {
    Object.assign(this, { sql, name, max, windowMs });
    sql.exec('CREATE TABLE IF NOT EXISTS rate_hits (name TEXT NOT NULL, key TEXT NOT NULL, at INTEGER NOT NULL)');
    sql.exec('CREATE INDEX IF NOT EXISTS rate_hits_lookup ON rate_hits (name, key, at)');
  }

  allowed(key, now = Date.now()) {
    const { n } = this.sql.exec('SELECT COUNT(*) AS n FROM rate_hits WHERE name = ? AND key = ? AND at > ?', this.name, key, now - this.windowMs).one();
    return n < this.max;
  }

  add(key, now = Date.now()) {
    this.sql.exec('DELETE FROM rate_hits WHERE name = ? AND at <= ?', this.name, now - this.windowMs);
    this.sql.exec('INSERT INTO rate_hits (name, key, at) VALUES (?, ?, ?)', this.name, key, now);
  }
}
