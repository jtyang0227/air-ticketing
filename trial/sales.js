// 특가와 대기열. 진짜 서버에서는 대기열이 Redis에 있고(line.lua), 특가 좌석은 차례가 된 손님만 예약한다.
import { book, booked } from './bookings.js';
import { adultTotal } from './fares.js';
import { available, flight } from './flights.js';
import { shuffled } from './practice.js';
import { conflict, invalid, notFound } from './refusal.js';
import { next, now, nowMs, s, schedule, today, when } from './state.js';
import { addDays, dayNumber, iso, ms, plus, words } from './time.js';

const STAY = 5 * 60000;   // 들어온 손님이 예약을 마칠 수 있는 시간
const GONE = 30000;       // 이만큼 소식이 없으면 창을 닫고 떠난 것으로 본다
const GUEST = { type: 'ADULT', lastName: 'GUEST', firstName: 'PRACTICE' };

const facts = ({ id, name, opensAt, closesAt, admitLimit }) => ({ id, name, opensAt, closesAt, admitLimit });

export const notClosed = () => Object.values(s.sales).filter(x => now() < x.closesAt).sort((a, b) => a.opensAt < b.opensAt ? -1 : 1).map(facts);

function existing(id) {
  if (!s.sales[id]) throw notFound('SALE_NOT_FOUND', '특가를 찾을 수 없습니다.');
  return s.sales[id];
}

const items = sale => sale.flights.map(flightId => {
  const { flightNo, origin, destination, departureAt, arrivalAt, classes } = flight(flightId);
  return { flightId, flightNo, origin, destination, departureAt, arrivalAt, bookingClass: 'K', available: available(flightId, 'K'), amount: classes.K.amount, total: adultTotal(classes.K.amount) };
});
const soldOut = sale => sale.flights.every(flightId => !available(flightId, 'K'));

export function board(id) {
  const sale = existing(id);
  return { sale: facts(sale), items: items(sale), soldOut: soldOut(sale), serverTime: `${now()}.${String(nowMs() % 1000).padStart(3, '0')}` };
}

// ---------- 대기열 ----------
// waiting은 기다리는 사람의 줄이다. 가짜 손님은 0, 화면을 보고 있는 손님은 그 표를 적는다.

function open(id) {
  const sale = existing(id);
  if (now() < sale.opensAt) throw notOpen(sale);
  if (now() >= sale.closesAt) throw conflict('SALE_CLOSED', '이 특가는 끝났습니다.');
  return sale;
}
const notOpen = sale => conflict('SALE_NOT_OPEN', `이 특가는 ${words(sale.opensAt)}에 열립니다.`);

const place = (token, status, more) => ({ token, status, ahead: 0, nextLookMs: 0, stayMs: 0, ...more });
const inside = sale => sale.guests + Object.keys(sale.inside).length;

export function enter(id) {
  const sale = open(id);
  return soldOut(sale) ? place(null, 'SOLD_OUT') : step(sale, crypto.randomUUID(), true);
}

export function look(id, token) {
  const sale = open(id);
  return soldOut(sale) ? place(token, 'SOLD_OUT') : step(sale, token, false);
}

/** 대기열 한 걸음. 줄서기, 순서 보기, 입장을 한 번에 한다. 앞에 선 사람이 빈자리보다 적으면 들어간다. */
function step(sale, token, entering) {
  letGo(sale);
  if (entering) sale.waiting.push(token);
  const ahead = sale.waiting.indexOf(token);
  if (!sale.inside[token] && ahead < 0) return place(token, 'GONE');
  sale.seen[token] = nowMs();
  if (!sale.inside[token] && ahead < sale.admitLimit - inside(sale)) {
    sale.waiting.splice(ahead, 1);
    sale.inside[token] = nowMs() + STAY;
  }
  if (sale.inside[token]) return place(token, 'READY', { nextLookMs: 2000, stayMs: sale.inside[token] - nowMs() });
  return place(token, 'WAITING', { ahead, nextLookMs: entering || ahead < 100 ? 1000 : ahead < 1000 ? 2000 : 4000 });
}

/** 시간이 다 된 사람과 창을 닫고 떠난 사람을 내보낸다. */
function letGo(sale) {
  const before = inside(sale);
  for (const [token, seen] of Object.entries(sale.seen)) {
    const gone = nowMs() - seen > GONE;
    if (gone || sale.inside[token] <= nowMs()) delete sale.inside[token];
    if (!gone) continue;
    delete sale.seen[token];
    sale.waiting = sale.waiting.filter(x => x !== token);
  }
  if (inside(sale) < before) admitSoon(sale);
}

/** 진짜 손님의 화면은 뒤쪽일수록 드물게 물어보므로, 자리가 비어도 바로 채워지지 않는다. */
const admitSoon = sale => schedule(nowMs() + Math.random() * 1000, 'admit', { id: sale.id });

