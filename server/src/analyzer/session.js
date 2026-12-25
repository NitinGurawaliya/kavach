// One protected call: keeps the transcript, scores it as it grows,
// and decides when to warn. The risk level only goes up during a call,
// so a scammer who calms down mid-call does not clear the warning.
import { EventEmitter } from 'node:events';
import { randomUUID } from 'node:crypto';
import { scanRules, guessScamType, rulesAreCertain, rulesAreStrong } from './rules.js';
import { judgeTranscript, quoteIsReal } from './llm.js';
import { AI_CUT_AT } from './autocut.js';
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
    this.aiVerified = false; // at least one of the AI's quotes is really in the transcript
    this.aiScamChecks = 0; // how many checks in a row said scam, with real quotes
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

    this._llmInFlight = null; // the running check
    this._judgedHitIds = new Set();
    this._llmTimer = null;
    this._lastLlmAt = 0;
    this._charsAtLastLlm = 0;
    this._hitIdsAtLastLlm = new Set();
  }

  get transcript() {
    return this.lines.map((l) => l.text).join(' ');
  }

  /** The same, with who said it where that is known. */
  get script() {
    return this.lines.map((l) => (l.speaker ? `${l.speaker}: ${l.text}` : l.text)).join('\n');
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

  get _aiJudgedAllHits() {
    return Boolean(this.ai) && this.rules.hits.every((h) => this._judgedHitIds.has(h.id));
  }

  /** False without AI, or when it failed before it could judge every warning sign. */
  get aiDecides() {
    return this.useLlm && !(this.aiError && !this._aiJudgedAllHits);
  }

  /**
   * Word rules are fast but cannot tell a delivery OTP from a bank OTP, so the AI decides when it works:
   * until it has answered, and when it says safe, rules alone stay quiet. If there are many warning
   * signs they still show a caution, in case the AI is slow or wrong. Without AI the rules decide.
   */
  _ruleRisk() {
    if (!this.aiDecides) return this.rules.score;
    const t = config.thresholds;
    const judged = this._aiJudgedAllHits;
    const speakUp = rulesAreStrong(this.rules.hits) || (judged && this.ai.risk >= t.caution);
    return Math.min(this.rules.score, speakUp ? t.scam - 1 : t.caution - 1);
  }

  _recompute() {
    // An AI verdict without one real quote may be made up: warn at most, unless the rules are certain too.
    const trusted = this.aiVerified || rulesAreCertain(this.rules.hits);
    const aiRisk = !this.ai ? 0 : trusted ? this.ai.risk : Math.min(this.ai.risk, config.thresholds.scam - 1);
    const sig = this.signalResult;
    let risk = Math.max(this._ruleRisk(), aiRisk);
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

  /** Is there enough new speech to ask again? Sooner once something suspicious was said. */
  _worthAsking() {
    const newChars = this.transcript.length - this._charsAtLastLlm;
    return this._newHit() || newChars >= (this.rules.hits.length ? 40 : 100);
  }

  _newHit() {
    return this.rules.hits.some((h) => !this._hitIdsAtLastLlm.has(h.id));
  }

  _maybeAskAi() {
    if (!this.useLlm) return;
    clearTimeout(this._llmTimer);
    // Wait for a short pause in speech, then ask, so we batch a few sentences. A new warning sign cannot wait.
    this._llmTimer = setTimeout(() => this._askAi(), this._newHit() ? 200 : 1200);
  }

  _askAi(force = false) {
    if (this._llmInFlight) return this._llmInFlight;
    if (!force && (this.endedAt || !this._worthAsking())) return null;
    const wait = (this._newHit() ? 1000 : 3500) - (Date.now() - this._lastLlmAt);
    if (!force && wait > 0) {
      this._llmTimer = setTimeout(() => this._askAi(), wait);
      return null;
    }
    this._llmInFlight = this._check().finally(() => {
      this._llmInFlight = null;
      // Speech may have arrived while we were waiting on the AI.
      if (!this.endedAt && this._worthAsking()) this._maybeAskAi();
    });
    return this._llmInFlight;
  }

  async _check() {
    const text = this.transcript;
    const hitIds = new Set(this.rules.hits.map((h) => h.id));
    this._lastLlmAt = Date.now();
    this._charsAtLastLlm = text.length;
    this._hitIdsAtLastLlm = hitIds;
    try {
      const ai = await this.judge(this.script, { signal: AbortSignal.timeout(8000) }); // then the rules take over
      const redFlags = ai.redFlags.filter((f) => quoteIsReal(f.quote, text));
      const invented = ai.redFlags.length - redFlags.length;
      if (invented) this.logEvent('ai', `Ignored ${invented} AI quote${invented > 1 ? 's' : ''} that nobody said`);
      this.ai = { ...ai, redFlags };
      this.aiVerified = redFlags.length > 0;
      this.aiScamChecks = this.aiVerified && ai.verdict === 'scam' && ai.risk >= AI_CUT_AT ? this.aiScamChecks + 1 : 0;
      this._judgedHitIds = hitIds;
      this.aiError = null;
    } catch (err) {
      this.aiError = err.message;
    }
    this._recompute();
  }

  /** Wait until the AI has judged everything said so far (used by demo mode and tests). */
  async settle() {
    if (!this.useLlm) return;
    await this._llmInFlight;
    clearTimeout(this._llmTimer);
    if (this.transcript.length !== this._charsAtLastLlm) await this._askAi(true);
    clearTimeout(this._llmTimer);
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
      : (this.level === 'safe' && ai ? [] : this.rules.hits).map((h) => ({ quote: h.quote, why: h.label }))).concat(signalFlags);
    return {
      id: this.id,
      source: this.source,
      label: this.label,
      startedAt: this.startedAt,
      endedAt: this.endedAt,
      lines: this.lines,
      risk: this.risk,
      level: this.level,
      scamType: (ai && ai.scamType) || (this.level === 'safe' && ai ? null : guessScamType(this.rules.hits)) || (this.signalResult.hits.some((h) => h.id.startsWith('remote')) ? 'Remote access / screen-share' : null),
      redFlags,
      ruleHits: this.rules.hits,
      ruleScore: this.rules.score,
      aiRisk: ai ? ai.risk : null,
      aiVerdict: ai ? ai.verdict : null,
      aiError: this.aiError,
      aiDecides: this.aiDecides,
      aiVerified: this.aiVerified,
      aiScamChecks: this.aiScamChecks,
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
