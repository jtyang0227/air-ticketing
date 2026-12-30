import { AIRPORT, api, arrive, clock, dayName, fill, find, header, keys, left, make, moment, press, redraw, remember, speak, won } from './common.js';
import { address } from './search.js';

header();
addEventListener('pageshow', event => { if (event.persisted) location.reload(); });   // 뒤로 눌러 돌아오면 좌석과 값이 낡았다

const now = find('#now'), detail = find('#detail'), act = find('#act'), seats = find('#seats'), form = find('#book');
let view, ahead, timer;      // 특가 내용, 서버 시계와의 차이, 다음에 물어볼 때
let place;                   // 내 자리. 새로 고쳐도 이어지게 이 탭에 적어 둔다.
let chosen, quote;           // 고른 편과 그 값

const saved = id => JSON.parse(sessionStorage.getItem('line-' + id) ?? 'null');
const keep = p => { place = p; sessionStorage.setItem('line-' + view.sale.id, JSON.stringify(p)); };
const serverNow = () => Date.now() + ahead;
const time = iso => new Date(iso + '+09:00').getTime();

async function load() {
  clearTimeout(timer);
  const sales = await api('GET', '/sales'), asked = Number(new URLSearchParams(location.search).get('id'));
  for (const id of asked ? [asked] : sales.map(s => s.id)) {   // 주소에 적지 않았으면 좌석이 남은 것 가운데 먼저 열리는 특가를 본다
    await read(id);
    if (!view.soldOut) break;
  }
  if (!view) return say('none', '지금 열린 특가가 없습니다', '연습 특가를 열면 줄을 서고 예약하는 것까지 해 볼 수 있습니다.', practiceButton);
  drawSeats();
  others(sales.filter(s => s.id !== view.sale.id));
  place = saved(view.sale.id);
  step();
}

/** 며칠 뒤에 열릴 특가를 기다리지 않고도 줄을 서 볼 수 있게 한다. */
function practiceButton() {
  const problem = make('span', { class: 'error', role: 'alert' });
  const button = make('button', { type: 'button', class: 'button', onclick: () => press(button, problem, practice) }, '기다리지 않고 연습 특가 열기');
  return make('div', { class: 'actions' }, button, problem);
}

/** 아직 끝나지 않은 다른 특가. */
function others(sales) {
  const box = find('#others');
  box.hidden = !sales.length;
  fill(box, make('h2', {}, '다른 특가'), make('table', {}, make('tbody', {}, sales.map(s => make('tr', {}, make('td', {}, make('a', { href: `sale.html?id=${s.id}` }, s.name)),
    make('td', { class: 'right num' }, time(s.opensAt) > serverNow() ? `${moment(s.opensAt)}에 열립니다` : `열려 있음, ${moment(s.closesAt)}까지`))))));
}

async function read(id) {
  const asked = Date.now();
  view = await api('GET', `/sales/${id}`);
  ahead = time(view.serverTime) - (asked + Date.now()) / 2;
}

async function look() {
  await read(view.sale.id);
  drawSeats();
}

/** 좌석 하나를 표시 하나로 그린다. 처음 본 좌석 수를 기억해 두고, 팔린 만큼 비운다. */
const most = {};
function drawSeats() {
  seats.hidden = false;
  redraw(seats, view.items.map(item => {
    most[item.flightId] = Math.max(most[item.flightId] ?? 0, item.available);
    const picked = chosen?.flightId === item.flightId;
    return make('div', { class: 'marks' },
      make('p', {}, make('b', { class: 'num' }, `${dayName(item.departureAt)} ${clock(item.departureAt)}`), ' ', make('span', { class: 'whole' }, `${AIRPORT[item.origin]}에서 ${AIRPORT[item.destination]}`)),
      make('p', { class: item.available ? 'price num' : 'price num soft' }, won(item.total)),
      make('p', { class: 'dots', 'aria-hidden': 'true' }, Array.from({ length: most[item.flightId] }, (_, i) => make('i', { class: i < item.available ? null : 'sold' }))),
      make('p', { class: 'soft num right' }, item.available ? `${item.available}석 남음` : '매진'),
      place?.status === 'READY' && item.available > 0 && make('button', { type: 'button', class: 'button' + (picked ? '' : ' quiet'), 'data-key': `flight${item.flightId}`, 'aria-pressed': String(picked), onclick: () => choose(item) }, picked ? '고른 편' : '이 편 고르기'));
  }));
}

