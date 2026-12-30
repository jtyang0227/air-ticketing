// 시간표, 이미 타고 있던 손님, 남은 좌석
import { notFound } from './refusal.js';
import { now, s, today } from './state.js';
import { addDays, dayFrom, dayNumber, dayOf, daysBetween, earlier, iso, ms, plus } from './time.js';

/** 진짜 서버의 SampleSchedule과 같은 시간표. 편명, 출발, 도착, 시각, 걸리는 분, 평일 낮의 일반 운임. */
const ROUTES = [
  ['ZX101', 'GMP', 'CJU', '07:10', 70, 89000], ['ZX105', 'GMP', 'CJU', '12:30', 70, 89000], ['ZX109', 'GMP', 'CJU', '18:40', 70, 89000],
  ['ZX102', 'CJU', 'GMP', '09:05', 70, 89000], ['ZX106', 'CJU', 'GMP', '14:20', 70, 89000], ['ZX110', 'CJU', 'GMP', '20:30', 70, 89000],
  ['ZX301', 'PUS', 'CJU', '10:00', 55, 71000], ['ZX302', 'CJU', 'PUS', '16:10', 55, 71000],
];
const SEATS = { Y: 60, M: 30, K: 4 };
export const DAYS = 30;            // 시간표는 30일 치만 연다
const HISTORY = 14;                // 체험판을 열기 전에 떠난 편은 두 주 치
export const SALES_CLOSE = 60;     // 출발 한 시간 전에 판매를 닫는다
export const MAX_SEATS = 9;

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
  const [flightNo, origin, destination, time, minutes, base] = route;
  const departureAt = `${day}T${time}:00`, price = fares(base, day, time);
  const classes = Object.fromEntries(Object.entries(SEATS).map(([c, capacity]) => [c, { capacity, amount: price[c] }]));
  return { flightId: id, flightNo, origin, destination, departureAt, arrivalAt: plus(departureAt, minutes), classes };
}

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
export const capacity = f => Object.values(f.classes).reduce((sum, c) => sum + c.capacity, 0);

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

function arrive(f) {
  const roll = dice(f.flightId * 7919), departure = ms(f.departureAt), left = { ...SEATS };
  const last = iso(departure - 90 * 60000), wanted = Math.min(94, Math.round(94 * (0.72 + roll() * 0.3)));
  const parties = [];
  for (let sum = 0; sum < wanted;) {
    const seats = Math.min(wanted - sum, [1, 1, 1, 2, 2, 2, 3, 4][Math.floor(roll() * 8)]);
    const day = dayOf(iso(departure + Math.log(1 - roll() * 0.96) * 9 * 86400000));   // 사는 날은 평균 아흐레 전, 이를수록 드물다
    const at = `${day}T${String(7 + Math.floor(roll() * 17)).padStart(2, '0')}:${String(Math.floor(roll() * 60)).padStart(2, '0')}:00`;
    parties.push({ seats, boughtAt: earlier(at, last) });
    sum += seats;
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

export const onSale = f => !f.cancelled && f.departureAt >= plus(now(), SALES_CLOSE);
export const near = (from, to) => Math.abs(daysBetween(dayOf(from), dayOf(to)));
