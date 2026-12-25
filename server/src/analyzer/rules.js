// Fast, explainable red-flag rules for Indian phone scams.
// Works on English, Hindi in Devanagari, and romanised Hinglish, because live
// transcripts of Indian calls mix all three. Every hit keeps the exact words
// that triggered it, so the dashboard can show *why* a call was flagged.

/**
 * Each category: id, label shown to the family, weight added to the score,
 * critical = asking for this alone is enough to call it a scam.
 */
export const CATEGORIES = [
  {
    id: 'otp_request',
    label: 'Asked for an OTP / verification code',
    weight: 45,
    critical: true,
    patterns: [
      /\bo\.?\s?t\.?\s?p\b/i,
      /\bone[\s-]?time[\s-]?pass(word|code)\b/i,
      /\bverification code\b/i,
      /\b(6|six|4|four)[\s-]?digit (code|number|otp)\b/i,
      /\bcode (aaya|aya|aayega|ayega|bataiye|batao|bolo|boliye|share|read)\b/i,
      /\b(message|sms) (me|mein|main) (jo|aaya|aya)\b/i,
      /(?<!\b(pin|area|promo|coupon|dress) ?)\bcode\b.{0,60}\b(bata|bhej|batao|tell me|send me)/i,
      /ओटीपी|ओ\s?टी\s?पी|कोड बता/u,
    ],
  },
  {
    id: 'card_pin',
    label: 'Asked for card number, CVV or PIN',
    weight: 40,
    critical: true,
    patterns: [
      /\bcvv\b/i,
      /\b(atm|upi|debit card|card) pin\b/i,
      /\bpin (number|batao|bataiye|bolo|boliye|share|enter)\b/i,
      /\b(card|debit card|credit card) (number|no\.?|ke number|ka number)\b/i,
      /\bexpiry (date)?\b/i,
      /\b(net ?banking|internet banking) (password|login|id)\b/i,
      /पिन (बता|नंबर)|सीवीवी|कार्ड नंबर/u,
    ],
  },
  {
    id: 'remote_access',
    label: 'Asked to install a screen-sharing / remote app',
    weight: 45,
    critical: true,
    patterns: [
      /\bany\s?desk\b/i,
      /\bteam\s?viewer\b/i,
      /\bquick\s?support\b/i,
      /\brust\s?desk\b/i,
      /\bscreen[\s-]?shar(e|ing)\b/i,
      /\b(apk|app) (download|install) (karo|kariye|karna|kijiye)\b/i,
      /स्क्रीन शेयर|ऐप डाउनलोड/u,
    ],
  },
  {
    id: 'digital_arrest',
    label: 'Threat of arrest / "digital arrest" / legal case',
    weight: 35,
    patterns: [
      /\bdigital(ly)? arrest\b/i,
      /\b(you are|you're|aap) (under arrest|arrest(ed)? ho)\b/i,
      /\barrest warrant\b/i,
      /\bgira?ftaa?r\b/i,
      /\bf\.?i\.?r\.? (darj|registered|lodged|filed|hui|hua)\b/i,
      /\bcase (registered|darj|filed) (against|aap par|on you)\b/i,
      /\bmoney laundering\b/i,
      /\b(drugs?|narcotics|md drugs|ganja) (found|mila|mile|nikla|nikle)\b/i,
      /\billegal (parcel|passport|items?|documents?)\b/i,
      /गिरफ्तार|डिजिटल अरेस्ट|एफआईआर|मनी लॉन्ड्रिंग/u,
    ],
  },
  {
    id: 'authority',
    label: 'Claims to be police / CBI / customs / RBI / TRAI',
    weight: 18,
    patterns: [
      /\bc\.?b\.?i\.?\b/i,
      /\bcrime branch\b/i,
      /\bcyber (cell|crime|police)\b/i,
      /\b(mumbai|delhi|local) police\b/i,
      /\bpolice (station|officer|inspector|se)\b/i,
      /\benforcement directorate\b/i,
      /\bn\.?c\.?b\.?\b/i,
      /\bcustoms?\b/i,
      /\bt\.?r\.?a\.?i\.?\b/i,
      /\br\.?b\.?i\.?\b/i,
      /\bincome tax (department|officer)\b/i,
      /\bsupreme court\b/i,
      /सीबीआई|पुलिस|कस्टम|आरबीआई|ट्राई|क्राइम ब्रांच/u,
    ],
  },
  {
    id: 'courier_parcel',
    label: 'Parcel / courier "seized" story',
    weight: 22,
    patterns: [
      /\bfed\s?ex\b/i,
      /\bdhl\b/i,
      /\b(parcel|package|courier) (seized|blocked|held|ruka|pakda|mein)\b/i,
      /\b(your|aapka|aapke naam ka) (parcel|package|courier)\b/i,
      /पार्सल|कूरियर/u,
    ],
  },
  {
    id: 'kyc_account',
    label: 'KYC / account or SIM will be blocked',
    weight: 25,
    patterns: [
      /\bk\.?y\.?c\.?\b/i,
      /\b(account|khata|card|sim) (will be |ho jayega |ho jaega )?(block|blocked|band|freeze|frozen|suspend|suspended|deactivat)/i,
      /\bpan card (update|link)\b/i,
      /\baadhaa?r (misuse|link|update|se link)\b/i,
      /\b(electricity|bijli) (connection )?(cut|kat|katega|kat jayegi|disconnect)/i,
      /केवाईसी|खाता बंद|सिम बंद|बिजली कट/u,
    ],
  },
  {
    id: 'secrecy_pressure',
    label: 'Pressure: secrecy, urgency, "don\'t cut the call"',
    weight: 22,
    patterns: [
      /\b(don'?t|do not) (tell|inform) (anyone|anybody|your (family|son|daughter|children))\b/i,
      /\bkisi ko (mat|na|nahi) (batana|bataiye|batao|bolna)\b/i,
      /\b(don'?t|do not) (disconnect|cut|hang up)\b/i,
      /\b(call|phone|video) (mat|na) (kaatna|katna|kaatiye|katiye|cut karna|cut kariye)\b/i,
      /\bstay on (the )?(call|line|video)\b/i,
      /\bkeep (the |your )?camera on\b/i,
      /\b(right now|immediately|abhi turant|turant|jaldi)\b/i,
      /\bwithin \d+ (minutes|hours|mins)\b/i,
      /\bwarna\b|\botherwise you will\b/i,
      /किसी को मत बता|फोन मत काट|तुरंत|वरना/u,
    ],
  },
  {
    id: 'payment_transfer',
    label: 'Asked to send / transfer money',
    weight: 30,
    patterns: [
      /\b(transfer|send|bhejo|bhejiye|daalo|daaliye) (the )?(money|amount|paise|paisa|rupees|rs\.?)\b/i,
      /\b(money|amount|paise|paisa) (transfer|bhejo|bhejiye|send)\b/i,
      /\b(safe|secure|verification|rbi|government|sarkari) account\b/i,
      /\b(verification|processing|clearance|security) (fee|amount|deposit|charge)\b/i,
      /\bgift cards?\b/i,
      /\bscan (the |this |ye |yeh )?qr\b/i,
      /\bcollect request\b/i,
      /\b(google ?pay|phone ?pe|paytm) (karo|kariye|kar do)\b/i,
      /पैसे (भेज|ट्रांसफर)|ट्रांसफर कर|क्यूआर स्कैन/u,
    ],
  },
  {
    id: 'prize_lottery',
    label: 'Prize / lottery / KBC',
    weight: 25,
    patterns: [
      /\blottery\b/i,
      /\bk\.?b\.?c\.?\b/i,
      /\byou (have |'ve )?won\b/i,
      /\blucky draw\b/i,
      /\b(prize|inaam|inam) (jeeta|jita|mila|won)\b/i,
      /लॉटरी|इनाम|केबीसी/u,
    ],
  },
  {
    id: 'family_emergency',
    label: 'Family emergency story (accident / jail / hospital)',
    weight: 20,
    patterns: [
      /\b(accident|hospital|jail|thana|lock-?up)\b/i,
      /\b(papa|mummy|maa|mom|dad),? (main|mai|it'?s me)\b/i,
      /\b(pakad|pakda) (liya|liye|lia)\b/i,
      /एक्सीडेंट|अस्पताल|जेल|थाने/u,
    ],
  },
];

const CRITICAL_FLOOR = 75; // one critical ask (OTP, PIN, remote app) is enough
const STRONG_COMBO_FLOOR = 85; // e.g. arrest threat + money

// A few words either side of the match, cut at word boundaries, for showing as evidence.
function snippet(text, index, length) {
  let start = Math.max(0, index - 35);
  let end = Math.min(text.length, index + length + 35);
  if (start > 0) {
    const space = text.indexOf(' ', start);
    if (space !== -1 && space < index) start = space + 1;
  }
  if (end < text.length) {
    const space = text.lastIndexOf(' ', end);
    if (space > index + length) end = space;
  }
  return `${start > 0 ? '…' : ''}${text.slice(start, end).trim()}${end < text.length ? '…' : ''}`;
}

// Things that make a request for an OTP, PIN or app clearly a scam even without the AI judge.
// Not here: parcels and urgency, because real delivery agents and drivers say those too.
const SCAM_CONTEXT = ['authority', 'kyc_account', 'digital_arrest', 'payment_transfer', 'prize_lottery'];

/** A secret or remote app was asked for AND something else about the call is wrong. Safe to act on without AI. */
export function rulesAreCertain(hits) {
  const critical = hits.filter((h) => h.critical);
  return critical.length >= 2 || (critical.length === 1 && hits.some((h) => SCAM_CONTEXT.includes(h.id)));
}

/** Too many warning signs to stay quiet, whatever the AI says. */
export function rulesAreStrong(hits) {
  const others = hits.filter((h) => !h.critical).reduce((sum, h) => sum + h.weight, 0);
  return rulesAreCertain(hits) || others >= 70;
}

/**
 * Scan a transcript and return a score (0-100) plus the evidence.
 * @param {string} text full transcript so far
 */
export function scanRules(text) {
  const hits = [];
  for (const cat of CATEGORIES) {
    let count = 0;
    let first = null;
    const matches = new Set();
    for (const re of cat.patterns) {
      const global = new RegExp(re.source, re.flags.includes('g') ? re.flags : re.flags + 'g');
      for (const m of text.matchAll(global)) {
        count += 1;
        if (matches.size < 6) matches.add(m[0]);
        if (!first) first = { match: m[0], quote: snippet(text, m.index, m[0].length) };
      }
    }
    if (count > 0) {
      hits.push({
        id: cat.id,
        label: cat.label,
        weight: cat.weight,
        critical: Boolean(cat.critical),
        count,
        match: first.match,
        matches: [...matches],
        quote: first.quote,
      });
    }
  }

  const ids = new Set(hits.map((h) => h.id));
  let score = 0;
  for (const h of hits) score += h.weight + Math.min(10, (h.count - 1) * 5);

  // Combinations that real callers almost never produce together.
  if (ids.has('authority') && ids.has('secrecy_pressure')) score += 15;
  if (ids.has('kyc_account') && ids.has('secrecy_pressure')) score += 10;
  if (hits.some((h) => h.critical)) score = Math.max(score, CRITICAL_FLOOR);
  if (
    (ids.has('digital_arrest') || ids.has('family_emergency') || ids.has('courier_parcel')) &&
    ids.has('payment_transfer')
  ) {
    score = Math.max(score, STRONG_COMBO_FLOOR);
  }

  return { score: Math.min(95, Math.round(score)), hits };
}

/** Guess the scam type from rule hits, for when the AI judge is unavailable. */
export function guessScamType(hits) {
  const ids = new Set(hits.map((h) => h.id));
  if (ids.has('digital_arrest') || (ids.has('authority') && ids.has('courier_parcel'))) return 'Digital arrest';
  if (ids.has('remote_access')) return 'Remote access / screen-share';
  if (ids.has('otp_request') || ids.has('card_pin')) return 'Bank OTP / card fraud';
  if (ids.has('kyc_account')) return 'KYC / account block';
  if (ids.has('prize_lottery')) return 'Lottery / prize';
  if (ids.has('family_emergency')) return 'Fake family emergency';
  if (ids.has('courier_parcel')) return 'Courier / parcel';
  if (ids.has('payment_transfer')) return 'Payment request';
  return null;
}