/** 지금 모습을 그린다. 글은 1초마다 고치지만 단추는 state가 바뀔 때만 새로 만든다. 1초마다 만들면 누르려던 단추가 바뀐다. */
let shown, heardAt;
function say(state, big, small, buttons) {
  fill(now, big);
  fill(detail, small);
  const moved = shown !== state;
  if (moved) fill(act, buttons && buttons());
  shown = state;
  // 1초마다 줄어드는 수를 모두 읽어 주면 다른 것을 들을 수 없다. 모습이 바뀔 때, 그리고 기다리는 동안 20초에 한 번만 읽는다.
  if (!moved && (!/^(soon|line)/.test(state) || Date.now() - heardAt < 20000)) return;
  heardAt = Date.now();
  speak(`${now.textContent}. ${detail.textContent}`);
}

/** 1초에 한 번 화면을 고친다. 서버에는 서버가 정해 준 때에만 묻는다. */
let nextLook = 0, working = false;
async function step() {
  clearTimeout(timer);
  if (working) return;
  working = true;
  try {
    const opens = time(view.sale.opensAt) - serverNow(), far = opens > 60000;   // 곧 열리는 연습 특가를 보고 있을 때는 새로 열라고 하지 않는다
    find('#practice').hidden = !far && time(view.sale.closesAt) > serverNow() && !view.soldOut;
    if (opens > 0) {
      say(far ? 'far' : 'soon', `${left(Math.ceil(opens / 1000))} 뒤에 열립니다`, `${view.sale.name}는 ${moment(view.sale.opensAt)}에 엽니다. 열리면 줄을 서고, 한 번에 ${view.sale.admitLimit}명까지 들어가 예약합니다.`, far && practiceButton);
    } else if (time(view.sale.closesAt) <= serverNow()) {
      say('ended', '이 특가는 끝났습니다', '연습 특가를 열면 줄을 서고 예약하는 것까지 해 볼 수 있습니다.', practiceButton);
      return;
    } else if (!place) {
      await look();
      if (view.soldOut) { soldOut(); return; }
      say('open', '지금 열렸습니다', `먼저 줄을 선 순서로 들어갑니다. 한 번에 ${view.sale.admitLimit}명까지 들어가 예약합니다.`, lineButton);
    } else if (Date.now() >= nextLook) {
      sit(await api('GET', `/sales/${view.sale.id}/line/${place.token}`));   // 들어온 뒤에도 묻는다. 30초 동안 묻지 않으면 떠난 것으로 본다
      await look();
    }
    if (place?.status === 'WAITING') {
      say('line', [`내 앞에 `, make('b', {}, place.ahead.toLocaleString('ko-KR')), `명`], '창을 닫으면 자리를 잃습니다. 기다리는 동안 아래에 탈 사람을 적어 두면, 들어가서 편만 고르면 됩니다.');
      who('아직 좌석을 잡은 것은 아닙니다. 차례가 되면 탈 편을 고릅니다.');
    }
    if (place?.status === 'READY') {
      const rest = place.until - Date.now();
      if (view.soldOut) { soldOut(); return; }
      if (rest <= 0) { keep(null); say('late', '들어온 시간이 끝났습니다', '다시 줄을 서면 됩니다.', lineButton); form.hidden = true; }
      else {
        say(rest > 60000 ? 'in' : 'in, last minute', '들어왔습니다', `${left(rest / 1000)} 안에 예약을 마쳐 주세요. ${chosen ? '' : '아래에서 탈 편을 골라 주세요.'}`);
        if (!chosen) who('차례가 됐습니다. 위에서 탈 편을 골라 주세요.');
      }
    }
    if (place?.status === 'SOLD_OUT') { soldOut(); return; }
    if (place?.status === 'GONE') { keep(null); form.hidden = true; say('gone', '줄에서 빠졌습니다', '30초 넘게 소식이 없으면 자리가 다음 사람에게 넘어갑니다. 다시 줄을 서면 맨 뒤부터 기다립니다.', lineButton); }
  } catch (error) {
    fill(detail, make('span', { class: 'error' }, error.message));
  } finally {
    working = false;
  }
  timer = setTimeout(step, 1000);
}

function sit(got) {
  if (got.status === 'READY') got.until = Date.now() + got.stayMs;
  nextLook = Date.now() + got.nextLookMs - 100;
  keep(got);
}

