// Tiny JSON-file store for families and devices. Loaded at start, written atomically
// (write a temp file, then rename) so a crash never leaves half a file.
import { mkdirSync, readFileSync, renameSync, writeFileSync, existsSync } from 'node:fs';
import { randomBytes, randomUUID, timingSafeEqual } from 'node:crypto';
import path from 'node:path';
import { normalizePhone } from './phone.js';

const token = () => randomBytes(32).toString('hex');

function safeEqual(a, b) {
  const x = Buffer.from(String(a || ''));
  const y = Buffer.from(String(b || ''));
  return x.length === y.length && x.length > 0 && timingSafeEqual(x, y);
}

export class FamilyStore {
  /** @param {string|null} dir directory for families.json, or null for memory only (tests) */
  constructor(dir) {
    this.file = dir ? path.join(dir, 'families.json') : null;
    this.families = [];
    this.debug = new Map(); // familyId -> [{at, deviceAt, msg}] (memory only)
    if (this.file && existsSync(this.file)) {
      try {
        this.families = JSON.parse(readFileSync(this.file, 'utf8')).families || [];
      } catch (err) {
        console.error(`Could not read ${this.file}: ${err.message}. Starting empty.`);
      }
    }
  }

  save() {
    if (!this.file) return;
    mkdirSync(path.dirname(this.file), { recursive: true });
    const tmp = `${this.file}.${process.pid}.tmp`;
    writeFileSync(tmp, JSON.stringify({ families: this.families }, null, 2));
    renameSync(tmp, this.file);
  }

  /**
   * @param {object} b body from the app's setup screen
   * @returns {object} the stored family (includes secrets: deviceToken, viewKey)
   */
  register(b) {
    const fam = {
      familyId: randomUUID().slice(0, 8),
      deviceToken: token(),
      viewKey: token().slice(0, 24),
      childName: String(b.childName || 'Family').slice(0, 60),
      childWhatsapp: normalizePhone(b.childWhatsapp),
      parentName: String(b.parentName || 'Parent').slice(0, 60),
      parentPhone: normalizePhone(b.parentPhone),
      language: b.language === 'en' ? 'en' : 'hi',
      consentAt: b.consentAt || null,
      createdAt: new Date().toISOString(),
    };
    this.families.push(fam);
    this.save();
    return fam;
  }

  byToken(t) {
    return this.families.find((f) => safeEqual(f.deviceToken, t)) || null;
  }

  byId(id) {
    return this.families.find((f) => f.familyId === id) || null;
  }

  byView(id, key) {
    const f = this.byId(id);
    return f && safeEqual(f.viewKey, key) ? f : null;
  }

  byParentPhone(phone) {
    const p = normalizePhone(phone);
    if (!p) return null;
    // Most recent registration wins if a phone was set up twice.
    return [...this.families].reverse().find((f) => f.parentPhone === p) || null;
  }

  addDebug(familyId, entries) {
    const list = this.debug.get(familyId) || [];
    for (const e of entries) {
      list.push({ at: Date.now(), deviceAt: e.t || null, msg: String(e.msg || e.message || '').slice(0, 500) });
    }
    while (list.length > 1000) list.shift();
    this.debug.set(familyId, list);
    return list.length;
  }

  getDebug(familyId) {
    return this.debug.get(familyId) || [];
  }
}

/** Fields safe to show on the family dashboard (no tokens). */
export function publicFamily(f) {
  return {
    familyId: f.familyId,
    childName: f.childName,
    parentName: f.parentName,
    parentPhone: f.parentPhone,
    language: f.language,
    consentAt: f.consentAt,
    createdAt: f.createdAt,
  };
}
