// Video of a drive in the real app (real tiles + real OSRM road geometry) for the user: day then night.
// Writes sekkati/ai-review/shots/drive.webm (workflow converts to drive.mp4).
const { chromium } = require('playwright');
const http = require('http'), fs = require('fs'), path = require('path');
const ROOT = path.resolve(__dirname, '..'), OUT = path.join(ROOT, 'sekkati/ai-review/shots');
fs.mkdirSync(OUT, { recursive: true });
const TYPES = { '.html': 'text/html', '.js': 'application/javascript', '.json': 'application/json', '.png': 'image/png', '.webmanifest': 'application/json' };
const srv = http.createServer((q, s) => {
  let f = path.join(ROOT, decodeURIComponent(q.url.split('?')[0])); if (f.endsWith('/')) f += 'index.html';
  fs.readFile(f, (e, d) => { if (e) { s.writeHead(404); s.end(); return; } s.writeHead(200, { 'Content-Type': TYPES[path.extname(f)] || 'text/plain' }); s.end(d); });
}).listen(8091);
const wait = ms => new Promise(r => setTimeout(r, ms));
const hav = (a, b) => { const R = 6371000, r = Math.PI / 180, dl = (b[1] - a[1]) * r, dp = (b[0] - a[0]) * r; const x = Math.sin(dp / 2) ** 2 + Math.cos(a[0] * r) * Math.cos(b[0] * r) * Math.sin(dl / 2) ** 2; return 2 * R * Math.asin(Math.sqrt(x)); };
const brg = (a, b) => { const r = Math.PI / 180, y = Math.sin((b[1] - a[1]) * r) * Math.cos(b[0] * r), x = Math.cos(a[0] * r) * Math.sin(b[0] * r) - Math.sin(a[0] * r) * Math.cos(b[0] * r) * Math.cos((b[1] - a[1]) * r); return (Math.atan2(y, x) / r + 360) % 360; };

(async () => {
  // Maadi -> Garden City through real streets with a few turns
  let geo;
  try {
    const r = await fetch('https://router.project-osrm.org/route/v1/driving/31.2585,29.9605;31.2310,30.0365?overview=full&geometries=geojson');
    geo = (await r.json()).routes[0].geometry.coordinates.map(c => [c[1], c[0]]);
  } catch (e) { geo = Array.from({ length: 80 }, (_, i) => [29.9890 + i * 0.00045, 31.2310 - i * 0.00004]); }
  // resample every 13 m (≈ 47 km/h at 1 fix/s)
  const P = [geo[0]]; let carry = 0;
  for (let i = 1; i < geo.length; i++) { const a = geo[i - 1], b = geo[i], d = hav(a, b); let t = 13 - carry;
    while (t <= d) { P.push([a[0] + (b[0] - a[0]) * t / d, a[1] + (b[1] - a[1]) * t / d]); t += 13; } carry = d - (t - 13); }
  const b = await chromium.launch();
  const ctx = await b.newContext({ viewport: { width: 390, height: 844 }, locale: 'ar-EG', recordVideo: { dir: OUT, size: { width: 390, height: 844 } } });
  await ctx.addInitScript(() => {
    window.__cb = null;
    navigator.geolocation.watchPosition = cb => { window.__cb = cb; return 7; };
    navigator.geolocation.getCurrentPosition = cb => cb({ timestamp: Date.now(), coords: { latitude: 29.9605, longitude: 31.2585, accuracy: 5 } });
    navigator.geolocation.clearWatch = () => {};
    try { localStorage.setItem('spotsInit', 'true'); localStorage.setItem('onboarded', 'true'); } catch (e) {}
  });
  const page = await ctx.newPage();
  await page.goto('http://localhost:8091/sekkati/'); await wait(6000);
  await page.evaluate(() => { window.__night = false; window.isNight = () => window.__night; setMapFull(false); $('freeGo').click(); });
  const all = P.map(p => [p[1], p[0]]);
  const N = Math.min(P.length - 1, 70);
  for (let i = 0; i < N; i++) {
    if (i === Math.floor(N / 2)) await page.evaluate(() => { window.__night = true; });
    const h = brg(P[i], P[Math.min(i + 1, P.length - 1)]);
    await page.evaluate(([la, lo, h, i, all]) => {
      window.__cb && window.__cb({ timestamp: Date.now(), coords: { latitude: la, longitude: lo, accuracy: 5, speed: 13, heading: h } });
      drawRoutes([{ coords: all.slice(0, i + 1), c: isDark() ? '#5a6170' : '#a0a4aa', cc: isDark() ? '#2c323c' : '#80868b', w: 9 },
                  { coords: all.slice(i), c: navBlue(), cc: navBlueC(), w: 11, g: isDark() }].filter(x => x.coords.length > 1));
    }, [P[i][0], P[i][1], h, i, all]);
    await wait(1000);
  }
  await wait(1500);
  const v = page.video(); await ctx.close(); fs.renameSync(await v.path(), path.join(OUT, 'drive.webm'));
  await b.close(); srv.close(); console.log('video ok', N, 'fixes');
})().catch(e => { console.error(e); process.exit(1); });
