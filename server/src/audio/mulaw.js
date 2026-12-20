// G.711 µ-law helpers. Twilio phone audio is 8 kHz µ-law, so the warning beep
// we play into the call has to be generated in the same format.

const BIAS = 0x84;
const CLIP = 32635;

export function linearToMulaw(sample) {
  let s = Math.max(-32768, Math.min(32767, Math.round(sample)));
  const sign = s < 0 ? 0x80 : 0;
  if (sign) s = -s;
  if (s > CLIP) s = CLIP;
  s += BIAS;
  let exponent = 7;
  for (let mask = 0x4000; (s & mask) === 0 && exponent > 0; exponent--, mask >>= 1);
  const mantissa = (s >> (exponent + 3)) & 0x0f;
  return ~(sign | (exponent << 4) | mantissa) & 0xff;
}

export function mulawToLinear(byte) {
  const u = ~byte & 0xff;
  const sign = u & 0x80;
  const exponent = (u >> 4) & 0x07;
  const mantissa = u & 0x0f;
  let sample = ((mantissa << 3) + BIAS) << exponent;
  sample -= BIAS;
  return sign ? -sample : sample;
}

/**
 * A warning pattern: `count` beeps of `toneMs`, separated by `gapMs` of silence.
 * Returns raw 8 kHz µ-law bytes.
 */
export function beepPattern({ count = 3, toneMs = 220, gapMs = 140, freq = 1000, volume = 0.45 } = {}) {
  const rate = 8000;
  const toneLen = Math.round((rate * toneMs) / 1000);
  const gapLen = Math.round((rate * gapMs) / 1000);
  const out = [];
  for (let b = 0; b < count; b++) {
    for (let i = 0; i < toneLen; i++) {
      // Short fade in/out so the beep does not click.
      const fade = Math.min(1, i / 80, (toneLen - i) / 80);
      out.push(linearToMulaw(Math.sin((2 * Math.PI * freq * i) / rate) * 32767 * volume * fade));
    }
    for (let i = 0; i < gapLen; i++) out.push(0xff); // µ-law silence
  }
  return Buffer.from(out);
}
