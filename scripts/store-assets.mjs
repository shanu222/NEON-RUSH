// Generates the Android launcher icons and the Google Play listing graphics.
//
//   npm run build && node scripts/store-assets.mjs
//
// Output:
//   store-listing/icon-512.png            Play Store app icon (512 x 512)
//   store-listing/feature-graphic.png     Play Store feature graphic (1024 x 500)
//   store-listing/screenshots/*.png       phone screenshots (1080 x 1920) taken from the real build
//   android/app/src/main/res/mipmap-*/ic_launcher.png   legacy launcher icons (Android 7)
//
// Uses playwright-core with a locally installed Edge or Chrome (or BROWSER_PATH).

import { createServer } from 'node:http';
import { readFile, mkdir } from 'node:fs/promises';
import { existsSync } from 'node:fs';
import { extname, join, normalize } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright-core';

const ROOT = fileURLToPath(new URL('..', import.meta.url));
const DIST = join(ROOT, 'dist');
const OUT = join(ROOT, 'store-listing');
const SHOTS = join(OUT, 'screenshots');
const RES = join(ROOT, 'android', 'app', 'src', 'main', 'res');
const PORT = 4180;
const TYPES = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml' };

const MARK = `
  <defs>
    <linearGradient id="g" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#36f1ff"/><stop offset="1" stop-color="#ff3ad2"/></linearGradient>
    <radialGradient id="glow" cx="50%" cy="42%" r="60%"><stop offset="0" stop-color="#2a1a6e"/><stop offset="1" stop-color="#0a0620"/></radialGradient>
    <filter id="blur" x="-30%" y="-30%" width="160%" height="160%"><feGaussianBlur stdDeviation="2.2"/></filter>
  </defs>`;
const TRACK = `
  <path d="M14 52L28 12h8l14 40" fill="none" stroke="url(#g)" stroke-width="5" stroke-linejoin="round" stroke-linecap="round" filter="url(#blur)" opacity="0.75"/>
  <path d="M14 52L28 12h8l14 40" fill="none" stroke="url(#g)" stroke-width="5" stroke-linejoin="round" stroke-linecap="round"/>
  <path d="M22 36h20M25 28h14" stroke="#ffc552" stroke-width="3"/>`;

/** Full-bleed square icon (the store and launchers apply their own mask). */
const iconSvg = (size) => `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${size}" viewBox="0 0 64 64">${MARK}
  <rect width="64" height="64" fill="url(#glow)"/>
  <g transform="translate(32 32) scale(0.86) translate(-32 -32)">${TRACK}</g></svg>`;

/** Rounded legacy launcher icon with transparent corners. */
const legacySvg = (size) => `<svg xmlns="http://www.w3.org/2000/svg" width="${size}" height="${size}" viewBox="0 0 64 64">${MARK}
  <rect x="3" y="3" width="58" height="58" rx="14" fill="url(#glow)"/>
  <g transform="translate(32 32) scale(0.78) translate(-32 -32)">${TRACK}</g></svg>`;

const featureHtml = `<!doctype html><html><head><style>
  html,body{margin:0;width:1024px;height:500px;overflow:hidden;background:#07041a;font-family:'Segoe UI',system-ui,Roboto,Arial,sans-serif}
  .bg{position:absolute;inset:0;background:
    radial-gradient(ellipse 70% 90% at 78% 110%,rgba(255,58,210,.45),transparent 60%),
    radial-gradient(ellipse 60% 80% at 20% -10%,rgba(54,241,255,.28),transparent 60%),
    linear-gradient(180deg,#0b0630 0%,#07041a 70%)}
  .grid{position:absolute;left:-50%;right:-50%;bottom:-40px;height:330px;transform:perspective(420px) rotateX(64deg);transform-origin:50% 0;
    background-image:linear-gradient(rgba(54,241,255,.55) 2px,transparent 2px),linear-gradient(90deg,rgba(255,58,210,.55) 2px,transparent 2px);
    background-size:64px 64px;mask-image:linear-gradient(180deg,transparent 0,#000 45%);-webkit-mask-image:linear-gradient(180deg,transparent 0,#000 45%)}
  .sun{position:absolute;left:50%;top:150px;width:300px;height:300px;margin-left:-150px;border-radius:50%;
    background:linear-gradient(180deg,#ffc552 0%,#ff3ad2 70%);opacity:.9;
    mask-image:repeating-linear-gradient(180deg,#000 0 22px,transparent 22px 30px);-webkit-mask-image:repeating-linear-gradient(180deg,#000 0 22px,transparent 22px 30px);
    filter:drop-shadow(0 0 40px rgba(255,58,210,.6))}
  .title{position:absolute;left:0;right:0;top:62px;text-align:center;font-weight:900;font-style:italic;letter-spacing:6px;line-height:.92}
  .neon{display:block;font-size:112px;color:#eaffff;text-shadow:0 0 10px #36f1ff,0 0 34px #36f1ff,0 0 70px rgba(54,241,255,.7)}
  .rush{display:block;font-size:132px;color:#fff0fb;text-shadow:0 0 10px #ff3ad2,0 0 34px #ff3ad2,0 0 70px rgba(255,58,210,.7)}
  .tag{position:absolute;left:0;right:0;bottom:34px;text-align:center;font-size:26px;font-weight:700;letter-spacing:5px;color:#ffc552;text-transform:uppercase;text-shadow:0 2px 14px #07041a,0 0 18px #07041a}
</style></head><body><div class="bg"></div><div class="sun"></div><div class="grid"></div>
<div class="title"><span class="neon">NEON</span><span class="rush">RUSH</span></div>
<div class="tag">Dodge &middot; Jump &middot; Slide &middot; Beat your best</div></body></html>`;

