// 연습용 손님. 진짜 서버의 practice 패키지와, 체험판에만 있는 "이미 타고 있던 손님"을 맡는다.
import { book, flightOf, newPnr, store } from './bookings.js';
import { checkIn, passes, scan, seatMap } from './boarding.js';
import { seatsOf } from './cabins.js';
import { price, sum } from './fares.js';
import { SALES_CLOSE, firstFares, flight, guests, leaves } from './flights.js';
import { conflict } from './refusal.js';
import { nowMs, s, schedule, scheduleAt, when } from './state.js';
import { alreadyIssued, pay } from './tickets.js';
import { ms, plus } from './time.js';

export const PHONE = '010-0000-0000';
const GUEST = { type: 'ADULT', lastName: 'GUEST', firstName: 'PRACTICE' };

/**
 * 체험판을 열기 전에 산 손님은 수로만 있다가, 그 편에 결항이나 탑승 수속처럼 예약이 있어야 하는 일이 생기면 그때 예약으로 옮겨 적는다.
 * 좌석과 판 기록은 이미 세고 있으므로 다시 세지 않는다.
 */
export function adopt(flightId) {
  const f = flight(flightId);
  if (!f || s.adopted[flightId]) return;
  s.adopted[flightId] = true;
  for (const g of guests(f).filter(g => !g.refundedAt)) {
    const seat = { flightId, bookingClass: g.bookingClass }, items = price(Array(g.seats).fill('ADULT'), 1, seat, firstFares(flightId)[g.bookingClass]);
    const p = newPnr({
      locator: g.locator, bookedAt: g.boughtAt, status: 'TICKETED', contactPhone: PHONE, seats: g.seats, guest: true, paidBefore: sum(items),
      ticketingLimit: plus(f.departureAt, -SALES_CLOSE), segments: [{ ...seat, waived: false }],
      passengers: Array.from({ length: g.seats }, (_, i) => ({ passengerNo: i + 1, type: 'ADULT', lastName: g.lastName, firstName: 'GUEST', birthDate: null, associatedAdultNo: null })),
    });
    store(p, items, g.boughtAt);
    alreadyIssued(p, g.boughtAt);
    if (g.sitsAt) {
      scheduleAt(g.sitsAt, 'sit', { locator: p.locator, flightId });
      scheduleAt(g.boardsAt, 'board', { locator: p.locator, flightId });
    }
  }
}

/** 가짜 손님들이 한 명에서 네 명씩 이 편의 항공권을 산다. 팔린 좌석 수를 돌려준다. */
export function buySeats(flightId, seats) {
  let sold = 0;
  for (let left = seats; left > 0;) {
    const party = Math.min(left, 1 + Math.floor(Math.random() * 4));
    left -= party;
    for (const bookingClass of shuffled(['Y', 'Y', 'M', 'K'])) {
      if (!attempt(() => {
        const p = book({ segments: [{ flightId, bookingClass }], passengers: Array(party).fill(GUEST), contactPhone: PHONE }, null, true);
        pay(p, { total: p.total, cardToken: 'practice-card-0001' }, `guest-${p.locator}`);
      })) continue;
      sold += party;
      break;
    }
  }
  return sold;
}

/** 이 편의 가짜 손님들이 몇 초에 걸쳐 탑승 수속을 하거나 탑승구에 온다. 끝내 오지 않는 손님도 있다. */
export function come(flightId, overSeconds, work) {
  const here = Object.values(s.pnrs).filter(p => p.guest && p.status === 'TICKETED' && p.segments.some(x => x.flightId === flightId));
  if (!here.length) throw conflict('NO_GUESTS', '이 편에 연습용 손님이 없습니다. 직원 화면의 운항에서 그날을 고르고 먼저 태워 주세요.');
  for (const { locator } of here) if (Math.random() * 12 >= 1) schedule(nowMs() + Math.random() * overSeconds * 1000, work, { locator, flightId });
}

/** 이미 했거나 수속하는 시간이 아니면 가짜 손님은 그냥 돌아간다. */
function attempt(work) {
  try {
    work();
    return true;
  } catch (error) {
    if (!error.code) throw error;
    return false;
  }
}

const place = (p, flightId) => p.segments.findIndex(x => x.flightId === flightId) + 1;

when('sit', ({ locator, flightId }) => {
  const p = s.pnrs[locator], segmentNo = p?.status === 'TICKETED' && place(p, flightId);
  if (!segmentNo || p.tickets.some(t => t.status === 'ISSUED' && t.coupons.some(c => c.flightId === flightId && c.seat))) return;
  const map = seatMap(p, segmentNo);
  if (attempt(() => checkIn(p, segmentNo, pick(map, p.seats), false))) return;
  const last = seatsOf(map.cabin).filter(x => x.kind === 'EXIT' && !map.taken.includes(x.no));   // 비상구 옆자리만 남았으면 돕겠다고 하고 거기에 앉는다
  attempt(() => checkIn(p, segmentNo, last.slice(0, p.seats).map((x, i) => ({ passengerNo: i + 1, seatNo: x.no })), true));
});

when('board', ({ locator, flightId }) => {
  const p = s.pnrs[locator], segmentNo = p?.status === 'TICKETED' && place(p, flightId);
  if (!segmentNo) return;
  const f = flightOf(p.segments[segmentNo - 1]);
  if (f.delayMinutes && ms(leaves(f)) - nowMs() > 35 * 60000 && ms(f.departureAt) - nowMs() < 35 * 60000) {
    return schedule(ms(leaves(f)) - (11 + Math.random() * 22) * 60000, 'board', { locator, flightId });   // 늦어진 만큼 늦게 온다
  }
  for (const pass of passes(p, segmentNo)) attempt(() => scan(flightId, pass.code));
});

/** 일행이 한 줄에 앉을 수 있는 줄을 아무 데나 골라 창가부터 앉는다. 비상구 옆과 넓은 자리는 비켜 가고, 그런 줄이 없으면 자리를 맡긴다. */
function pick({ cabin, taken }, people) {
  const free = seatsOf(cabin).filter(x => !['EXIT', 'WIDE'].includes(x.kind) && !taken.includes(x.no)).map(x => x.no);
  const row = shuffled(Object.values(Object.groupBy(free, no => parseInt(no, 10)))).find(seats => seats.length >= people) ?? [];
  const seats = Math.random() < 0.5 ? row : row.toReversed();
  return Array.from({ length: people }, (_, i) => ({ passengerNo: i + 1, seatNo: seats[i] ?? null }));
}

export function shuffled(list) {
  return list.map(x => [Math.random(), x]).sort((a, b) => a[0] - b[0]).map(([, x]) => x);
}

