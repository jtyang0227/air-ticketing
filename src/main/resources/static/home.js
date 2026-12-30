import { AIRPORT, NEWS, api, clock, dayAfter, dayName, fill, find, header, left, make, redraw, shortDay, won } from './common.js';
import { DAYS, address, cells, first, wish } from './search.js';
import { caption, map } from './sky.js';

header();

// ---------- 어디로 언제 ----------

const wanted = wish('');
const search = () => redraw(find('#search'), cells(wanted, search));
find('#seek').addEventListener('submit', event => {
  event.preventDefault();
  location.href = address(wanted);
});
search();

// ---------- 특가 ----------

const time = iso => new Date(iso + '+09:00').getTime();
const say = (big, small, href, name) => {
  find('#offer').textContent = big;
  find('#when').textContent = small;
  fill(find('#go'), make('a', { class: 'button', href }, name));
};

/** 좌석이 남은 특가 가운데 열려 있거나 가장 먼저 열릴 것. 그런 특가가 없으면 앞으로 30일에서 가장 싼 날을 알린다. */
async function offer(cheapest) {
  let next;
  for (const { id } of await api('GET', '/sales')) {
    next = await api('GET', `/sales/${id}`);
    if (!next.soldOut) break;
  }
  if (!next || next.soldOut) return say(...bargain(await cheapest));
  const { sale, items, serverTime } = next;
  const ahead = time(serverTime) - Date.now(), opens = () => Math.ceil((time(sale.opensAt) - Date.now() - ahead) / 1000);
  const { origin, destination, total } = items.reduce((a, b) => b.total < a.total ? b : a);
  const big = `${AIRPORT[origin]}에서 ${AIRPORT[destination]}까지 ${won(total)}`, seats = `${items.length}편에 ${items.reduce((sum, i) => sum + i.available, 0)}석`;
  const open = () => say(big, `${sale.name}가 열렸습니다. ${seats} 남았고, 세금과 수수료를 더한 값입니다.`, `sale.html?id=${sale.id}`, '줄 서기');
  if (opens() <= 0) return open();
  say(big, `${sale.name}가 ${dayName(sale.opensAt)} ${clock(sale.opensAt)}에 열립니다. ${seats}이고, 세금과 수수료를 더한 값입니다.`, `sale.html?id=${sale.id}`, '특가 보기');
  const rest = make('span', { class: 'num' }), count = () => { rest.textContent = `${left(opens())} 남았습니다`; };
  find('#go').append(rest);
  count();
  const timer = setInterval(() => { if (opens() > 0) count(); else { clearInterval(timer); open(); } }, 1000);
}

function bargain(routes) {
  const { origin, destination, date, total } = routes.reduce((a, b) => b.total < a.total ? b : a);
  return [`${AIRPORT[origin]}에서 ${AIRPORT[destination]}까지 ${won(total)}`, `${dayName(date)}이 앞으로 ${DAYS}일 가운데 가장 쌉니다. 세금과 수수료를 더한 값입니다.`, oneWay(origin, destination, date), '이날 항공편 보기'];
}

// ---------- 노선마다 가장 싼 날 ----------

const ROUTES = [['GMP', 'CJU'], ['CJU', 'GMP'], ['PUS', 'CJU'], ['CJU', 'PUS']];
const oneWay = (origin, destination, out) => address({ origin, destination, round: false, out, ADULT: 1 });

/** 같은 값이면 이른 날이다. 30일 동안 한 자리도 없는 노선은 뺀다. */
async function lowest() {
  const found = await Promise.all(ROUTES.map(async ([origin, destination]) => {
    const days = await api('GET', `/fares/calendar?origin=${origin}&destination=${destination}&from=${first}&days=${DAYS}`);
    return days.length ? { origin, destination, ...days.reduce((a, b) => b.total < a.total ? b : a) } : null;
  }));
  return found.filter(Boolean);
}

const cheap = routes => fill(find('#cheap'), routes.map(({ origin, destination, date, total }) => make('li', {}, make('a', { href: oneWay(origin, destination, date) },
  make('b', {}, `${AIRPORT[origin]}에서 ${AIRPORT[destination]}`), make('span', { class: 'soft' }, dayName(date)), make('b', { class: 'num' }, won(total))))));

// ---------- 공지 ----------

async function news() {
  const list = await api('GET', '/news');
  fill(find('#news'), list.slice(0, 4).map(n => make('li', {}, make('a', { href: `news.html#${n.id}` }, make('span', { class: 'soft' }, NEWS[n.kind]), make('b', {}, n.title), make('span', { class: 'soft num' }, shortDay(n.startsAt))))));
}

// ---------- 지금 떠 있는 비행기 ----------

let flights = [];   // 오늘과 내일의 편. 밤에는 내일 첫 편이 다음에 뜰 편이다

async function read() {
  const [today, tomorrow] = await Promise.all([0, 1].map(day => api('GET', `/flights/status?date=${dayAfter(day)}`)));
  flights = [...today, ...tomorrow];
  const off = today.filter(f => f.state === 'CANCELLED'), late = today.filter(f => !['CANCELLED', 'ARRIVED'].includes(f.state) && f.delayMinutes >= 30);
  const names = list => list.map(f => f.flightNo).join(', ');
  const box = find('#trouble');
  box.hidden = !off.length && !late.length;
  fill(box, off.length > 0 && `오늘 ${names(off)}편이 결항됐습니다. `, late.length > 0 && `오늘 ${names(late)}편이 늦어지고 있습니다. `, make('a', { href: 'status.html' }, '운항 조회'));
  fly();
}

function fly() {
  map(find('#map'), flights);
  find('#live').textContent = caption(flights);
}

const quiet = work => work.catch(error => console.warn(error.message));   // 한 곳을 읽지 못해도 나머지는 보여 준다
const routes = lowest();
quiet(offer(routes));
quiet(routes.then(cheap));
quiet(news());
quiet(read());
setInterval(fly, 10000);
setInterval(() => quiet(read()), 60000);
