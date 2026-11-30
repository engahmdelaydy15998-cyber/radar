const { chromium } = require('playwright'); const fs = require('fs'), path = require('path');
const S = __dirname, ML = path.join(S, '../ml/node_modules/maplibre-gl/dist/');
// طريق منحني في القاهرة
const P = []; let lat = 30.0444, lon = 31.2357, h = 20;
for (let i = 0; i < 400; i++){ h += i > 60 && i < 160 ? 0.9 : i > 220 && i < 300 ? -1.2 : 0; const d = 60 / 3.6 * 0.25; lat += d * Math.cos(h * Math.PI / 180) / 111320; lon += d * Math.sin(h * Math.PI / 180) / (111320 * Math.cos(lat * Math.PI / 180)); P.push([lon, lat, h]); }
const feats = [{type:'Feature', properties:{}, geometry:{type:'LineString', coordinates:P.map(p => [p[0], p[1]])}}];
for (let k = -30; k <= 30; k++) feats.push({type:'Feature', properties:{g:1}, geometry:{type:'LineString', coordinates:[[31.2357 + k * 0.0008, 30.03], [31.2357 + k * 0.0008, 30.07]]}}, {type:'Feature', properties:{g:1}, geometry:{type:'LineString', coordinates:[[31.21, 30.0444 + k * 0.0008], [31.27, 30.0444 + k * 0.0008]]}});
const style = {version:8, sources:{r:{type:'geojson', data:{type:'FeatureCollection', features:feats}}}, layers:[{id:'bg', type:'background', paint:{'background-color':'#eef0f3'}}, {id:'g', type:'line', source:'r', filter:['has', 'g'], paint:{'line-color':'#c9ced6', 'line-width':2}}, {id:'road', type:'line', source:'r', filter:['!', ['has', 'g']], paint:{'line-color':'#fff', 'line-width':14}}]};
(async () => {
  const b = await chromium.launch({args:['--use-gl=swiftshader', '--enable-unsafe-swiftshader']});
  for (const name of process.argv.slice(2)){
    const ctx = await b.newContext({viewport:{width:390, height:760}, deviceScaleFactor:1, recordVideo:{dir:path.join(S, 'vid-' + name), size:{width:390, height:760}}});
    await ctx.route('https://unpkg.com/**', r => { const f = r.request().url().endsWith('.css') ? 'maplibre-gl.css' : 'maplibre-gl.js'; r.fulfill({path:ML + f}); });
    await ctx.route(/openfreemap|tile\.openstreetmap|arcgis/, r => r.request().url().includes('styles') ? r.fulfill({json:style}) : r.abort());
    await ctx.route(/^https?:\/\/(?!sekkati\.local)/, r => r.request().url().includes('unpkg') ? r.fallback() : r.abort());
    await ctx.route('http://sekkati.local/**', r => { const u = new URL(r.request().url()).pathname.slice(1) || name + '.html'; const f = u === 'index.html' ? name + '.html' : u; const fp = fs.existsSync(path.join(S, f)) ? path.join(S, f) : path.join('/home/user/radar/sekkati', f); fs.existsSync(fp) ? r.fulfill({path:fp}) : r.fulfill({status:404, body:''}); });
    await ctx.addInitScript(P => {
      localStorage.setItem('sekkati-onb', '1'); localStorage.setItem('onboarded', '1');
      let i = 0, cbs = [];
      const geo = {getCurrentPosition(ok){ ok(fix()); }, watchPosition(ok){ cbs.push(ok); return 1; }, clearWatch(){}};
      function fix(){ const p = P[Math.min(i, P.length - 1)], n = () => (Math.random() - 0.5) * 6 / 111320; return {timestamp:Date.now(), coords:{latitude:p[1] + n(), longitude:p[0] + n(), accuracy:5, speed:60 / 3.6, heading:p[2]}}; }
      Object.defineProperty(navigator, 'geolocation', {value:geo});
      setInterval(() => { i += 4; const f = fix(); cbs.forEach(c => c(f)); }, 1000);   // نقطة كل ثانية زي الموبايل
      window.__log = []; const tick = () => { try { const c = map.getCenter(); __log.push([performance.now(), c.lng, c.lat, map.getBearing()]); } catch(e){} requestAnimationFrame(tick); }; requestAnimationFrame(tick);
    }, P);
    const pg = await ctx.newPage(); pg.on('pageerror', e => console.log(name, 'ERR', e.message));
    await pg.goto('http://sekkati.local/index.html'); await pg.waitForTimeout(2500);
    await pg.evaluate(() => { document.querySelectorAll('.modal,#onb,#welcome').forEach(e => e.hidden = true); startFree(true); });
    for (let q = 0; q < 7; q++){ await pg.waitForTimeout(2000); console.log(name, q, await pg.evaluate(() => [camFree, $('recenter').hidden, !!document.querySelector('.mk.me')]).catch(e => e.message)); }
    const L = await pg.evaluate(() => __log.slice(-500));
    // كام متر بتتحرك الخريطة في كل فريم
    const st = []; for (let k = 1; k < L.length; k++){ const a = L[k-1], c = L[k]; st.push(Math.hypot((c[1] - a[1]) * 96000, (c[2] - a[2]) * 111320)); }
    const moving = st.filter(x => x > 0.05).length, mx = Math.max(...st);
    console.log(name, 'frames', st.length, 'frames-with-motion', moving, (100 * moving / st.length).toFixed(0) + '%', 'max-step-m', mx.toFixed(2));
    await pg.screenshot({path:path.join(S, name + '.png')});
    await ctx.close();
  }
  await b.close();
})();
