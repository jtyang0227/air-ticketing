// 직원 화면이 쓰는 주소. 진짜 서버의 desk 패키지다.
import { byTime, offer, view } from './bookings.js';
import { named, sorted } from './extras.js';
import { BRANDS } from './fares.js';
import { SALES_CLOSE, available, cabinOf, existing, flight, flightsOn, guestAt, guests, leaves } from './flights.js';
import { PHONE } from './practice.js';
import { conflict, invalid, notFound } from './refusal.js';
import { newSale } from './sales.js';
import { maskName, maskPhone } from './staff.js';
import { now, s } from './state.js';
import { payments } from './tickets.js';
import { addDays, comma, dayOf, daysBetween, plus, words } from './time.js';

const MOST = 50;
const LIVE = ['HELD', 'TICKETING', 'TICKETED'];
const add = (list, of) => list.reduce((total, x) => total + of(x), 0);
const nameOf = x => `${x.lastName} ${x.firstName}`;
const digitsOf = phone => phone.replaceAll('-', '');

// ---------- 예약 찾기 ----------

/** 번호 하나로 정해지는 것은 모든 날에서, 흔한 것(이름, 연락처 끝 네 자리)은 고른 날에 떠나는 편에서만 찾는다. */
export function search({ q: said, date }) {
  const q = said.trim().toUpperCase().replace(/\s+/g, ' '), digits = q.replace(/[- ]/g, '');
  if (/^[A-Z0-9]{6}$/.test(q)) {
    const one = s.pnrs[q] ? row(s.pnrs[q]) : guestRow(guestAt(q));
    if (one) return result([one]);   // 여섯 글자 이름일 수도 있으므로, 없으면 아래에서 이름으로 찾는다
  }
  const own = byTime().reverse();
  if (/^\d{13}$/.test(digits)) return result(own.filter(p => p.tickets.some(t => t.ticketNo === digits)).map(row));
  if (/^\+?\d{8,20}$/.test(digits)) return result(own.filter(p => digitsOf(p.contactPhone) === digits).map(row));
  const four = /^\d{4}$/.test(digits);
  if (!four && !/^[A-Z]+( [A-Z]+)*$/.test(q)) throw invalid('LOOKUP', '예약번호 여섯 자리, 항공권 번호 열세 자리, 연락처, 영문 이름 가운데 하나를 적어 주세요.');
  const flights = flightsOn(date), ids = new Set(flights.map(f => f.flightId));
  const fits = (phone, names) => four ? phone.endsWith(digits) : names.some(name => name.startsWith(q));
  return result([...own.filter(p => p.segments.some(x => ids.has(x.flightId)) && fits(p.contactPhone, p.passengers.map(nameOf))).map(row),
    ...flights.filter(f => !s.adopted[f.flightId]).flatMap(f => guests(f).filter(g => !g.refundedAt && fits(PHONE, [`${g.lastName} GUEST`])).map(g => guestRow({ f, g })))]);
}

const result = found => ({ found: found.slice(0, MOST), more: found.length > MOST });
const leg = ({ flightNo, origin, destination, departureAt, delayMinutes, cancelled }) => ({ flightNo, origin, destination, departureAt, delayMinutes, cancelled });
const row = p => ({ locator: p.locator, status: p.status, name: maskName(nameOf(p.passengers[0])), people: p.passengers.length, phone: maskPhone(p.contactPhone), legs: p.segments.map(x => leg(flight(x.flightId))) });
/** 체험판을 열기 전에 산 손님은 직원이 열어 볼 때에야 그 편의 손님을 모두 예약으로 옮겨 적는다. */
const guestRow = found => found && { locator: found.g.locator, status: 'TICKETED', name: maskName(`${found.g.lastName} GUEST`), people: found.g.seats, phone: maskPhone(PHONE), legs: [leg(found.f)] };

export const boughtBefore = locator => [s.pnrs[locator] ? null : guestAt(locator)].filter(Boolean).map(({ f }) => f.flightId);

export function open(locator) {
  const p = s.pnrs[locator];
  if (!p) throw notFound('PNR_NOT_FOUND', '그런 예약번호가 없습니다.');
  return { pnr: view(p), history: history(p) };
}

// ---------- 있었던 일 ----------

const WHY = { REQUEST: '손님이 취소했습니다.', TIME_LIMIT: '시한까지 결제하지 않아 취소했습니다.', VOID: '항공권을 무효로 하고 예약을 닫았습니다.', REFUND: '항공권을 환불하고 예약을 닫았습니다.',
  DISRUPTION: '타실 편이 결항돼 예약을 닫았습니다.' };

