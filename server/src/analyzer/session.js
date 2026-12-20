// One protected call: keeps the transcript, scores it as it grows,
// and decides when to warn. The risk level only goes up during a call,
// so a scammer who calms down mid-call does not clear the warning.
import { EventEmitter } from 'node:events';
import { randomUUID } from 'node:crypto';
import { scanRules, guessScamType } from './rules.js';
import { judgeTranscript } from './llm.js';
import { scoreSignals } from './signals.js';
import { config, features } from '../config.js';

const LEVELS = ['safe', 'caution', 'scam'];

export class CallSession extends EventEmitter {
  /**
   * @param {object} opts
   * @param {'call'|'demo'} [opts.source]
   * @param {string} [opts.label] what to show in the dashboard
   * @param {(text: string) => Promise<object>} [opts.judge] AI judge, injectable for tests
   * @param {boolean} [opts.useLlm]
   * @param {string} [opts.familyId] family this call belongs to (app-protected calls)
   * @param {boolean} [opts.test] setup-screen test call: analysed, never alerts or cuts
   * @param {string} [opts.otherNumber] the unknown caller's number, from the app
   */
  constructor(opts = {}) {
    super();
    this.id = randomUUID().slice(0, 8);
    this.source = opts.source || 'call';
    this.label = opts.label || 'Unknown caller';
    this.judge = opts.judge || judgeTranscript;
    this.useLlm = opts.useLlm ?? features.llm;
    this.startedAt = Date.now();
    this.endedAt = null;
    this.lines = [];
    this.rules = { score: 0, hits: [] };
    this.ai = null;
    this.aiError = null;
    this.risk = 0;
    this.level = 'safe';
    this.alerts = [];
    this.familyId = opts.familyId || null;
    this.test = Boolean(opts.test);
    this.otherNumber = opts.otherNumber || '';
    this.fromContact = false;
    this.mode = opts.mode || 'audio'; // 'audio' (Kavach line merged) | 'signals-only'
    this.signals = {};
    this.signalResult = { add: 0, floor: 0, hits: [] };
    this.cut = null;
    this.events = []; // timeline: merges, signals, level changes, cuts

    this._llmInFlight = false;
    this._llmTimer = null;
    this._lastLlmAt = 0;
    this._charsAtLastLlm = 0;
    this._hitIdsAtLastLlm = new Set();
  }

  get transcript() {
    return this.lines.map((l) => l.text).join(' ');
  }

  /** Add a finished piece of speech from the call. */
  addText(text, speaker = null) {
    const clean = String(text || '').trim();
    if (!clean) return;
    this.lines.push({ t: Date.now() - this.startedAt, text: clean, speaker });
    this.rules = scanRules(this.transcript);
    this._recompute();
    this._maybeAskAi();
  }

  /** Merge the latest on-device signals from the app and rescore. */
  applySignals(signals = {}) {
    this.signals = { ...this.signals, ...signals };
    const before = new Set(this.signalResult.hits.map((h) => h.id));
    this.signalResult = scoreSignals(this.signals);
    for (const h of this.signalResult.hits) if (!before.has(h.id)) this.logEvent('signal', h.why);
    this._recompute();
  }

  logEvent(kind, text) {
    this.events.push({ t: Date.now() - this.startedAt, kind, text });
    if (this.events.length > 200) this.events.shift();
  }

  markCut(decision) {
    this.cut = { at: Date.now() - this.startedAt, reason: decision.reason, evidence: decision.evidence };
    this.logEvent('cut', decision.reason);
    this.emit('update', this.snapshot());
  }

