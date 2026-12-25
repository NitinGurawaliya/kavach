// Replaces iconv-lite, which does not load on Cloudflare. Express's body parser only needs these
// three functions, and Twilio and the app only send UTF-8.
export function encodingExists(encoding) {
  return /^utf-?8$/i.test(encoding);
}

export function getDecoder(encoding) {
  if (!encodingExists(encoding)) throw new Error(`Encoding not recognized: ${encoding}`);
  const decoder = new TextDecoder();
  return { write: (chunk) => decoder.decode(chunk, { stream: true }), end: () => decoder.decode() };
}

export function decode(buffer, encoding) {
  return getDecoder(encoding).write(buffer);
}
