// 화면의 접근성을 잰다. 어긴 것이 하나라도 있으면 실패한다.
//   npm install --prefix target/access playwright-core@1 axe-core@4
//   node trial/build.mjs && node trial/access.mjs [체험판 폴더]
// 체험판의 화면을 넓은 화면과 좁은 화면으로 열어, 화면마다 axe로 검사하고 탭 키로 끝까지 지나며 지금 어디인지 보이는지 본다.
// 마지막으로 마우스 없이 첫 화면에서 탑승권까지 간다. 컴퓨터에 깔린 크롬을 쓰고, 다른 크로미움을 쓰려면 CHROME에 그 경로를 적는다.
import { readFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import { createRequire } from 'node:module';
import { extname, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';

const root = resolve(import.meta.dirname, '..'), trial = pathToFileURL(resolve(process.argv[2] ?? `${root}/target/trial`) + '/');
const need = createRequire(`${root}/target/access/`);
const { chromium } = need('playwright-core');
const axe = await readFile(need.resolve('axe-core/axe.min.js'), 'utf8');

const TYPES = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.png': 'image/png', '.woff2': 'font/woff2' };
const web = createServer(async ({ url }, response) => {
  const path = url.split('?')[0];
  try {
    const file = await readFile(new URL('.' + path, trial));
    response.writeHead(200, { 'Content-Type': TYPES[extname(path)] ?? 'application/octet-stream' }).end(file);
  } catch {
    response.writeHead(404).end();
  }
});
await new Promise(done => web.listen(0, '127.0.0.1', done));
const at = path => `http://127.0.0.1:${web.address().port}/${path}`;
const day = more => new Date(Date.now() + 9 * 3600000 + more * 86400000).toISOString().slice(0, 10);

const wrong = [], seen = { screens: 0, rules: new Set(), stops: 0 };
const fail = (where, what) => { wrong.push(`${where}: ${what}`); };

// ---------- 화면 하나를 보는 일 ----------

async function look(page, width, name) {
  const where = `${name} (${width})`;
  await page.waitForTimeout(300);
  await page.evaluate(axe);
  const { violations, passes } = await page.evaluate(() => axe.run(document, { runOnly: ['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa', 'best-practice'] }));
  violations.forEach(v => fail(where, `${v.id}, ${v.help} (${v.nodes.length}곳, ${v.nodes[0].target})`));
  passes.forEach(rule => seen.rules.add(rule.id));
  const over = await page.evaluate(() => document.documentElement.scrollWidth - innerWidth);
  if (over > 0) fail(where, `옆으로 ${over}px 넘침`);
  await walk(page, where);
  seen.screens++;
}

/** 지금 자판이 있는 곳. 테두리가 그려져 있는지, 다른 것에 모두 가려지지 않았는지 함께 본다. */
const spot = () => {
  const node = document.activeElement;
  if (node === document.body) return null;
  const { outlineStyle, outlineWidth } = getComputedStyle(node), box = node.getBoundingClientRect();
  const hit = (x, y) => { const top = document.elementFromPoint(box.left + box.width * x, box.top + box.height * y); return top && (node.contains(top) || top.contains(node)); };
  return { name: (node.getAttribute('aria-label') ?? node.textContent ?? node.name).trim().slice(0, 40) || node.name || node.tagName, skip: node.className === 'skip',
    ringed: outlineStyle !== 'none' && parseFloat(outlineWidth) > 0 || !node.matches(':focus'),   // 날짜 칸 안의 달력 단추에는 브라우저가 스스로 테를 그린다
    open: [[0.5, 0.5], [0.05, 0.5], [0.95, 0.5], [0.5, 0.1], [0.5, 0.9]].some(([x, y]) => hit(x, y)) };
};

/** 건너뛰기 링크에서 시작해 한 바퀴를 돈다. */
async function walk(page, where) {
  await page.locator('.skip').focus();
  for (let i = 0; i < 400; i++) {
    await page.keyboard.press('Tab');
    const now = await page.evaluate(spot);
    if (!now || now.skip) return;
    seen.stops++;
    if (!now.ringed) fail(where, `‘${now.name}’에 자판이 있어도 보이지 않음`);
    if (!now.open) fail(where, `‘${now.name}’에 자판이 있을 때 다른 것에 가려짐`);
  }
  fail(where, '탭을 400번 눌러도 끝나지 않음');
}

// ---------- 화면까지 가는 길 ----------

const button = (page, name) => page.getByRole('button', { name }).first();
const pickFare = page => page.locator('button.fare', { hasText: /여유|석 남음/ }).first().click();

async function fillGuest(page, box) {
  for (const [name, text] of [['last', 'KIM'], ['first', 'MINSU'], ['phone', '010-0000-0000']]) await page.locator(`${box} [name$="${name}"]`).fill(text);
}

async function book(page, out, look = () => {}) {
  await page.goto(at(`book.html?from=GMP&to=CJU&out=${out}&adult=1`));
  await pickFare(page);
  await page.locator('#travellers').waitFor();
  await look('탈 사람 적기');
  await fillGuest(page, '#travellers');
  await page.locator('#hold').click();
  await page.locator('#trip .title').waitFor();
  await look('결제 전 예약');
  await button(page, '결제하기').click();
  await page.getByText('항공권이 나왔습니다').first().waitFor();
}

const soon = new Date(Date.now() + 9 * 3600000).getUTCHours() < 8 ? day(0) : day(1);   // 24시간 안에 떠나는 편이라야 탑승 수속이 열려 있다

const PATHS = {
  async 예약과항공권(page, look) {
    await page.goto(at('index.html')); await look('첫 화면');
    await page.goto(at('book.html')); await look('왕복 예약');
    await book(page, day(9), look); await look('항공권이 나온 예약');
    await page.getByRole('button', { name: '다른 편으로' }).click(); await page.locator('.choices button').first().click(); await look('다른 편으로 바꾸기');
    await page.goto(at('receipt.html')); await look('e-티켓 확인증');
    await page.goto(at('extra.html')); await page.locator('.seats button:enabled').nth(20).click(); await page.locator('.bags select').first().selectOption({ index: 1 }); await look('수하물과 자리');
  },
  async 탑승(page, look) {
    await book(page, soon); await page.locator('.seats button:enabled').nth(20).click(); await look('탑승 수속');
    await button(page, '탑승권 받기').click(); await page.locator('.pass').waitFor(); await look('탑승권');
    for (const [path, name] of [['status.html', '운항 조회'], ['news.html', '공지사항'], ['guide.html', '이용 안내'], ['planes.html', '비행기와 좌석'], ['tour.html', '2분 둘러보기'], ['air.html', 'AIR에게 묻기']]) { await page.goto(at(path)); await look(name); }
    await button(page, '일곱 살 아이').click(); await page.locator('.answer').waitFor(); await look('AIR의 답');
  },
  async 특가(page, look) {
    await page.goto(at('sale.html')); await look('특가 예고');
    await page.locator('[name=people]').selectOption('100'); await button(page, '연습 특가 열기').click();
    await button(page, '줄 서기').waitFor({ timeout: 20000 }); await page.waitForTimeout(1500);   // 앞에 몇 명이 서기를 기다린다
    await button(page, '줄 서기').click(); await page.locator('#now', { hasText: /내 앞에|들어왔습니다/ }).waitFor(); await look('특가 줄');
    await button(page, '이 편 고르기').waitFor({ timeout: 40000 }); await button(page, '이 편 고르기').click(); await page.locator('#book form').waitFor(); await look('특가 예약');
  },
  async 직원(page, look) {
    await page.goto(at('desk.html')); await page.locator('#practice').waitFor(); await look('직원 로그인');
    await page.locator('#practice tr', { hasText: '당직 책임자' }).getByRole('button').click(); await page.locator('.flying').waitFor(); await look('운항');
    await button(page, '결항').click(); await look('결항 알리기');
    const flight = await page.locator('.flying a').first().getAttribute('href');
    await page.goto(at(flight)); await look('편 하나');
    await page.goto(at(flight.replace('desk-flight', 'gate'))); await look('탑승구');
    await page.goto(at('desk-find.html?q=KIM')); await page.locator('#found button').first().click(); await page.locator('#booking h2').waitFor(); await look('예약 찾기');
    for (const [path, name] of [['desk-sale.html', '특가 만들기'], ['desk-news.html', '공지 쓰기'], ['desk-money.html', '하루 정산'], ['desk-watch.html', '성능'], ['desk-air.html', 'AIR 메모리'], ['desk-privacy.html', '접속기록']]) { await page.goto(at(path)); await look(name); }
  },
};

// ---------- 마우스 없이 ----------

/** 이름이 맞는 곳에 닿을 때까지 탭을 누른다. 몇 번 눌렀는지 준다. */
async function tabTo(page, name) {
  for (let i = 1; i <= 80; i++) {
    await page.keyboard.press('Tab');
    const now = await page.evaluate(() => [document.activeElement.getAttribute('aria-label'), document.activeElement.labels?.[0]?.textContent, document.activeElement.textContent].join(' '));
    if (name.test(now)) return i;
  }
  throw new Error(`탭을 80번 눌러도 ${name}에 닿지 않음`);
}

/** 누른 뒤에 자판이 화면 맨 처음으로 돌아가면 안 된다. */
async function push(page, key = 'Enter') {
  await page.keyboard.press(key);
  await page.waitForTimeout(900);
  if (await page.evaluate(() => document.activeElement === document.body)) fail('자판으로 탑승권까지', `${page.url().split('/').pop()}에서 누른 뒤 자판이 있던 자리를 잃음`);
}

async function byKeyboard(page) {
  let tabs = 0;
  const go = async (name, key) => { tabs += await tabTo(page, name); if (key) await push(page, key); };
  await page.goto(at('index.html')); await page.waitForTimeout(500);
  tabs += await tabTo(page, /항공편 찾기/); await page.keyboard.press('Enter'); await page.waitForURL(/book\.html/);
  await page.goto(at(`book.html?from=GMP&to=CJU&out=${soon}&adult=1`)); await page.locator('button.fare').first().waitFor();
  await go(/원.*(여유|석 남음)/, 'Enter');
  for (const [name, text] of [[/^ ?성/, 'KIM'], [/이름/, 'MINSU'], [/연락처/, '010-0000-0000']]) { await go(name); await page.keyboard.type(text); }
  await page.keyboard.press('Enter'); await page.waitForURL(/trip\.html/); await page.locator('#trip .title').waitFor();
  await go(/결제하기/, 'Enter');
  await go(/^\d+[A-F] /); for (const key of ['ArrowRight', 'ArrowRight', 'ArrowDown']) await page.keyboard.press(key);
  await push(page, 'Space');
  await go(/탑승권 받기/, 'Enter');
  if (!await page.locator('.pass').count()) fail('자판으로 탑승권까지', '탑승권이 나오지 않음');
  return tabs;
}

// ---------- 모두 돌리기 ----------

const browser = await chromium.launch(process.env.CHROME ? { executablePath: process.env.CHROME } : { channel: 'chrome' });

async function open(name, width, work) {
  const context = await browser.newContext({ viewport: { width, height: width > 600 ? 900 : 844 }, locale: 'ko-KR', timezoneId: 'Asia/Seoul' });
  const page = await context.newPage();
  page.setDefaultTimeout(10000);
  try {
    return await work(page);
  } catch (error) {
    fail(`${name} (${width})`, error.message.split('\n')[0]);
  } finally {
    await context.close();
  }
}

const [tabs] = await Promise.all([open('자판으로 탑승권까지', 1280, byKeyboard),
  ...[1280, 390].flatMap(width => Object.entries(PATHS).map(([name, path]) => open(name, width, page => path(page, state => look(page, width, state)))))]);
await browser.close();
web.close();

console.log(`화면 ${seen.screens}개를 넓은 화면과 좁은 화면으로 나누어 열고 axe 규칙 ${seen.rules.size}가지로 검사했다. 탭 키로 ${seen.stops.toLocaleString('ko-KR')}곳을 지났다.`);
if (tabs) console.log(`첫 화면에서 탑승권까지 마우스 없이 갔다. 탭 ${tabs}번.`);
console.log(wrong.length ? `어긴 것 ${wrong.length}개\n  ${wrong.join('\n  ')}` : '어긴 것이 없다.');
process.exitCode = wrong.length ? 1 : 0;
