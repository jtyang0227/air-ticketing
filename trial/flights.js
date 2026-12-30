// 시간표, 이미 타고 있던 손님, 남은 좌석
import { CABINS } from './cabins.js';
import { notFound } from './refusal.js';
import { now, s, today } from './state.js';
import { addDays, dayFrom, dayNumber, dayOf, daysBetween, earlier, iso, ms, plus } from './time.js';

/** 진짜 서버의 SampleSchedule과 같은 시간표. 편명, 출발, 도착, 시각, 걸리는 분, 평일 낮의 일반 운임, 비행기. */
const ROUTES = [
  ['ZX101', 'GMP', 'CJU', '07:10', 70, 89000, '738-189'], ['ZX105', 'GMP', 'CJU', '12:30', 70, 89000, '738-174'], ['ZX109', 'GMP', 'CJU', '18:40', 70, 89000, '32Q-194'],
  ['ZX102', 'CJU', 'GMP', '09:05', 70, 89000, '738-189'], ['ZX106', 'CJU', 'GMP', '14:20', 70, 89000, '738-174'], ['ZX110', 'CJU', 'GMP', '20:30', 70, 89000, '32Q-194'],
  ['ZX301', 'PUS', 'CJU', '10:00', 55, 71000, 'AT7-70'], ['ZX302', 'CJU', 'PUS', '16:10', 55, 71000, 'AT7-70'],
];
/** 비행기의 좌석을 등급마다 나눈 것. 특가가 네 석이고, 나머지의 3분의 1이 실속이다. */
function split(cabin) {
  const seats = CABINS[cabin].capacity, K = 4, M = Math.floor((seats - K) / 3);
  return { Y: seats - M - K, M, K };
}
export const DAYS = 30;            // 시간표는 30일 치만 연다
const HISTORY = 14;                // 체험판을 열기 전에 떠난 편은 두 주 치
export const SALES_CLOSE = 60;     // 출발 한 시간 전에 판매를 닫는다
export const MAX_SEATS = 9;
export const CHECK_IN_OPENS = 24 * 60, CHECK_IN_CLOSES = 30;   // 탑승 수속은 출발 24시간 전부터 30분 전까지

export const firstDay = () => addDays(dayOf(s.born), -HISTORY);
const down = (amount, unit) => Math.floor(amount / unit) * unit;

/** 금요일과 주말은 비싸고, 이른 아침과 늦은 저녁은 싸다. */
function fares(base, day, time) {
  const weekday = new Date(day).getUTCDay(), hour = Number(time.slice(0, 2));
  const week = weekday === 5 || weekday === 0 ? 125 : weekday === 6 ? 115 : 100;
  const fare = Math.floor(base * (hour < 8 || hour >= 20 ? week - 12 : week) / 100);
  return { Y: down(fare, 100), M: down(fare * 7 / 10, 100), K: down(fare / 3, 100) };
}

/** 편 번호에서 날짜와 시간표 줄을 바로 알 수 있어서 시간표는 저장하지 않는다. */
function onTimetable(id) {
  const route = ROUTES[id % 10 - 1], day = dayFrom(Math.floor(id / 10));
  if (!route || day < firstDay() || day >= addDays(today(), DAYS)) return null;
  const [flightNo, origin, destination, time, minutes, base, cabin] = route;
  const departureAt = `${day}T${time}:00`, price = fares(base, day, time);
  const classes = Object.fromEntries(Object.entries(split(cabin)).map(([c, capacity]) => [c, { capacity, amount: price[c] }]));
  return { flightId: id, flightNo, origin, destination, departureAt, arrivalAt: plus(departureAt, minutes), cabin, classes };
}

/** 처음 정해 둔 등급별 운임. 체험판을 열기 전에 산 손님은 직원이 운임을 고쳐도 이 값에 산 그대로다. */
export const firstFares = id => (s.extra[id] ?? onTimetable(id)).classes;

