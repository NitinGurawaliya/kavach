// Phone numbers to E.164 (+<country><number>), India (+91) by default.
// Same rules as the app's PhoneNumbers.kt so both sides compare numbers the same way.

/**
 * @param {string} raw e.g. "098765 43210", "+91 98765-43210", "whatsapp:+9198..."
 * @param {string} [defaultCc] country code without '+', used for national numbers
 * @returns {string} E.164 or '' if it does not look like a phone number
 */
export function normalizePhone(raw, defaultCc = '91') {
  if (!raw) return '';
  let s = String(raw).trim().replace(/^whatsapp:/i, '').replace(/^tel:/i, '');
  const plus = s.startsWith('+');
  let digits = s.replace(/\D/g, '');
  if (!digits) return '';
  if (plus) return digits.length >= 8 ? `+${digits}` : '';
  if (digits.startsWith('00')) return `+${digits.slice(2)}`;
  if (digits.length === 11 && digits.startsWith('0')) digits = digits.slice(1); // 0 trunk prefix
  if (digits.length === 10) return `+${defaultCc}${digits}`;
  if (digits.length === 12 && digits.startsWith(defaultCc)) return `+${digits}`;
  return digits.length >= 8 ? `+${digits}` : '';
}

export function samePhone(a, b) {
  const x = normalizePhone(a);
  return Boolean(x) && x === normalizePhone(b);
}
