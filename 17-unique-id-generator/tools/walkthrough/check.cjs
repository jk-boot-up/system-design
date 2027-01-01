// Plays every step of every scenario in each walkthrough and fails on any page or console error.
// Usage: node tools/walkthrough/check.cjs <index.html> [...]   (needs Playwright with Chromium)
const { chromium } = require('playwright');
(async () => {
  const browser = await chromium.launch();
  let failed = 0;
  for (const file of process.argv.slice(2)) {
    const page = await browser.newPage({ viewport: { width: 1400, height: 900 } });
    const errors = [];
    page.on('pageerror', e => errors.push(e.message));
    page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
    // Amy reads here too. Never block amy.js: the page would fall back to the voice of the computer, and macOS plays that aloud.
    await page.addInitScript(() => { window.otherVoice = 0; if (window.speechSynthesis) SpeechSynthesis.prototype.speak = () => { window.otherVoice++; }; });
    await page.goto('file://' + require('path').resolve(file));
    const total = await page.evaluate(() => window.__walkthrough.scenarios);
    let steps = 0;
    for (let s = 0; s < total; s++) {
      const n = await page.evaluate(i => { window.__walkthrough.select(i); return window.__walkthrough.steps(i); }, s);
      for (let i = 0; i < n; i++) { await page.evaluate(k => window.__walkthrough.show(k), i); steps++; }
    }
    for (const t of ['light', 'medium', 'dark']) await page.evaluate(x => document.querySelector(`[data-set-theme="${x}"]`).click(), t);
    if (!await page.evaluate(() => !!window.amySpeech && !!(window.amySpeech.chosen() || {}).amy)) errors.push('Amy is not the voice of this page');
    if (await page.evaluate(() => window.otherVoice)) errors.push('the voice of the computer was asked to speak');
    console.log(`${errors.length ? 'FAIL' : 'OK  '} ${file}: ${total} scenarios, ${steps} steps${errors.length ? ' — ' + errors.join(' | ') : ''}`);
    if (errors.length) failed++;
    await page.close();
  }
  await browser.close();
  process.exit(failed ? 1 : 0);
})();