export function flight(id) {
  const found = s.extra[id] ?? onTimetable(id);
  return found && { ...found, delayMinutes: 0, cancelled: false, ...s.flights[id] };
}

export function existing(id) {
  const found = flight(id);
  if (!found) throw notFound('FLIGHT_NOT_FOUND', '항공편을 찾을 수 없습니다.');
  return found;
}

export const leaves = f => plus(f.departureAt, f.delayMinutes);
export const lands = f => plus(f.arrivalAt, f.delayMinutes);
/** 등급마다 나누어 파는 좌석을 모두 더한 수. */
export const capacity = f => Object.values(f.classes).reduce((sum, c) => sum + c.capacity, 0);
export const cabinOf = f => CABINS[f.cabin];

/** 그날 뜨는 편을 출발이 이른 것부터. */
export function flightsOn(day) {
  const extra = Object.values(s.extra).filter(f => dayOf(f.departureAt) === day).map(f => f.flightId);
  return [...ROUTES.map((_, i) => dayNumber(day) * 10 + i + 1), ...extra].map(flight).filter(Boolean)
    .sort((a, b) => a.departureAt < b.departureAt ? -1 : a.departureAt > b.departureAt ? 1 : a.flightId - b.flightId);
}

// ---------- 체험판을 열기 전에 산 손님 ----------

const LETTERS = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
const LAST = ['KIM', 'LEE', 'PARK', 'CHOI', 'JUNG', 'KANG', 'CHO', 'YOON', 'JANG', 'LIM', 'HAN', 'OH'];
export const locatorFrom = roll => Array.from({ length: 6 }, () => LETTERS[Math.floor(roll() * LETTERS.length)]).join('');

/** 씨앗이 같으면 늘 같은 차례로 나오는 난수(mulberry32). */
function dice(seed) {
  return () => {
    seed = seed + 0x6D2B79F5 | 0;
    let t = Math.imul(seed ^ seed >>> 15, 1 | seed);
    t = t + Math.imul(t ^ t >>> 7, 61 | t) ^ t;
    return ((t ^ t >>> 14) >>> 0) / 4294967296;
  };
}

const known = new Map();

/**
 * 이 편을 이미 산 손님들. 항공편 번호를 씨앗으로 만들어 언제 물어도 같으므로 저장하지 않는다.
 * 출발이 가까울수록 많이 팔려 있고, 싼 등급부터 없어진다.
 */
export function guests(f) {
  if (s.extra[f.flightId]) return [];
  if (known.get('born') !== s.born) known.clear(), known.set('born', s.born);
  if (!known.has(f.flightId)) known.set(f.flightId, arrive(f).filter(g => g.boughtAt <= s.born));
  return known.get(f.flightId);
}

/** 예약번호로 그 손님을 찾는다. 결항이나 탑승 수속처럼 예약이 있어야 하는 일이 생기기 전까지는 편마다 다시 만들어 본다. */
export function guestAt(locator) {
  for (let day = firstDay(); day < addDays(today(), DAYS); day = addDays(day, 1)) {
    for (const f of flightsOn(day)) {
      const g = guests(f).find(x => x.locator === locator && !x.refundedAt);
      if (g) return { f, g };
    }
  }
  return null;
}

