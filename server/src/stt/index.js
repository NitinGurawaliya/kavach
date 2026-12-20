// Picks the speech-to-text provider: STT_PROVIDER=sarvam (default) or deepgram.
import { config } from '../config.js';
import { SarvamStream } from './sarvam.js';
import { DeepgramStream } from './deepgram.js';

export function createStt() {
  return config.sttProvider === 'deepgram' ? new DeepgramStream() : new SarvamStream();
}
