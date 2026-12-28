// Make the timer's bell file from a recipe saved in the tool:  node render.mjs recipe.json out.mp3
// 24 kHz mono, 96 kbps constant, no bit reservoir, no Xing or ID3 header, starting at the strike.
import { createRequire } from 'module'; import { readFileSync } from 'fs'; import { spawnSync } from 'child_process';
const { TIMER, SR, render } = createRequire(import.meta.url)('./site/engine.js');
const [, , src, out] = process.argv; const p = { ...TIMER, ...JSON.parse(readFileSync(src, 'utf8')) };
const x = render(p);
const r = spawnSync('ffmpeg', ['-v','error','-y','-f','f32le','-ar',SR,'-ac','1','-i','-','-c:a','libmp3lame','-b:a','96k','-reservoir','0','-write_xing','0','-id3v2_version','0','-map_metadata','-1',out].map(String), { input: Buffer.from(x.buffer) });
if (r.status) throw Error(r.stderr);
const d = readFileSync(out); if (d.length % 288) throw Error('unexpected frame size'); for (let i = 0; i < d.length; i += 288) if (d[i] !== 255) throw Error('bad frame at ' + i);
console.log(out, d.length, 'bytes,', x.length / SR, 's');
