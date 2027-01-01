// Plays the animation of a system in a browser, with Amy's voice, and takes pictures:
//   tools/systemkit/heavy.sh browser node tools/systemkit/play.cjs <folder> <folder for the pictures> [scenario:step ...]
// Every step is shown once in light and in dark. It fails on any script error, when Amy does not get ready or does not speak,
// and when anything asks the computer's own voice to speak. Never block amy.js in a test: the page would then use that other voice.
const path = require('path'), fs = require('fs');
const { chromium } = require(path.resolve(__dirname, '../../node_modules/playwright'));

(async () => {
  const [folder, out, ...wanted] = process.argv.slice(2);
  if (!out) { console.error('usage: play.cjs <folder> <folder for the pictures> [scenario:step ...]'); process.exit(64); }
  fs.mkdirSync(out, { recursive: true });
  const browser = await chromium.launch(), problems = [];
  await Promise.all(['light', 'dark'].map(async theme => {
    const context = await browser.newContext({ viewport: { width: 1400, height: 900 } });      // its own: the theme is remembered per browser
    await context.addInitScript(() => {
      window.otherVoice = 0;
      if (window.speechSynthesis) SpeechSynthesis.prototype.speak = () => { window.otherVoice++; };
    });
    const page = await context.newPage();
    page.on('pageerror', e => problems.push(`${theme}: ${e.message}`));
    page.on('console', m => m.type() === 'error' && problems.push(`${theme}: ${m.text()}`));
    await page.addInitScript(t => localStorage.setItem('sd-theme', t), theme);
    await page.goto('file://' + path.resolve(folder, 'design/walkthrough/index.html'));
    if (theme === 'light') {                                  // one page is enough to hear her
      const amy = await page.evaluate(() => new Promise(done => {
        const a = window.amySpeech;
        if (!a) return done('amy.js was not loaded');
        if (!(a.chosen() || {}).amy) return done('the chosen voice is ' + (a.chosen() || {}).name);
        setTimeout(() => done('Amy did not speak within 60 seconds'), 60000);
        a.speak({ text: 'Hello.', onstart: () => done(a.chosen().name === 'Amy' ? 'ok' : 'another voice'), onerror: () => done('Amy failed') });
      }));
      if (amy !== 'ok') problems.push(amy); else console.log('voice: Amy speaks');
      await page.evaluate(() => window.amySpeech && window.amySpeech.cancel());
    }
    const sizes = await page.evaluate(() => Array.from({ length: window.__walkthrough.scenarios }, (_, i) => window.__walkthrough.steps(i)));
    const pictures = new Set(wanted.length ? wanted : sizes.slice(0, 4).map((n, i) => `${i}:${Math.min(n - 1, i + 2)}`));
    for (let i = 0; i < sizes.length; i++) {
      await page.evaluate(k => window.__walkthrough.select(k), i);
      for (let k = 0; k < sizes[i]; k++) {
        await page.evaluate(s => window.__walkthrough.show(s), k);
        if (pictures.has(`${i}:${k}`)) { await page.waitForTimeout(1900); await page.screenshot({ path: path.join(out, `${theme}-${i}-${k}.png`) }); }
      }
    }
    if (await page.evaluate(() => window.otherVoice)) problems.push(`${theme}: the computer's own voice was asked to speak`);
    console.log(`${theme}: ${sizes.length} scenarios, ${sizes.reduce((a, b) => a + b, 0)} steps`);
  }));
  await browser.close();
  [...new Set(problems)].forEach(p => console.error('PROBLEM ' + p));
  process.exit(problems.length ? 1 : 0);
})();
