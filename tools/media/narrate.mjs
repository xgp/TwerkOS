// Speaks narration.json, one audio file per sentence, with the voice in voice.json.
//   node tools/media/narrate.mjs <output dir> [script.json]     (default: narration.json)
// A script may name its own ElevenLabs voice ("elevenlabs": { voice, voice_id }), over voice.json's.
// Writes <dir>/<scene>-<n>.<mp3|aiff> and <dir>/timing.json ({ scene: [seconds of each sentence] }).
// ElevenLabs needs ELEVENLABS_API_KEY (in the environment or local/.env); `say` is macOS's own.
// ENGINE=say|elevenlabs overrides voice.json's engine.
import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const here = (f) => new URL(f, import.meta.url);
const OUT = process.argv[2] ?? 'local/media/narration';
mkdirSync(OUT, { recursive: true });
const script = JSON.parse(readFileSync(process.argv[3] ?? here('narration.json')));
const { scenes } = script;
const config = JSON.parse(readFileSync(here('voice.json')));
// ENGINE=say drafts a take with macOS's voice (timing close to the final voice's) while the final voice is unavailable
const engine = process.env.ENGINE ?? config.engine;
const voice = { ...config[engine], ...(script[engine] ?? {}) };

/** The text as the voice should read it: each word of `words`, whole and in any case. */
const spoken = (text) =>
  Object.entries(voice.words ?? {}).reduce((t, [w, say]) => t.replace(new RegExp(`\\b${w}\\b`, 'gi'), say), text);

function apiKey() {
  if (process.env.ELEVENLABS_API_KEY) return process.env.ELEVENLABS_API_KEY;
  const env = here('../../local/.env');
  const line = existsSync(env) && readFileSync(env, 'utf8').split('\n').find((l) => l.startsWith('ELEVENLABS_API_KEY='));
  if (!line) throw new Error('ELEVENLABS_API_KEY is not set (environment or local/.env)');
  return line.slice('ELEVENLABS_API_KEY='.length).trim();
}

/** ElevenLabs, with the sentences either side as context so that the delivery is even. */
async function eleven(text, previous, next, file) {
  const res = await fetch(`https://api.elevenlabs.io/v1/text-to-speech/${voice.voice_id}?output_format=mp3_44100_128`, {
    method: 'POST',
    headers: { 'xi-api-key': apiKey(), 'Content-Type': 'application/json' },
    body: JSON.stringify({ text, model_id: voice.model, previous_text: previous, next_text: next }),
  });
  if (!res.ok) throw new Error(`ElevenLabs ${res.status}: ${await res.text()}`);
  writeFileSync(file, Buffer.from(await res.arrayBuffer()));
}

const seconds = (file) =>
  Number(execFileSync('ffprobe', ['-v', 'error', '-show_entries', 'format=duration', '-of', 'csv=p=0', file]).toString());

const all = scenes.flatMap((s) => s.sentences.map((text, i) => ({ scene: s.id, i, text: spoken(text) })));
const ext = engine === 'elevenlabs' ? 'mp3' : 'aiff';
// ONLY=scene-n,… speaks just those sentences again and keeps the other files and timings.
const only = process.env.ONLY?.split(',');
const timingFile = join(OUT, 'timing.json');
const timing = only && existsSync(timingFile) ? JSON.parse(readFileSync(timingFile)) : { _ext: ext };
for (const [k, { scene, i, text }] of all.entries()) {
  const file = join(OUT, `${scene}-${i}.${ext}`);
  if (only && !only.includes(`${scene}-${i}`)) continue;
  if (engine === 'elevenlabs') await eleven(text, all[k - 1]?.text, all[k + 1]?.text, file);
  else execFileSync('say', ['-v', voice.voice, '-o', file, text]);
  (timing[scene] ??= [])[i] = seconds(file);
}
writeFileSync(timingFile, JSON.stringify(timing, null, 2));
const total = all.reduce((a, { scene, i }) => a + timing[scene][i], 0);
console.log(`${all.length} sentences, ${total.toFixed(1)} s of speech (${engine}, ${voice.voice})`);
