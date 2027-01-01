// The demo shop in a real browser: a payment through the provider's card field, two presses at once, a declined card, a late answer, a refund.
// Usage (stack is up): NODE_PATH=<folder with playwright> node tests/e2e/shop.cjs [folder for screenshots]
const { chromium } = require('playwright');
(async () => {
  const browser = await chromium.launch(), page = await browser.newPage({ viewport: { width: 1180, height: 860 } }), out = process.argv[2], errors = [];
  page.on('pageerror', e => errors.push(e.message));
  page.on('console', m => { if (m.type() === 'error') errors.push(m.text()); });
  await page.goto('http://localhost:20480');
  const field = page.frameLocator('#card'), status = page.locator('#status');
  const expect = async (what, wanted, ms = 45000) => {
    await page.waitForFunction(w => new RegExp(w).test(document.querySelector('#status').textContent), wanted, { timeout: ms });
    console.log(`ok: ${what}: ${await status.textContent()} ${await page.locator('#why').textContent()}`);
  };
  const pick = async last4 => { await field.locator('#pick option').first().waitFor({ state: 'attached' }); await field.locator('#pick').selectOption(await field.locator('#pick option').evaluateAll((os, l) => os.find(o => o.value.endsWith(l)).value, last4)); };
  const shot = name => out && page.screenshot({ path: `${out}/${name}.png`, fullPage: true });

  await pick('4242'); await page.click('#twice'); await expect('Pay pressed twice', '^CAPTURED');
  if (!/Pressed twice, 1 payment/.test(await page.locator('#why').textContent())) throw new Error('two presses, more than one payment');
  await page.waitForFunction(() => !document.querySelector('#refund').disabled);
  await page.click('#refund'); await expect('refund', '^REFUNDED');
  await page.waitForFunction(() => document.querySelector('#balance').textContent === '-0.66 EUR', null, { timeout: 10000 });      // our fee stays with us
  await shot('shop-refunded');
  await pick('0002'); await page.click('#pay'); await expect('declined card', '^DECLINED');
  await pick('0010'); await page.click('#pay'); await expect('late answer', '^AUTHORIZING'); await shot('shop-waiting'); await expect('late answer, after recovery', '^CAPTURED');
  const visible = await page.evaluate(() => { try { return document.querySelector('#card').contentDocument === null ? 'no' : 'yes'; } catch { return 'no'; } });
  if (visible !== 'no') throw new Error('the shop can read the card field');
  console.log('ok: the shop page cannot read the card field');
  await page.emulateMedia({ colorScheme: 'dark' }); await shot('shop-dark');
  await page.setViewportSize({ width: 390, height: 860 }); await shot('shop-phone');
  await browser.close();
  if (errors.length) { console.error('page errors: ' + errors.join(' | ')); process.exit(1); }
  console.log('SHOP OK');
})().catch(e => { console.error('FAIL ' + e.message); process.exit(1); });