/** 기록을 모아 시간 순서로 적는다. 같은 초에 생긴 일은 turn의 순서로 놓는다. */
function history(p) {
  const events = [], tell = (at, turn, text) => events.push({ at, turn, text });
  tell(p.bookedAt, 1, '예약이 만들어졌습니다.');
  p.priced.forEach(([at, total]) => tell(at, 2, `${comma(total)}원으로 값을 매겨 적어 두었습니다.`));
  for (const { type, amount, status, cardLast4, reason, doneAt } of payments(p, true)) {
    const card = `카드(끝 번호 ${cardLast4})로 ${comma(amount)}원을`;
    if (type === 'CANCEL') tell(doneAt, 8, `${card} 돌려주었습니다.`);
    else tell(doneAt, 3, status === 'DONE' ? `${card} 받았습니다.` : status === 'FAILED' ? `카드 결제 ${comma(amount)}원이 되지 않았습니다. ${reason}` : `카드 결제 ${comma(amount)}원의 결과를 기다리고 있습니다.`);
  }
  each(p.tickets, t => t.fareNo, list => tell(list[0].issuedAt, 4, `항공권 ${list.length}장${list[0].originalNo ? '을 새 번호로 다시 냈습니다.' : '이 나왔습니다.'}`));
  const extras = sorted(p.extras.filter(e => e.issuedAt)), all = list => list.map(e => named(p, e)).join(', ');
  each(extras, e => e.soldWith, list => tell(list[0].issuedAt, 5, `부가서비스를 샀습니다. ${all(list)}.`));
  each(extras.filter(e => e.returnedAt), e => e.returnedAt, list => tell(list[0].returnedAt, 5, `부가서비스를 되돌렸습니다. ${all(list)}.`));
  p.troubles.toReversed().forEach(t => tell(t.toldAt, 5, `문자를 보냈습니다. ${t.message}`));
  const seats = p.tickets.flatMap(t => t.coupons).filter(c => c.seat).map(c => ({ ...c.seat, flightNo: flight(c.flightId).flightNo, flightId: c.flightId }));
  const last = (list, key) => list.map(x => x[key]).sort().at(-1);
  each(seats, x => x.flightId, list => tell(last(list, 'checkedInAt'), 6, `${list[0].flightNo}편 탑승 수속을 ${list.length}명이 마쳤습니다.`));
  each(seats.filter(x => x.boardedAt), x => x.flightId, list => tell(last(list, 'boardedAt'), 7, `${list[0].flightNo}편에 ${list.length}명이 탔습니다.`));
  if (p.cancelledAt) tell(p.cancelledAt, 7, WHY[p.cancelReason]);
  p.works.forEach(([at, note]) => tell(at, 9, `직원이 볼 일로 올렸습니다. ${note}`));
  return events.sort((a, b) => a.at < b.at ? -1 : a.at > b.at ? 1 : a.turn - b.turn).map(({ at, text }) => ({ at, text }));
}

const each = (list, by, work) => Object.values(Object.groupBy(list, by)).forEach(work);

// ---------- 승객 명단 ----------

/** 이 편에 타거나 기다리는 사람을 이름 순서로. 이 편을 타고 남은 구간만 환불한 예약은 취소됐어도 넣는다. */
export function boarders(flightId) {
  return byTime().flatMap(p => p.segments.flatMap((x, i) => x.flightId !== flightId ? [] : p.passengers.flatMap(who => {
    const coupon = p.tickets.filter(t => t.passengerNo === who.passengerNo).flatMap(t => t.coupons).find(c => c.segmentNo === i + 1 && ['OPEN', 'CKIN', 'LFTD', 'FLWN'].includes(c.status));
    if (p.status === 'CANCELLED' && coupon?.status !== 'FLWN') return [];
    const extras = p.extras.filter(e => e.passengerNo === who.passengerNo && e.segmentNo === i + 1 && e.status === 'ISSUED');
    return [{ who, row: { locator: p.locator, status: p.status, type: who.type, name: maskName(nameOf(who)), bookingClass: x.bookingClass, boughtSeat: extras.find(e => e.seatNo)?.seatNo ?? null, seatNo: coupon?.seat?.seatNo ?? null,
      boarded: ['LFTD', 'FLWN'].includes(coupon?.status), bagKg: who.type === 'HELD_INFANT' ? 0 : BRANDS[x.bookingClass].bagKg + add(extras, e => e.kg ?? 0), phone: maskPhone(p.contactPhone) } }];
  }))).sort((a, b) => compare(a.who.lastName, b.who.lastName) || compare(a.who.firstName, b.who.firstName)).map(x => x.row);
}
const compare = (a, b) => a < b ? -1 : a > b ? 1 : 0;