function arrive(f) {
  const roll = dice(f.flightId * 7919), departure = ms(f.departureAt), left = split(f.cabin), seats = cabinOf(f).capacity;
  const last = iso(departure - 90 * 60000), wanted = Math.min(seats, Math.round(seats * (0.72 + roll() * 0.3)));
  const parties = [];
  for (let sum = 0; sum < wanted;) {
    const people = Math.min(wanted - sum, [1, 1, 1, 2, 2, 2, 3, 4][Math.floor(roll() * 8)]);
    const day = dayOf(iso(departure + Math.log(1 - roll() * 0.96) * 9 * 86400000));   // 사는 날은 평균 아흐레 전, 이를수록 드물다
    const at = `${day}T${String(7 + Math.floor(roll() * 17)).padStart(2, '0')}:${String(Math.floor(roll() * 60)).padStart(2, '0')}:00`;
    parties.push({ seats: people, boughtAt: earlier(at, last) });
    sum += people;
  }
  parties.sort((a, b) => a.boughtAt < b.boughtAt ? -1 : 1);
  return parties.map(party => {
    const wish = roll() < 0.3 ? 'K' : roll() < 0.6 ? 'M' : 'Y';
    const bookingClass = [wish, 'K', 'M', 'Y'].find(c => left[c] >= party.seats) ?? 'Y';
    left[bookingClass] -= party.seats;
    const changedMind = iso(ms(party.boughtAt) + roll() * (departure - ms(party.boughtAt)));
    return {
      ...party, bookingClass, locator: locatorFrom(roll), lastName: LAST[Math.floor(roll() * LAST.length)],
      refundedAt: bookingClass !== 'K' && roll() < 0.05 && changedMind <= s.born ? changedMind : null,
      sitsAt: roll() < 1 / 14 ? null : iso(departure - (35 + roll() ** 3 * 1390) * 60000),   // 끝내 오지 않는 손님도 있다
      boardsAt: iso(departure - (11 + roll() * 22) * 60000),
    };
  });
}

// ---------- 남은 좌석 ----------

/** 결항한 편과 없는 등급은 0이다. */
export function available(id, c) {
  const f = flight(id), all = f?.classes[c]?.capacity;
  if (!all || f.cancelled) return 0;
  const sold = guests(f).filter(g => g.bookingClass === c && !g.refundedAt).reduce((sum, g) => sum + g.seats, 0);
  return Math.max(0, all - sold - (s.taken[id + c] ?? 0));
}

/** 끝나지 않은 특가에 걸린 좌석이면 그 특가. 줄을 서야 살 수 있어서 검색에서 따로 알린다. */
export const saleOf = (id, c) => c === 'K' ? Object.values(s.sales).find(sale => now() < sale.closesAt && sale.flights.includes(id)) : undefined;

export const onSale = f => !f.cancelled && f.departureAt >= plus(now(), SALES_CLOSE);
/** 운항 조회. 상태는 적어 두지 않고 시각으로 정한다. 지난 날은 보여 주지 않는다. */
export function status(day) {
  return day < today() ? [] : flightsOn(day).map(f => {
    const { flightId, flightNo, origin, destination, departureAt, arrivalAt, delayMinutes } = f;
    return { flightId, flightNo, origin, destination, departureAt, arrivalAt, delayMinutes, aircraft: cabinOf(f).aircraft, state: stateOf(f) };
  });
}

/** 오늘부터 뜨는 비행기들과 그 비행기로 뜨는 편들. 좌석이 많은 것부터. */
export function planes() {
  const all = [...ROUTES.map(([flightNo, , , , , , cabin]) => ({ flightNo, cabin })), ...Object.values(s.extra).filter(f => f.departureAt >= today())];
  return Object.values(CABINS).map(cabin => ({ cabin, flightNos: [...new Set(all.filter(f => f.cabin === cabin.code).map(f => f.flightNo))].sort() }))
    .filter(x => x.flightNos.length).sort((a, b) => b.cabin.capacity - a.cabin.capacity);
}

function stateOf(f) {
  if (f.cancelled) return 'CANCELLED';
  if (now() >= lands(f)) return 'ARRIVED';
  if (now() >= leaves(f)) return 'FLYING';
  if (now() > plus(leaves(f), -CHECK_IN_CLOSES)) return 'BOARDING';
  return now() < plus(f.departureAt, -CHECK_IN_OPENS) ? 'SCHEDULED' : 'CHECK_IN';
}

export const near = (from, to) => Math.abs(daysBetween(dayOf(from), dayOf(to)));
