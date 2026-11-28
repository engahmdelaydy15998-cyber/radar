// رحلة وهمية في التطبيق الحقيقي (GitHub runner عنده نت؛ الجلسة لأ): طريق OSRM حقيقي + رادارات OSM الحقيقية،
// والموقع بيتحرك كل ثانية بسرعات مختلفة (سرعة زيادة، تهدية مفاجئة، لجنة من بلاغ حد تاني) بالوقت الحقيقي.
// بيكتب sekkati/ai-review/sim/report.md: كل جملة اتقالت (الكيلو، السرعة، الكلام) + الأخطاء + صور.
// الطريق: SIM_FROM / SIM_TO (lat,lon) أو الافتراضي التجمع الخامس ← مدينة نصر.
const { chromium } = require('playwright');
const http = require('http'), fs = require('fs'), path = require('path');
const ROOT = path.resolve(__dirname, '..'), OUT = path.join(ROOT, 'sekkati/ai-review/sim');
fs.mkdirSync(OUT, { recursive: true });
const TYPES = { '.html': 'text/html', '.js': 'application/javascript', '.json': 'application/json', '.png': 'image/png', '.mp3': 'audio/mpeg', '.webmanifest': 'application/json' };
const srv = http.createServer((q, s) => {
  let f = path.join(ROOT, decodeURIComponent(q.url.split('?')[0])); if (f.endsWith('/')) f += 'index.html';
  fs.readFile(f, (e, d) => { if (e) { s.writeHead(404); s.end(); return; } s.writeHead(200, { 'Content-Type': TYPES[path.extname(f)] || 'text/plain' }); s.end(d); });
}).listen(8091);
const wait = ms => new Promise(r => setTimeout(r, ms));
const ll = (s, d) => (s || d).split(',').map(Number);
const FROM = ll(process.env.SIM_FROM, '30.0074,31.4913'), TO = ll(process.env.SIM_TO, '30.0729,31.3456');
const MAX_KM = +(process.env.SIM_KM || 14);
const CLIPS = (() => { try { return Object.fromEntries(Object.entries(JSON.parse(fs.readFileSync(path.join(ROOT, 'sekkati/voice/index.json'))).clips).map(([t, f]) => [f, t])); } catch (e) { return {}; } })();

