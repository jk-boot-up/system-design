// Two people in two real browser windows, each on another server: NODE_PATH=<repository>/node_modules node tests/e2e/browser.cjs [folder for pictures]
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const path = require('node:path');

const ONE = process.env.EDITOR1 || 'http://localhost:21310', TWO = process.env.EDITOR2 || 'http://localhost:21311';
const pictures = process.argv[2];
const text = page => page.locator('#text').inputValue();
async function until(what, f) {
  for (const end = Date.now() + 20_000; !(await f());) {
    if (Date.now() > end) throw new Error('waited in vain until ' + what);
    await new Promise(r => setTimeout(r, 50));
  }
}

(async () => {
  const browser = await chromium.launch();
  const errors = [];
  const open = async () => {
    const page = await (await browser.newContext({ viewport: { width: 1280, height: 760 } })).newPage();
    page.on('pageerror', e => errors.push(e.message));
    page.on('console', m => { if (m.type() === 'error' && !/WebSocket|ERR_CONNECTION/.test(m.text())) errors.push(m.text()); });
    return page;
  };
  const picture = async (page, name) => { if (pictures) await page.screenshot({ path: path.join(pictures, name + '.png') }); };
  try {
    const ada = await open(), ben = await open();
    await ada.goto(ONE + '/');
    await ada.fill('#user', 'Ada');
    await ada.click('#sign-in button');
    await ada.fill('#title', 'Letter to the harbour master');
    await picture(ada, 'desk');
    await ada.click('#new-sheet button');
    await ada.waitForSelector('#state.online');
    const id = new URL(ada.url()).searchParams.get('doc');

    await ada.click('#text');
    await ada.keyboard.type('Dear Sir,\nthe ferry left at 7.\n', { delay: 15 });
    await ada.fill('#share-with', 'Ben');
    await ada.click('#share button');
    await until('Ben has access', async () => (await ada.inputValue('#share-with')) === '');
    await ben.goto(`${TWO}/?doc=${id}&user=Ben`);
    await ben.waitForSelector('#state.online');
    await until('Ben reads it', async () => (await text(ben)) === (await text(ada)));
    console.log('Ben, on the other server, reads what Ada typed');

    // both type at the same time, at different places
    await ben.click('#text');
    await ben.keyboard.press('Meta+ArrowUp');
    await ben.locator('#text').evaluate(t => t.setSelectionRange(9, 9));
    await ada.click('#text');
    await ada.locator('#text').evaluate(t => t.setSelectionRange(t.value.length, t.value.length));
    await Promise.all([ada.keyboard.type('We were on time.', { delay: 25 }), ben.keyboard.type(' dear Madam,', { delay: 25 })]);
    const want = 'Dear Sir, dear Madam,\nthe ferry left at 7.\nWe were on time.';
    await until('both have both', async () => (await text(ada)) === want && (await text(ben)) === want);
    const caret = await ada.locator('#text').evaluate(t => [t.selectionStart, t.value.length]);
    assert.equal(caret[0], caret[1], 'the cursor of Ada stays at the end although Ben typed before it');
    await ada.waitForSelector('.caret[data-name="Ben"]', { state: 'attached' });
    console.log('typing at the same time merges, and the cursors stay with their text');
    await picture(ada, 'together');

    // an emoji is replaced by one that shares half of it
    await ben.locator('#text').evaluate(t => t.setSelectionRange(0, 0));
    await ben.keyboard.insertText('😀');
    await ben.locator('#text').evaluate(t => { t.value = t.value.replace('😀', '😁'); t.setSelectionRange(2, 2); t.dispatchEvent(new InputEvent('input')); });
    await until('the emoji arrives whole', async () => (await text(ada)).startsWith('😁Dear'));
    await ben.click('#undo'); await ben.click('#undo');
    await until('undo takes it away', async () => (await text(ada)) === want || (await text(ada)).startsWith('😀'));
    while ((await text(ben)) !== want) await ben.click('#undo');
    await until('Ada sees that', async () => (await text(ada)) === want);

    // without the cable
    await ada.click('#cable');
    await ada.click('#text');
    await ada.locator('#text').evaluate(t => t.setSelectionRange(t.value.length, t.value.length));
    await ada.keyboard.type(' It was not.');
    await ben.locator('#text').evaluate(t => t.setSelectionRange(t.value.length - 16, t.value.length));
    await ben.click('#text', { position: { x: 5, y: 5 }, trial: true });
    await ben.locator('#text').focus();
    await ben.keyboard.press('Backspace');
    await until('Ben is stored', async () => (await ben.textContent('#n-waiting')) === '0');
    assert.equal(await ada.textContent('#n-waiting'), '12');
    await picture(ada, 'offline');
    await ada.click('#cable');
    const merged = 'Dear Sir, dear Madam,\nthe ferry left at 7.\n It was not.';
    await until('offline typing is merged', async () => (await text(ada)) === merged && (await text(ben)) === merged);
    console.log('typing without a connection is merged when it is back');

    // the page is closed before the text is stored
    await ada.click('#cable');
    await ada.click('#text');
    await ada.locator('#text').evaluate(t => t.setSelectionRange(t.value.length, t.value.length));
    await ada.keyboard.type(' Yours, A.');
    await ada.reload();
    await ada.waitForSelector('#state.online');
    await until('unsent text survives', async () => (await text(ada)).endsWith(' Yours, A.') && (await text(ben)).endsWith(' Yours, A.'));
    console.log('text that was not stored yet survives closing the page');

    // keyboard undo leaves the work of others alone
    await ben.locator('#text').evaluate(t => t.setSelectionRange(0, 0));
    await ben.locator('#text').focus();
    await ben.keyboard.type('PS ');
    await ben.keyboard.press('Control+z');
    await until('undo by keyboard', async () => (await text(ada)).startsWith('Dear Sir') && (await text(ada)).endsWith(' Yours, A.'));
    await picture(ben, 'after');

    await ben.setViewportSize({ width: 420, height: 800 });
    await picture(ben, 'phone');
    assert.deepEqual(errors, []);
    console.log('BROWSER OK');
  } finally {
    await browser.close();
  }
})().catch(e => { console.error('FAIL:', e.message); process.exit(1); });
