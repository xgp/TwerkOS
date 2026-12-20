// Joins the recorded walkthrough and the narration into an MP4.
//   node tools/media/assemble-narrated.mjs local/media/narration [name]   (default: walkthrough)
// Finds the frame where each sentence starts from the marker that record-narrated.mjs draws in the
// bottom 6px (the recording does not keep wall-clock time), places each sentence's audio there,
// crops the marker off and writes <dir>/walkthrough.mp4.
import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { join } from 'node:path';

const DIR = process.argv[2] ?? 'local/media/narration';
const NAME = process.argv[3] ?? 'walkthrough';
const VIDEO = join(DIR, `${NAME}.webm`);
const { cues } = JSON.parse(readFileSync(join(DIR, 'cues.json')));
const timing = JSON.parse(readFileSync(join(DIR, 'timing.json')));
const { width: W, height: H } = { width: 1280, height: 800 };
const BITS = 6, SQ = 8, MH = 6;

// Every frame's marker strip, as grey bytes, with its time.
const probe = execFileSync('ffprobe', ['-v', 'error', '-select_streams', 'v', '-show_entries', 'frame=best_effort_timestamp_time', '-of', 'csv=p=0', VIDEO], { maxBuffer: 1 << 28 })
  .toString().trim().split('\n').map(Number);
const strip = execFileSync('ffmpeg', ['-v', 'error', '-i', VIDEO, '-vf', `crop=${BITS * 2 * SQ}:${MH}:0:${H - MH},format=gray`, '-fps_mode', 'passthrough', '-f', 'rawvideo', '-'], { maxBuffer: 1 << 28 });
const frameBytes = BITS * 2 * SQ * MH;
const frames = strip.length / frameBytes;
if (frames !== probe.length) throw new Error(`frames ${frames} != timestamps ${probe.length}`);

/** The marker's number in a frame, or 0 when the strip is not a valid marker. */
function decode(f) {
  const px = (x) => strip[f * frameBytes + 3 * (BITS * 2 * SQ) + x]; // middle row
  let n = 0;
  for (let i = 0; i < BITS; i++) {
    const a = px(2 * i * SQ + SQ / 2), b = px((2 * i + 1) * SQ + SQ / 2);
    if (a > 200 && b < 55) n |= 1 << i;
    else if (!(a < 55 && b > 200)) return 0;
  }
  return n;
}
const starts = new Map();
for (let f = 0; f < frames; f++) {
  const n = decode(f);
  if (n && !starts.has(n)) starts.set(n, probe[f]);
}

const placed = cues.map((c, k) => {
  const at = starts.get(k + 1);
  if (at === undefined) throw new Error(`no frame for sentence ${k + 1} (${c.scene} ${c.i})`);
  return { ...c, video: at, file: join(DIR, `${c.scene}-${c.i}.${timing._ext ?? 'aiff'}`), len: timing[c.scene][c.i] };
});
// Where the video lost time while the page was busy, a sentence would run into the next: start the
// next one a little later instead, so that the voices never overlap.
for (let k = 0; k + 1 < placed.length; k++) {
  const over = placed[k].video + placed[k].len + 0.15 - placed[k + 1].video;
  if (over > 0) {
    if (over > 1) console.warn(`sentence ${k + 2} starts ${over.toFixed(2)} s after its frame: record again`);
    placed[k + 1].video += over;
  }
}
const drift = placed.at(-1).video - placed.at(-1).at;
console.log(`${placed.length} sentences placed; the video runs ${drift.toFixed(2)} s behind wall-clock time by the end`);

// Start at the first frame that already looks like the first scene, settled (half a second after its
// marker): the frames before it are the admin sign-in and the page the first card replaced, which the
// video squeezes into a few frames, so a fixed lead before the marker shows them as a flash.
const TW = 32, TH = 20;
const thumbs = execFileSync('ffmpeg', ['-v', 'error', '-t', String(placed[0].video + 1), '-i', VIDEO, '-vf', `scale=${TW}:${TH},format=gray`, '-fps_mode', 'passthrough', '-f', 'rawvideo', '-'], { maxBuffer: 1 << 28 });
const thumb = (f) => thumbs.subarray(f * TW * TH, (f + 1) * TW * TH);
const ref = probe.findIndex((t) => t >= placed[0].video + 0.5);
const diff = (a, b) => a.reduce((s, v, i) => s + Math.abs(v - b[i]), 0) / a.length;
const first = probe.findIndex((_, f) => f <= ref && diff(thumb(f), thumb(ref)) < 6);
const start = probe[first];
// and hold that frame a moment before the first sentence
const LEAD = Math.max(0, 0.3 - (placed[0].video - start));
const inputs = placed.flatMap((p) => ['-i', p.file]);
const mix = placed.map((p, k) => `[${k + 1}:a]adelay=${Math.max(0, Math.round((p.video - start + LEAD) * 1000))}:all=1[a${k}]`).join(';')
  + ';' + placed.map((_, k) => `[a${k}]`).join('') + `amix=inputs=${placed.length}:normalize=0,aresample=48000[aout]`;
const out = join(DIR, `${NAME}.mp4`);
execFileSync('ffmpeg', ['-v', 'error', '-y', '-ss', String(start), '-i', VIDEO, ...inputs,
  '-filter_complex', `[0:v]crop=${W}:${H - 2 * MH}:0:0,tpad=start_duration=${LEAD}:start_mode=clone,fps=25,format=yuv420p[vout];${mix}`,
  '-map', '[vout]', '-map', '[aout]', '-c:v', 'libx264', '-preset', 'slow', '-crf', '22',
  '-c:a', 'aac', '-b:a', '160k', '-movflags', '+faststart', '-shortest', out], { stdio: 'inherit' });
console.log(out);