when('admit', ({ id }) => {
  const sale = s.sales[id];
  if (!sale) return;   // 열기 전에 직원이 취소했다
  letGo(sale);
  if (soldOut(sale)) sale.waiting = sale.waiting.filter(Boolean);
  for (let i = 0; i < sale.waiting.length && i < sale.admitLimit - inside(sale);) {
    if (sale.waiting[i]) { i++; continue; }   // 화면을 보고 있는 손님은 다음에 물어볼 때 들어간다
    sale.waiting.splice(i, 1);
    sale.guests++;
    schedule(nowMs() + 1000 + Math.random() * 3000, 'buy', { id });
  }
});

// ---------- 예약 ----------

/** 특가 좌석은 입장한 사람만 예약한다. 다른 좌석과, 특가가 끝나고 남은 좌석은 줄 없이 예약한다. */
export function bookInLine(request, token, key) {
  const before = booked(request, key);
  const wanted = [...new Set(request.segments.map(x => x.bookingClass === 'K' && Object.values(s.sales).find(sale => sale.flights.includes(x.flightId) && now() < sale.closesAt)).filter(Boolean))];
  if (before) {
    wanted.forEach(sale => leave(sale, token));
    return before;
  }
  if (!wanted.length) return book(request, key);
  if (wanted.length > 1) throw invalid('ONE_SALE', '서로 다른 특가는 한 번에 예약할 수 없습니다. 하나씩 나누어 예약해 주세요.');
  const [sale] = wanted;
  if (now() < sale.opensAt) throw notOpen(sale);
  if (request.waitlist) return book(request, key);
  if (!(sale.inside[token] > nowMs())) throw conflict('LINE_REQUIRED', '특가는 대기열에서 차례가 된 뒤에 예약할 수 있습니다.');
  const p = book(request, key);
  leave(sale, token);
  return p;
}

function leave(sale, token) {
  if (!sale.inside[token]) return;
  delete sale.inside[token];
  delete sale.seen[token];
  admitSoon(sale);
}

export function newSale(values) {
  const id = next();
  s.sales[id] = { id, ...values, waiting: [], guests: 0, inside: {}, seen: {} };
  return id;
}

// ---------- 연습 특가 ----------

/** 특가 전용 임시편을 만들고, 몇 초 뒤에 열리는 특가를 하나 연다. */
export function openSale({ flights, seats, opensInSeconds, minutes, admitLimit }) {
  const day = addDays(today(), 14), opensAt = iso(nowMs() + opensInSeconds * 1000);
  const ids = Array.from({ length: flights }, (_, i) => {
    let flightId = dayNumber(day) * 1000 + i;
    while (s.extra[flightId]) flightId += flights;
    const departureAt = plus(`${day}T06:00:00`, flightId % 1000);
    s.extra[flightId] = { flightId, flightNo: `ZX9${String(i + 1).padStart(2, '0')}`, origin: 'GMP', destination: 'CJU', departureAt, arrivalAt: plus(departureAt, 70), cabin: '32Q-194', classes: { K: { capacity: seats, amount: 19900 } } };
    return flightId;
  });
  const id = newSale({ name: '연습 특가', opensAt, closesAt: plus(opensAt, minutes), admitLimit, flights: ids });
  const { sale, items } = board(id);
  return { sale, items };
}

/** 가짜 손님들이 특가가 열린 뒤 몇 초에 걸쳐 줄을 선다. */
export function crowd(id, people, overSeconds) {
  const sale = existing(id);
  schedule(Math.max(nowMs(), ms(sale.opensAt)), 'arrive', { id, people, times: overSeconds * 10 });
}

when('arrive', ({ id, people, times }) => {
  const sale = s.sales[id], here = Math.round(people / times);
  if (!sale || now() >= sale.closesAt) return;
  if (!soldOut(sale)) sale.waiting.push(...Array(here).fill(0));
  if (times > 1) schedule(nowMs() + 100, 'arrive', { id, people: people - here, times: times - 1 });
  schedule(nowMs(), 'admit', { id });
});

/** 차례가 된 가짜 손님은 잠깐 고민하다가 한 자리를 예약하고 나간다. 결제는 하지 않아서 10분 뒤에 좌석이 돌아온다. */
when('buy', ({ id }) => {
  const sale = s.sales[id];
  sale.guests--;
  const [pick] = shuffled(items(sale).filter(x => x.available));
  if (pick && now() < sale.closesAt) book({ segments: [{ flightId: pick.flightId, bookingClass: 'K' }], passengers: [GUEST], contactPhone: '010-0000-0000' }, null, true);
  admitSoon(sale);
});
