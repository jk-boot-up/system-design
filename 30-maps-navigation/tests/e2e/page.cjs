// Uses the map page in Chromium as a person would. Needs the compose stack: NODE_PATH=<folder with playwright>/node_modules node tests/e2e/page.cjs [folder for pictures]
const { chromium } = require('playwright');
const url = process.env.NAVIGATION1 || 'http://localhost:22081', out = process.argv[2];
const check = (ok, what) => { if (!ok) throw new Error('FAIL: ' + what); console.log('  ' + what); };

(async () => {
  const browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: 1360, height: 860 } });
  const problems = [];
  page.on('console', m => { if (m.type() === 'error') problems.push(m.text()); });
  page.on('pageerror', e => problems.push(e.message));
  const picture = async name => { await page.waitForTimeout(900); if (out) await page.screenshot({ path: `${out}/${name}.png` }); };
  try {
    await page.goto(url);
    await page.waitForSelector('.leg');
    await page.waitForFunction(() => +document.getElementById('map').dataset.painted > 3);
    check(await page.locator('.leg').count() >= 1, 'a route is shown on opening');
    check((await page.locator('#steps li').first().textContent()).startsWith('Head '), 'with directions');
    // The canvas is one picture, so look at its colours: water, land and the route must all be there.
    const colours = await page.evaluate(() => { const c = document.getElementById('map'), d = c.getContext('2d').getImageData(0, 0, c.width, c.height).data, seen = {}; for (let i = 0; i < d.length; i += 4) { const k = `${d[i]},${d[i + 1]},${d[i + 2]}`; seen[k] = (seen[k] || 0) + 1; } return seen; });
    check(colours['159,198,204'] > 500 && colours['232,237,227'] > 500 && colours['90,44,160'] > 200, 'water, land and route are painted');
    await picture('directions');

    await page.fill('#to', 'stadium');
    await page.waitForSelector('#to-list li');
    const before = await page.locator('.leg').first().textContent();
    await page.press('#to', 'Enter');
    await page.waitForFunction(t => document.querySelector('.leg') && document.querySelector('.leg').textContent !== t, before);
    check(await page.inputValue('#to') === 'Stadium', 'a destination is found by name and Enter');

    await page.selectOption('#when', '17');
    await page.waitForFunction(() => document.querySelector('.leg').textContent.includes('usual traffic for that hour'));
    check(true, 'a later departure uses the usual traffic of that hour');
    await page.selectOption('#when', 'now');

    await page.click('#tab-compare');
    await page.waitForSelector('.method');
    check(await page.locator('.method').count() >= 4, 'the searches are compared');
    await page.waitForTimeout(1600);
    await picture('searches');

    await page.click('#tab-trace');
    await page.click('#drive');
    await page.waitForFunction(() => /\d+ %/.test(document.getElementById('trace-result').textContent));
    const share = +(await page.textContent('#trace-result')).match(/(\d+) %/)[1];
    check(share >= 80, `map matching finds the streets again (${share} %)`);
    await picture('matching');

    await page.click('#tab-route');
    await page.mouse.click(800, 300);
    await page.mouse.click(1000, 520);
    await page.waitForSelector('.leg');
    check(await page.inputValue('#from') === 'Point on the map', 'two clicks on the map set start and destination');
    for (let i = 0; i < 3; i++) await page.click('#in');
    await page.waitForTimeout(900);
    await picture('close');

    await page.setViewportSize({ width: 390, height: 844 });
    await page.click('#home', { force: true });
    await picture('phone');
    const wide = await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth);
    check(wide, 'on a phone nothing sticks out');
    check(problems.length === 0, 'no errors in the console' + (problems.length ? ': ' + problems.join(' | ') : ''));
    console.log('OK');
  } finally { await browser.close(); }
})().catch(e => { console.error(e.message); process.exit(1); });