(async () => {
  const b = await chromium.launch();
  const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, deviceScaleFactor: 1, locale: 'ar-EG' });
  await ctx.addInitScript(([la, lo]) => {
    window.__cb = null; window.__said = [];
    navigator.geolocation.watchPosition = cb => { window.__cb = cb; return 7; };
    navigator.geolocation.getCurrentPosition = cb => cb({ timestamp: Date.now(), coords: { latitude: la, longitude: lo, accuracy: 5 } });
    navigator.geolocation.clearWatch = () => {};
    try { localStorage.setItem('spotsInit', 'true'); } catch (e) {}
    // الصوت: نسجّل اللي اتقال ونخلّصه على طول (الكليبات mp3 وصوت المتصفح)
    const log = (k, v) => window.__said.push({ t: Date.now(), k, v });
    HTMLMediaElement.prototype.play = function () { log('clip', (this.src || '').split('/').pop()); setTimeout(() => this.dispatchEvent(new Event('ended')), 700); return Promise.resolve(); };
    if (window.speechSynthesis) speechSynthesis.speak = u => { log('tts', u.text); setTimeout(() => u.onend && u.onend(), 700); };
  }, FROM);
  const page = await ctx.newPage(); const errs = [];
  page.on('pageerror', e => errs.push(String(e)));
  const shot = async n => { await page.screenshot({ path: path.join(OUT, n + '.png') }); };

  await page.goto('http://localhost:8091/sekkati/');
  await wait(4000);
  const info = await page.evaluate(async ([a, z]) => {
    applyTheme('light');
    start = { lat: a[0], lon: a[1], name: 'البداية' }; dest = { lat: z[0], lon: z[1], name: 'الوجهة' };
    results = await computeRoutes(start, dest); showRoutes(0);
    await startNav(0);
    const n = nav;
    // TomTom مش موجود هنا (مفيش مفتاح): نحط حد سرعة ٨٠ على الطريق كله عشان نجرّب تنبيه السرعة
    n.lims = [{ a: 0, b: 1e9, max: 80 }];
    // لجنة من بلاغ حد تاني عند ٧٠٪ من أول ١٤ كم (تجربة "خلي بالك قدامك")
    const at = Math.min(n.total, 14000) * 0.7; let i = n.cum.findIndex(c => c >= at); if (i < 0) i = n.cum.length - 1;
    n.pois.push({ at: n.cum[i], lat: n.D[i].lat, lon: n.D[i].lon, kind: 'checkpoint', max: 0, src: 'shared' }); n.pois.sort((x, y) => x.at - y.at);
    return { total: n.total, via: n.via, adj: n.adj, routes: results.length, D: n.D.map(p => [p.lat, p.lon]), cum: n.cum,
             pois: n.pois.map(p => ({ at: Math.round(p.at), kind: p.kind, max: p.max || 0, src: p.src || '' })) };
  }, [FROM, TO]);
  console.log('route km', (info.total / 1000).toFixed(1), 'pois', info.pois.length);
  await wait(3000); await shot('1-start');

  // السرعة: ٦٥ في الأول، ٩٥ من ٢٥٪ لـ ٣٢٪ (فوق الحد ٨٠)، ٧٠ بعدها، تهدية لـ ١٢ عند ٥٠٪ لمدة ٢٠ ثانية، وتقف عند اللجنة
  const L = Math.min(info.total, MAX_KM * 1000), chk = info.pois.find(p => p.src === 'shared');
  const kmh = (s, slowT) => {
    const f = s / L;
    if (chk && s > chk.at - 120 && s < chk.at + 10) return 15;
    if (slowT > 0) return 12;
    return f < 0.08 ? 40 + f / 0.08 * 25 : f < 0.25 ? 65 : f < 0.32 ? 95 : f < 0.5 ? 72 : 70;
  };
  const at = s => { let i = info.cum.findIndex(c => c >= s); if (i < 0) i = info.D.length - 1; if (i < 1) i = 1;
    const a = info.D[i - 1], c = info.D[i], k = (s - info.cum[i - 1]) / Math.max(1, info.cum[i] - info.cum[i - 1]);
    const lat = a[0] + (c[0] - a[0]) * k, lon = a[1] + (c[1] - a[1]) * k;
    const y = Math.sin((c[1] - a[1]) * Math.PI / 180) * Math.cos(c[0] * Math.PI / 180), x = Math.cos(a[0] * Math.PI / 180) * Math.sin(c[0] * Math.PI / 180) - Math.sin(a[0] * Math.PI / 180) * Math.cos(c[0] * Math.PI / 180) * Math.cos((c[1] - a[1]) * Math.PI / 180);
    return { lat, lon, hd: (Math.atan2(y, x) * 180 / Math.PI + 360) % 360 }; };
  const marks = []; let s = 0, slowT = 0, slowDone = false, sec = 0, shots = { over: 0, chk: 0 };
  while (s < L && sec < 1500) {
    if (!slowDone && s > L * 0.5){ slowDone = true; slowT = 20; }
    const v = kmh(s, slowT); if (slowT > 0) slowT--;
    s += v / 3.6; sec++;
    const p = at(Math.min(s, info.total));
    await page.evaluate(([p, v]) => window.__cb && window.__cb({ timestamp: Date.now(), coords: { latitude: p.lat, longitude: p.lon, accuracy: 5, speed: v / 3.6, heading: p.hd } }), [p, v]);
    marks.push({ t: Date.now(), s, v });
    if (v === 95 && !shots.over && s > L * 0.29){ shots.over = 1; await shot('2-over-limit'); }
    if (chk && !shots.chk && chk.at - s < 400 && chk.at - s > 0){ shots.chk = 1; await shot('3-checkpoint-ahead'); }
    await wait(1000);
  }
  await wait(2000); await shot('4-end');
  const said = await page.evaluate(() => window.__said);
  const near = t => { let m = marks[0]; for (const x of marks) if (x.t <= t) m = x; return m || { s: 0, v: 0 }; };
  const rows = said.map(x => { const m = near(x.t), txt = x.k === 'clip' ? (CLIPS[x.v] || '(' + x.v + ')') : '🔈 ' + x.v;
    return `| ${(m.s / 1000).toFixed(2)} | ${Math.round(m.v)} | ${txt} |`; });
  const md = [
    '# رحلة وهمية: ' + new Date().toISOString().slice(0, 16).replace('T', ' '),
    '',
    `- الطريق: ${(info.total / 1000).toFixed(1)} كم${info.via ? ' عن طريق ' + info.via : ''}، ${info.routes} بدائل، التقدير ${Math.round(info.adj / 60)} د. اتمشى منه ${(Math.min(s, info.total) / 1000).toFixed(1)} كم في ${Math.round(sec / 60)} د.`,
    '- السرعة: ٦٥، وبعدين ٩٥ من ٢٥٪ لـ ٣٢٪ (الحد المزيف ٨٠)، وتهدية لـ ١٢ عند ٥٠٪، ووقفة عند لجنة من بلاغ حد تاني.',
    '- 🔈 = صوت الموبايل (مش متسجل بصوت Gemini). الكليبات المتسجلة مكتوب نصها.',
    '',
    '## اللي على الطريق (أول ' + MAX_KM + ' كم)',
    info.pois.filter(p => p.at <= L).map(p => `- ${(p.at / 1000).toFixed(2)} كم: ${p.kind}${p.max ? ' (الحد ' + p.max + ')' : ''}${p.src ? ' [' + p.src + ']' : ''}`).join('\n') || '- مفيش',
    '',
    '## اللي اتقال',
    '| كم | السرعة | الكلام |', '|---|---|---|', ...rows,
    '',
    '## أخطاء',
    errs.length ? errs.map(e => '- ' + e).join('\n') : '- مفيش',
  ].join('\n');
  fs.writeFileSync(path.join(OUT, 'report.md'), md + '\n');
  console.log(md.split('\n').slice(0, 60).join('\n'));
  await b.close(); srv.close();
})().catch(e => { console.error(e); process.exit(1); });