// ---------- 좌석과 운임 ----------

/** 비싼 등급부터. 결항한 편은 남은 좌석이 0이므로, 나간 좌석을 정원에서 빼지 않고 예약에서 센다. */
function linesOf(f) {
  const seats = (bookingClass, statuses) => add(Object.values(s.pnrs).filter(p => statuses.includes(p.status)), p => p.seats * p.segments.filter(x => x.flightId === f.flightId && x.bookingClass === bookingClass).length);
  return Object.entries(f.classes).sort(([a], [b]) => BRANDS[b].minutes - BRANDS[a].minutes).map(([bookingClass, { capacity, amount }]) => {
    const left = available(f.flightId, bookingClass);
    return { bookingClass, brand: BRANDS[bookingClass].name, capacity, booked: f.cancelled ? seats(bookingClass, LIVE) : capacity - left, left, waiting: seats(bookingClass, ['WAITLISTED']), amount };
  });
}

export function sheet(flightId) {
  const f = existing(flightId), classes = linesOf(f), { flightNo, origin, destination, departureAt, arrivalAt, delayMinutes, cancelled } = f;
  return { flight: { id: flightId, flightNo, origin, destination, departureAt, arrivalAt, delayMinutes, cancelled, cabin: f.cabin }, aircraft: cabinOf(f).aircraft, seats: cabinOf(f).capacity, classes };
}

function setClass(flightId, bookingClass, capacity, amount) {
  s.flights[flightId] = { ...s.flights[flightId], classes: { ...flight(flightId).classes, [bookingClass]: { capacity, amount } } };
}

function requireOpen(flightId) {
  const f = existing(flightId);
  if (f.cancelled) throw conflict('FLIGHT_CANCELLED', `${f.flightNo}편은 결항됐습니다.`);
  if (now() >= leaves(f)) throw conflict('DEPARTED', '이미 떠난 편입니다.');
  return f;
}

function checkAmount(amount) {
  if (amount < 1000 || amount > 1000000 || amount % 100) throw invalid('AMOUNT', '운임은 1,000원부터 1,000,000원까지 100원 단위로 적어야 합니다.');
}

const written = plans => plans.map(x => `${x.bookingClass} ${x.capacity} ${x.amount}`).sort().join();

/** before는 직원이 화면에서 본 값이다. 그사이 다른 직원이 고쳤으면 덮어쓰지 않고 멈춘다. */
export function change(flightId, { before, after }) {
  requireOpen(flightId);
  const now = sheet(flightId), wanted = Object.fromEntries(after.map(x => [x.bookingClass, x]));
  if (written(now.classes) !== written(before)) throw conflict('SHEET_CHANGED', '그사이 다른 직원이 이 편을 고쳤습니다. 지금 값을 다시 보고 고쳐 주세요.');
  if (after.length !== now.classes.length || now.classes.some(line => !wanted[line.bookingClass])) throw invalid('CLASSES', '이 편에 있는 등급마다 한 줄씩 적어야 합니다.');
  const seats = add(after, x => x.capacity);
  if (seats > now.seats) throw invalid('SEAT_TOTAL', `비행기 좌석은 ${now.seats}석인데 등급마다 나눈 좌석이 모두 ${seats}석입니다.`);
  for (const line of now.classes) {
    if (wanted[line.bookingClass].capacity < line.booked) throw conflict('SEATS_SOLD', `${line.brand} 등급은 이미 ${line.booked}석이 나가서 그보다 줄일 수 없습니다.`);
    checkAmount(wanted[line.bookingClass].amount);
  }
  now.classes.forEach(({ bookingClass }) => setClass(flightId, bookingClass, wanted[bookingClass].capacity, wanted[bookingClass].amount));
  // 늘어난 좌석도 취소표와 똑같이, 다시 팔기 전에 기다리던 손님에게 먼저 준다.
  now.classes.filter(line => wanted[line.bookingClass].capacity > line.capacity).forEach(({ bookingClass }) => offer({ flightId, bookingClass }));
  return sheet(flightId);
}

// ---------- 특가 ----------

const onSale = flightId => Object.values(s.sales).filter(x => now() < x.closesAt && x.flights.includes(flightId)).map(x => x.name).sort()[0] ?? null;

export function candidates({ origin, destination, from, to }) {
  return Array.from({ length: Math.max(0, Math.min(60, daysBetween(from, to) + 1)) }, (_, i) => addDays(from, i)).flatMap(flightsOn)
    .filter(f => f.origin === origin && f.destination === destination && !f.cancelled)
    .map(({ flightId, flightNo, departureAt, classes }) => ({ flightId, flightNo, departureAt, left: add(Object.keys(classes), c => available(flightId, c)), onSale: onSale(flightId) }));
}