function serve() {
  return createServer(async (req, res) => {
    const rel = new URL(req.url, 'http://x').pathname.slice(1) || 'index.html';
    const file = normalize(join(DIST, rel));
    if (!file.startsWith(DIST) || !existsSync(file)) return void res.writeHead(404).end('not found');
    res.writeHead(200, { 'content-type': TYPES[extname(file)] ?? 'application/octet-stream' });
    res.end(await readFile(file));
  }).listen(PORT);
}

async function launch() {
  const opts = { headless: true };
  if (process.env.BROWSER_PATH) return chromium.launch({ ...opts, executablePath: process.env.BROWSER_PATH });
  for (const channel of ['msedge', 'chrome']) {
    try {
      return await chromium.launch({ ...opts, channel });
    } catch {
      // try next
    }
  }
  throw new Error('No Chromium-based browser found. Set BROWSER_PATH.');
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function renderSvg(browser, svg, size, path, transparent) {
  const page = await browser.newPage({ viewport: { width: size, height: size }, deviceScaleFactor: 1 });
  await page.setContent(`<html><body style="margin:0;background:${transparent ? 'transparent' : '#0a0620'}">${svg}</body></html>`);
  await page.screenshot({ path, omitBackground: transparent, clip: { x: 0, y: 0, width: size, height: size } });
  await page.close();
}

async function main() {
  if (!existsSync(join(DIST, 'index.html'))) throw new Error('dist/ not found: run "npm run build" first.');
  await mkdir(SHOTS, { recursive: true });
  const browser = await launch();
  const server = serve();
  try {
    // Icons
    await renderSvg(browser, iconSvg(512), 512, join(OUT, 'icon-512.png'), false);
    for (const [dir, size] of [['mdpi', 48], ['hdpi', 72], ['xhdpi', 96], ['xxhdpi', 144], ['xxxhdpi', 192]]) {
      await mkdir(join(RES, `mipmap-${dir}`), { recursive: true });
      await renderSvg(browser, legacySvg(size), size, join(RES, `mipmap-${dir}`, 'ic_launcher.png'), true);
    }

    // Feature graphic
    const fg = await browser.newPage({ viewport: { width: 1024, height: 500 }, deviceScaleFactor: 1 });
    await fg.setContent(featureHtml);
    await fg.screenshot({ path: join(OUT, 'feature-graphic.png') });
    await fg.close();

    // Phone screenshots from the real build: 360 x 640 CSS px at 3x = 1080 x 1920.
    const ctx = await browser.newContext({ viewport: { width: 360, height: 640 }, deviceScaleFactor: 3, hasTouch: true, isMobile: true });
    const page = await ctx.newPage();
    const snap = () => page.evaluate(() => window.__NEON_RUSH__.snapshot());
    const shot = (name) => page.screenshot({ path: join(SHOTS, name) });
    // Fast-forwarding stacks up toasts and leaves the first-run hint on screen.
    const tidy = () =>
      page.evaluate(() => {
        document.getElementById('hint').hidden = true;
        document.getElementById('toasts').replaceChildren();
      });
    const waitState = async (state) => {
      for (let i = 0; i < 400; i++) {
        if ((await snap()).state === state) return;
        await sleep(25);
      }
      throw new Error(`timed out waiting for ${state}`);
    };

    await page.goto(`http://127.0.0.1:${PORT}/index.html?debug=1&seed=7`);
    await waitState('menu');
    await sleep(600);
    await shot('1-menu.png');

    await page.click('#btn-howto');
    await sleep(300);
    await shot('5-how-to-play.png');
    await page.click('#panel-howto [data-close]');

    await page.click('#btn-play');
    await waitState('playing');
    await page.evaluate(() => window.__NEON_RUSH__.setInvulnerable(true));
    await page.evaluate(() => window.__NEON_RUSH__.fastForward(9));
    await tidy();
    await sleep(1400);
    await tidy();
    await shot('2-run.png');
    await page.evaluate(() => window.__NEON_RUSH__.fastForward(60));
    await tidy();
    await sleep(1400);
    await tidy();
    await shot('3-speed.png');
    await page.evaluate(() => window.__NEON_RUSH__.fastForward(120));
    await tidy();
    await sleep(1400);
    await tidy();
    await shot('4-high-speed.png');

    await page.evaluate(() => window.__NEON_RUSH__.setInvulnerable(false));
    await waitState('gameover');
    await sleep(1500);
    await shot('6-game-over.png');
    await ctx.close();
  } finally {
    await browser.close();
    server.close();
  }
  console.log(`Store assets written to ${OUT}`);
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