  _recompute() {
    const aiRisk = this.ai ? this.ai.risk : 0;
    const sig = this.signalResult;
    let risk = Math.max(this.rules.score, aiRisk);
    if (risk > 0 || sig.add > 0) risk = Math.min(100, risk + sig.add);
    risk = Math.max(risk, sig.floor);
    this.risk = Math.max(this.risk, risk); // never drops during a call

    const t = config.thresholds;
    const next = this.risk >= t.scam ? 'scam' : this.risk >= t.caution ? 'caution' : 'safe';
    const changed = LEVELS.indexOf(next) > LEVELS.indexOf(this.level);
    if (changed) {
      this.level = next;
      this.logEvent('level', `${next} (${this.risk}%)`);
    }

    this.emit('update', this.snapshot());
    if (changed) this.emit('level', this.level, this.snapshot());
  }

  _maybeAskAi() {
    if (!this.useLlm) return;
    clearTimeout(this._llmTimer);
    // Wait for a short pause in speech, then ask, so we batch a few sentences.
    this._llmTimer = setTimeout(() => this._askAi(), 1200);
  }

  async _askAi(force = false) {
    if (this._llmInFlight) return;
    const text = this.transcript;
    const newChars = text.length - this._charsAtLastLlm;
    const newHit = this.rules.hits.some((h) => !this._hitIdsAtLastLlm.has(h.id));
    const sinceLast = Date.now() - this._lastLlmAt;
    if (!force && !(newHit || newChars >= 100)) return;
    if (!force && sinceLast < 3500) {
      this._llmTimer = setTimeout(() => this._askAi(), 3500 - sinceLast);
      return;
    }

    this._llmInFlight = true;
    this._lastLlmAt = Date.now();
    this._charsAtLastLlm = text.length;
    this._hitIdsAtLastLlm = new Set(this.rules.hits.map((h) => h.id));
    try {
      this.ai = await this.judge(text);
      this.aiError = null;
    } catch (err) {
      this.aiError = err.message;
    } finally {
      this._llmInFlight = false;
    }
    this._recompute();
    // Speech may have arrived while we were waiting on the AI.
    if (this.transcript.length - this._charsAtLastLlm >= 100) this._maybeAskAi();
  }

  /** Wait for any pending AI check (used by demo mode and tests). */
  async settle() {
    clearTimeout(this._llmTimer);
    if (this.useLlm) await this._askAi(true);
  }

  end() {
    clearTimeout(this._llmTimer);
    this.endedAt = Date.now();
    this.emit('update', this.snapshot());
    this.emit('end', this.snapshot());
  }

  recordAlert(alert) {
    this.alerts.push({ at: Date.now() - this.startedAt, ...alert });
    this.emit('update', this.snapshot());
  }

  /** Everything the dashboard and alert messages need, in one plain object. */
  snapshot() {
    const ai = this.ai;
    const signalFlags = this.signalResult.hits.map((h) => ({ quote: '📱 ' + h.why, why: h.label, signal: true }));
    const redFlags = (ai && ai.redFlags.length
      ? ai.redFlags
      : this.rules.hits.map((h) => ({ quote: h.quote, why: h.label }))).concat(signalFlags);
    return {
      id: this.id,
      source: this.source,
      label: this.label,
      startedAt: this.startedAt,
      endedAt: this.endedAt,
      lines: this.lines,
      risk: this.risk,
      level: this.level,
      scamType: (ai && ai.scamType) || guessScamType(this.rules.hits) || (this.signalResult.hits.some((h) => h.id.startsWith('remote')) ? 'Remote access / screen-share' : null),
      redFlags,
      ruleHits: this.rules.hits,
      ruleScore: this.rules.score,
      aiRisk: ai ? ai.risk : null,
      aiVerdict: ai ? ai.verdict : null,
      aiError: this.aiError,
      parentMessageHi: ai ? ai.parentMessageHi : '',
      parentMessageEn: ai ? ai.parentMessageEn : '',
      familySummary: ai ? ai.familySummary : '',
      alerts: this.alerts,
      familyId: this.familyId,
      test: this.test,
      otherNumber: this.otherNumber,
      fromContact: this.fromContact,
      mode: this.mode,
      signals: this.signals,
      signalHits: this.signalResult.hits,
      cut: this.cut,
      events: this.events,
    };
  }
}
