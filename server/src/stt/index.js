// Picks the speech-to-text provider: STT_PROVIDER=sarvam (default), deepgram or gemini.
import { config } from '../config.js';
import { SarvamStream } from './sarvam.js';
import { DeepgramStream } from './deepgram.js';
import { GeminiStream } from './gemini.js';

export function createStt() {
  if (config.sttProvider === 'gemini') return new GeminiStream();
  return config.sttProvider === 'deepgram' ? new DeepgramStream() : new SarvamStream();
}