function lineButton() {
  const problem = make('span', { class: 'error', role: 'alert' });
  const button = make('button', { type: 'button', class: 'button', onclick: () => press(button, problem, async () => {
    chosen = null;
    sit(await api('POST', `/sales/${view.sale.id}/line`));
    drawSeats();
    step();
  }) }, '줄 서기');
  return make('div', { class: 'actions' }, button, problem);
}

function soldOut() {
  const waited = place?.ahead ? `내 앞에 ${place.ahead.toLocaleString('ko-KR')}명이 남아 있었습니다. ` : '';
  const { origin, destination, departureAt } = view.items[0];
  say('sold', '모두 팔렸습니다', `${waited}기다려도 살 수 없는 줄에 세워 두지 않고 바로 알려 드립니다.`, () => {
    const again = practiceButton();
    again.append(make('a', { href: address({ origin, destination, round: false, out: departureAt.slice(0, 10), ADULT: 1 }) }, '일반 운임으로 찾아보기'));
    return again;
  });
  form.hidden = true;
  find('#practice').hidden = false;
  drawSeats();
}

/** 탈 사람을 적는 칸. 줄을 서 있는 동안 미리 적게 한다. 들어온 사람이 짧게 머무를수록 뒷사람의 줄도 빨리 준다. 다시 줄을 서도 적어 둔 것은 남는다. */
const hold = make('div', { class: 'actions' }), key = keys();
function who(next) {
  form.hidden = false;
  if (!form.childElementCount) {
    const field = (label, values) => make('label', { class: 'field' }, make('span', {}, label), make('input', { required: true, autocomplete: 'off', ...values }));
    fill(form, make('h2', {}, '탈 사람'), make('form', { onsubmit: book }, make('div', { class: 'fields', style: 'max-width: 640px' }, field('성', { name: 'last', pattern: '[A-Za-z]{1,40}', placeholder: 'HONG' }),
      field('이름', { name: 'first', pattern: '[A-Za-z ]{1,40}', placeholder: 'GILDONG' }), field('연락처', { name: 'phone', pattern: '[0-9+\\-]{8,20}', placeholder: '010-0000-0000' })), hold));
  }
  if (hold.textContent !== next) fill(hold, make('p', { class: 'soft' }, next));
}

const problem = make('p', { class: 'error', role: 'alert' });
async function choose(item) {
  chosen = item;
  drawSeats();
  const asked = await api('POST', '/quotes', { segments: [{ flightId: item.flightId, bookingClass: item.bookingClass }], passengers: ['ADULT'] });
  if (chosen !== item) return;   // 기다리는 사이에 다른 편을 골랐다
  quote = asked;
  const button = make('button', { class: 'button' }, `${won(quote.total)}에 좌석 잡기`);
  problem.textContent = '';
  fill(hold, button, problem);
  form.scrollIntoView({ block: 'nearest' });
  arrive([...form.querySelectorAll('input')].find(input => !input.validity.valid) ?? button, false);   // 미리 적어 두었으면 바로 누를 수 있게 한다
}

function book(event) {
  event.preventDefault();
  const data = new FormData(event.target), button = find('button', hold);
  if (!button) return;   // 아직 편을 고르지 않았다
  press(button, problem, async () => {
    const lastName = data.get('last').trim();
    const wish = { segments: [{ flightId: chosen.flightId, bookingClass: chosen.bookingClass }], passengers: [{ type: 'ADULT', lastName, firstName: data.get('first').trim() }], contactPhone: data.get('phone'), expectedTotal: quote.total };
    const pnr = await api('POST', '/pnrs', wish, { 'X-Line-Token': place.token, ...key(wish) });
    remember(pnr.locator, lastName);
    sessionStorage.removeItem('line-' + view.sale.id);
    location.href = 'trip.html';
  });
}

async function practice() {
  const data = new FormData(find('#open'));
  const board = await api('POST', '/practice/sales', { flights: 2, seats: Number(data.get('seats')), opensInSeconds: 10, minutes: 10, admitLimit: 10 });
  const people = Number(data.get('people'));
  await api('POST', `/practice/sales/${board.sale.id}/crowd`, { people, overSeconds: people > 100 ? 30 : 10 });   // 열리고 몇 초 뒤에 눌러도 살 수 있을 만큼 나누어 온다
  location.href = 'sale.html?id=' + board.sale.id;
}

find('#open').addEventListener('submit', event => {
  event.preventDefault();
  press(find('#open button'), find('#problem'), practice);
});

load().catch(error => { now.textContent = '특가를 불러오지 못했습니다'; detail.textContent = error.message; });