export function sales() {
  return Object.values(s.sales).sort((a, b) => b.id - a.id).slice(0, 30).map(({ id, name, opensAt, closesAt, admitLimit, flights }) => {
    const during = p => LIVE.includes(p.status) && p.bookedAt >= opensAt && p.bookedAt <= plus(closesAt, 1 / 60);
    const sold = add(Object.values(s.pnrs).filter(during), p => p.seats * p.segments.filter(x => x.bookingClass === 'K' && flights.includes(x.flightId)).length);
    return { id, name, opensAt, closesAt, admitLimit, flights: flights.length, sold, left: add(flights, flightId => available(flightId, 'K')) };
  });
}

const called = f => `${words(f.departureAt)} ${f.flightNo}편`;
const toSecond = time => time.length === 16 ? `${time}:00` : time;

/** 고른 편 가운데 하나라도 안 되면 아무것도 열지 않는다. */
export function openSale({ name, admitLimit, seats, amount, flightIds, ...wish }) {
  const [opensAt, closesAt] = [toSecond(wish.opensAt), toSecond(wish.closesAt)];
  if (opensAt <= now()) throw invalid('SALE_PERIOD', '여는 시각은 지금보다 뒤여야 합니다.');
  if (closesAt <= opensAt) throw invalid('SALE_PERIOD', '닫는 시각은 여는 시각보다 뒤여야 합니다.');
  checkAmount(amount);
  const chosen = [...new Set(flightIds)].sort((a, b) => a - b).map(requireOpen);
  for (const f of chosen) if (plus(f.departureAt, -SALES_CLOSE) < closesAt) throw conflict('SALE_TOO_LATE', `${called(f)}은 특가를 닫기 전에 판매가 끝납니다.`);
  for (const f of chosen) if (onSale(f.flightId)) throw conflict('ALREADY_ON_SALE', `${called(f)}은 이미 다른 특가에 걸려 있습니다.`);
  chosen.forEach(f => setAside(f, seats, amount));
  return { id: newSale({ name: name.trim(), opensAt, closesAt, admitLimit, flights: chosen.sort((a, b) => compare(a.departureAt, b.departureAt)).map(f => f.flightId) }) };
}

/** 특가 등급에 팔 좌석이 꼭 이만큼 남게 한다. 모자라면 일반 등급부터 빈 좌석을 옮겨 오고, 남으면 일반 등급으로 돌려놓는다. */
function setAside(f, seats, amount) {
  const { flightId } = f, lines = linesOf(f), sale = lines.find(x => x.bookingClass === 'K');
  if (!sale) throw conflict('NO_SALE_CLASS', `${called(f)}에는 특가 등급이 없습니다.`);
  let more = seats - sale.left;
  for (const { bookingClass, capacity, left, amount } of lines.filter(x => x !== sale)) {
    const part = Math.min(more, left);
    if (!part) continue;
    setClass(flightId, bookingClass, capacity - part, amount);
    more -= part;
    if (part < 0) offer({ flightId, bookingClass });
  }
  if (more) throw conflict('NOT_ENOUGH_SEATS', `${called(f)}에는 빈 좌석이 ${add(lines, x => x.left)}석뿐입니다.`);
  setClass(flightId, 'K', sale.capacity + seats - sale.left, amount);
  offer({ flightId, bookingClass: 'K' });
}

/** 남은 특가 좌석을 일반 등급으로 돌려놓고 지금 닫는다. 아직 열지 않았으면 판 것도 없으므로 없던 일로 한다. */
export function closeSale(id) {
  const sale = s.sales[id];
  if (!sale) throw notFound('SALE_NOT_FOUND', '특가를 찾을 수 없습니다.');
  if (now() >= sale.closesAt) throw conflict('SALE_CLOSED', '이미 끝난 특가입니다.');
  for (const flightId of sale.flights) {
    const lines = linesOf(flight(flightId)), k = lines.find(x => x.bookingClass === 'K'), [back] = lines;
    if (!k.left || back === k) continue;
    setClass(flightId, 'K', k.capacity - k.left, k.amount);
    setClass(flightId, back.bookingClass, back.capacity + k.left, back.amount);
    offer({ flightId, bookingClass: back.bookingClass });
  }
  if (now() < sale.opensAt) delete s.sales[id];
  else sale.closesAt = [now(), plus(sale.opensAt, 1 / 60)].sort().at(-1);
}
