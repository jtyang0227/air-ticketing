// 찾기, 예약, 대기, 발권 시한. 진짜 서버의 flight와 pnr 패키지다.
import { shown } from './extras.js';
import { BRANDS, adultTotal, inOrder, quote, seated, sum } from './fares.js';
import { CHECK_IN_CLOSES, CHECK_IN_OPENS, DAYS, MAX_SEATS, SALES_CLOSE, available, cabinOf, existing, flight, flightsOn, lands, leaves, locatorFrom, onSale, saleOf } from './flights.js';
import { conflict, invalid, notFound } from './refusal.js';
import { next, now, s, schedule, when } from './state.js';
import { addDays, comma, dayOf, earlier, ms, plus, words } from './time.js';

export const GROUP = 7;               // 이 인원부터는 단체로 보고 시한이 지나도 직원에게 먼저 알린다
export const WAIT_CLOSE = 3 * 60;     // 출발이 이만큼 남을 때까지 확정되지 않으면 대기를 거둔다
export const WAIT_HOLD = 2 * 60;      // 대기에서 확정된 손님에게 주는 시간

// ---------- 찾기 ----------

export function search({ origin, destination, date, seats = 1 }) {
  const count = Number(seats);
  if (!(count >= 1 && count <= MAX_SEATS)) throw invalid('SEAT_COUNT', '좌석은 1석부터 9석까지 찾을 수 있습니다.');
  return flightsOn(date).filter(f => f.origin === origin && f.destination === destination && onSale(f)).map(f => {
    const { flightId, flightNo, departureAt, arrivalAt, delayMinutes } = f;
    const classes = Object.entries(f.classes).map(([bookingClass, { amount }]) => {
      const left = available(flightId, bookingClass), sale = saleOf(flightId, bookingClass);
      return { bookingClass, brand: BRANDS[bookingClass].name, fare: amount, total: adultTotal(amount), bookableSeats: Math.min(left, MAX_SEATS), waitlist: left < count,
        ...(sale && { sale: { saleId: sale.id, opensAt: sale.opensAt } }) };
    });
    return { flightId, flightNo, origin, destination, departureAt, arrivalAt, delayMinutes, aircraft: cabinOf(f).aircraft, classes };
  });
}

/** 날마다 등급마다 가장 싼 값. 싼 등급부터 주고, 살 수 있는 좌석이 없는 날과 등급은 뺀다. 특가에 걸린 좌석도 줄을 서기 전에는 살 수 없으므로 셈하지 않는다. */
export function calendar({ origin, destination, from, days = 31 }) {
  const count = Math.min(92, Math.max(1, Number(days)));
  return Array.from({ length: Math.min(count, DAYS + 1) }, (_, i) => addDays(from, i)).flatMap(date => {
    const lowest = {};
    for (const f of flightsOn(date).filter(f => f.origin === origin && f.destination === destination && onSale(f))) {
      for (const [bookingClass, { amount }] of Object.entries(f.classes)) {
        const seats = available(f.flightId, bookingClass);
        if (!seats || saleOf(f.flightId, bookingClass)) continue;
        const day = lowest[bookingClass] ??= { date, bookingClass, brand: BRANDS[bookingClass].name, total: Infinity, seats: 0 };
        day.total = Math.min(day.total, adultTotal(amount));
        day.seats += seats;
      }
    }
    return Object.values(lowest).sort((a, b) => a.total - b.total);
  });
}

// ---------- 좌석 ----------

const move = (seat, by) => { s.taken[seat.flightId + seat.bookingClass] = (s.taken[seat.flightId + seat.bookingClass] ?? 0) + by; };

/** 하나라도 모자라면 아무것도 잡지 않는다. */
export function take(seats, count) {
  if (seats.some(seat => available(seat.flightId, seat.bookingClass) < count)) throw conflict('NO_SEATS', '고른 편에 남은 좌석이 모자랍니다.');
  seats.forEach(seat => move(seat, count));
}

/** 돌아온 좌석은 다시 팔기 전에 대기 손님에게 먼저 준다. */
export function giveBack(seats, count) {
  seats.forEach(seat => move(seat, -count));
  seats.forEach(offer);
}

/** 먼저 온 순서로 본다. 인원이 남은 좌석보다 많으면 다음 손님에게 준다. */
export function offer(seat) {
  for (const p of byTime().filter(p => p.status === 'WAITLISTED' && same(p.segments[0], seat))) {
    if (available(seat.flightId, seat.bookingClass) < p.seats) continue;
    move(seat, p.seats);
    price(p);
    p.status = 'HELD';
    p.ticketingLimit = earlier(plus(now(), WAIT_HOLD), plus(flight(seat.flightId).departureAt, -SALES_CLOSE));
    schedule(ms(p.ticketingLimit) + 1000, 'expire', { locator: p.locator });
    addWork('WAITLIST_CONFIRMED', p.locator, `대기 예약 ${p.locator}이 확정됐습니다. ${words(p.ticketingLimit)}까지 결제하도록 알려 주세요.`);
  }
}

// ---------- 예약 ----------

export const same = (a, b) => a.flightId === b.flightId && a.bookingClass === b.bookingClass;
export const types = p => p.passengers.map(x => x.type);
/** 먼저 예약한 순서. */
export const byTime = () => Object.values(s.pnrs).sort((a, b) => a.bookedAt < b.bookedAt ? -1 : a.bookedAt > b.bookedAt ? 1 : a.no - b.no);
export const flightOf = segment => flight(segment.flightId);

/** 값을 매길 때마다 한 줄씩 남긴다. 직원 화면의 이력에 쓴다. */
export function store(p, items, at = now()) {
  Object.assign(p, { items: inOrder(items), total: sum(items) });
  p.priced.push([at, p.total]);
}
const price = p => store(p, quote(types(p), p.segments).items);

export function newPnr(values) {
  let locator = values.locator;
  while (!locator || s.pnrs[locator]) locator = locatorFrom(Math.random);
  const p = { no: next(), bookedAt: now(), cancelReason: null, ticketingOption: 'DELAY_TO_CANCEL', total: null, refunded: 0, items: [], priced: [], tickets: [], extras: [], troubles: [], works: [], ...values, locator };
  return s.pnrs[locator] = p;
}

/** 예약 키가 있으면 같은 요청이 다시 와도 처음 잡은 예약을 돌려준다. */
export function booked(request, key) {
  const before = key && s.pnrs[s.keys[key]];
  if (before && before.contactPhone !== request.contactPhone) throw invalid('KEY_REUSED', '다른 예약에 쓴 키입니다.');
  return before || null;
}

export function book(request, key, guest = false) {
  const { segments, passengers, waitlist } = request;
  const count = checkPassengers(passengers);
  const itinerary = checkOrder(segments);
  itinerary.forEach(checkOpen);
  checkAges(passengers, itinerary);
  const { total, items, ticketingMinutes } = quote(passengers.map(p => p.type), segments);
  if (request.expectedTotal != null) checkTotal(request.expectedTotal, total);
  if (waitlist) requireFull(segments, count);
  else take(segments, count);
  const departure = itinerary[0].departureAt;
  const p = newPnr({
    status: waitlist ? 'WAITLISTED' : 'HELD', contactPhone: request.contactPhone, seats: count,
    ticketingOption: !waitlist && count >= GROUP && ticketingMinutes >= 60 ? 'DELAY_TO_QUEUE' : 'DELAY_TO_CANCEL',
    ticketingLimit: waitlist ? plus(departure, -WAIT_CLOSE) : earlier(plus(now(), ticketingMinutes), plus(departure, -SALES_CLOSE)),
    segments: segments.map(({ flightId, bookingClass }) => ({ flightId, bookingClass, waived: false })),
    passengers: passengers.map((x, i) => ({ passengerNo: i + 1, type: x.type, lastName: x.lastName.toUpperCase(), firstName: x.firstName.toUpperCase(), birthDate: x.birthDate ?? null, associatedAdultNo: x.associatedAdult ?? null })),
    ...(guest ? { guest } : {}),
  });
  if (!waitlist) store(p, items);
  if (key) s.keys[key] = p.locator;
  schedule(ms(p.ticketingLimit) + 1000, 'expire', { locator: p.locator });
  return p;
}

/** 예약번호만으로는 열어 주지 않고, 승객 한 명의 성까지 맞아야 한다. */
export function find(locator, lastName = '') {
  const p = s.pnrs[locator.toUpperCase()];
  if (p?.passengers.some(x => x.lastName.toUpperCase() === lastName.trim().toUpperCase())) return p;
  throw notFound('PNR_NOT_FOUND', '예약번호와 성이 맞는 예약이 없습니다.');
}

/** 결제하기 전에 한 구간을 다른 편으로 바꾼다. 시한은 줄기만 한다. */
export function changeSegment(p, segmentNo, to) {
  requireHeld(p);
  const old = replaceable(p, segmentNo, to);
  swap(old, to, p.seats);
  p.segments[segmentNo - 1] = { ...to, waived: false };
  price(p);
  const minutes = Math.min(...p.segments.map(x => BRANDS[x.bookingClass].minutes));
  p.ticketingLimit = earlier(p.ticketingLimit, earlier(plus(now(), minutes), plus(flightOf(p.segments[0]).departureAt, -SALES_CLOSE)));
  schedule(ms(p.ticketingLimit) + 1000, 'expire', { locator: p.locator });
}

export function swap(from, to, count) {
  take([to], count);
  giveBack([{ flightId: from.flightId, bookingClass: from.bookingClass }], count);
}

export function cancel(p) {
  if (p.status === 'HELD' || p.status === 'WAITLISTED') close(p, 'REQUEST', p.segments);
  else if (p.status === 'TICKETING') throw paying();
  else if (p.status === 'TICKETED') throw conflict('TICKETED_PNR', '이미 항공권이 나온 예약입니다. 무효나 환불로 정리해야 합니다.');
}

/** 예약을 닫고, 아직 타지 않은 구간의 좌석을 돌려준다. */
export function close(p, reason, unused) {
  const waiting = p.status === 'WAITLISTED';
  Object.assign(p, { status: 'CANCELLED', cancelReason: reason, cancelledAt: now() });
  if (!waiting) giveBack(unused, p.seats);
}

/** 발권 시한이 지났다. 그사이 결제했거나 시한이 달라졌으면 할 일이 없다. */
when('expire', ({ locator }) => {
  const p = s.pnrs[locator];
  if (!p || !['HELD', 'WAITLISTED'].includes(p.status) || p.ticketingLimit >= now()) return;
  if (p.ticketingOption === 'DELAY_TO_QUEUE') {
    addWork('TIME_LIMIT', locator, `단체 예약 ${locator}의 발권 시한이 지났습니다. 하루 안에 처리하지 않으면 자동으로 취소됩니다.`);
    Object.assign(p, { ticketingLimit: plus(now(), 24 * 60), ticketingOption: 'DELAY_TO_CANCEL' });
    schedule(ms(p.ticketingLimit) + 1000, 'expire', { locator });
    return;
  }
  close(p, 'TIME_LIMIT', p.segments);
  if (p.guest) delete s.pnrs[locator];   // 가짜 손님이 놓친 예약은 다시 볼 사람이 없다
});

// ---------- 확인 ----------

function checkPassengers(passengers) {
  const count = passengers.filter(p => seated(p.type)).length;
  if (count > MAX_SEATS) throw invalid('SEAT_COUNT', '한 예약에는 좌석을 9석까지 담을 수 있습니다.');
  if (!passengers.some(p => p.type === 'ADULT')) throw invalid('ADULT_REQUIRED', '어른이 한 명 이상 있어야 합니다.');
  const holding = new Set();
  for (const p of passengers) {
    if (p.type !== 'HELD_INFANT') {
      if (p.associatedAdult != null) throw invalid('INFANT_ADULT', '유아가 아닌 승객에게는 안는 어른을 적지 않습니다.');
    } else if (passengers[p.associatedAdult - 1]?.type !== 'ADULT' || holding.has(p.associatedAdult)) {
      throw invalid('INFANT_ADULT', '유아마다 안고 탈 어른이 한 명씩 있어야 합니다.');
    } else holding.add(p.associatedAdult);
  }
  return count;
}

export const AGES = { ADULT: [12, 200], CHILD: [0, 12], HELD_INFANT: [0, 2] };

/** 나이는 예약하는 날이 아니라 출발하는 날로 따진다. */
export function age(birthDate, day) {
  const years = Number(day.slice(0, 4)) - Number(birthDate.slice(0, 4));
  return day.slice(5) < birthDate.slice(5) ? years - 1 : years;
}

function checkAges(passengers, itinerary) {
  for (const p of passengers) {
    const [from, below] = AGES[p.type];
    if (!p.birthDate) {
      if (p.type !== 'ADULT') throw invalid('BIRTH_DATE', '어린이와 유아는 생일을 적어야 합니다.');
    } else if (!itinerary.map(f => dayOf(f.departureAt)).every(day => p.birthDate <= day && age(p.birthDate, day) >= from && age(p.birthDate, day) < below)) {
      throw invalid('PASSENGER_AGE', `${p.firstName} 승객은 출발하는 날 나이가 고른 유형과 맞지 않습니다.`);
    }
  }
}

function requireFull(segments, count) {
  if (segments.length > 1) throw invalid('WAITLIST_SEGMENT', '대기는 한 구간씩 받습니다.');
  if (available(segments[0].flightId, segments[0].bookingClass) >= count) throw conflict('SEATS_AVAILABLE', '지금 좌석이 있습니다. 대기하지 않고 바로 예약할 수 있습니다.');
}

/** 결항한 구간은 어차피 바꿔야 하므로 앞뒤를 견줄 때 뺀다. */
function checkOrder(segments) {
  let before;
  return segments.map(({ flightId }) => {
    const f = existing(flightId);
    if (!f.cancelled) {
      if (before && leaves(f) <= lands(before)) throw invalid('SEGMENT_ORDER', '다음 구간은 앞 구간이 도착한 뒤에 출발해야 합니다.');
      before = f;
    }
    return f;
  });
}

function checkOpen(f) {
  requireFlying(f);
  if (!onSale(f)) throw conflict('SALES_CLOSED', `${f.flightNo}편은 판매가 끝났습니다.`);
}

export function requireFlying(...flights) {
  const lost = flights.find(f => f.cancelled);
  if (lost) throw conflict('FLIGHT_CANCELLED', `${lost.flightNo}편은 결항됐습니다.`);
}

export function requireHeld(p) {
  const why = {
    WAITLISTED: () => conflict('WAITLISTED_PNR', '아직 좌석이 확정되지 않은 대기 예약입니다.'), TICKETING: paying,
    TICKETED: () => conflict('ALREADY_TICKETED', '이미 항공권이 나온 예약입니다.'), CANCELLED: () => conflict('PNR_CANCELLED', '취소된 예약입니다.'),
  }[p.status];
  if (why) throw why();
}

export const paying = () => conflict('PAYMENT_IN_PROGRESS', '결제 결과를 확인하는 중입니다. 잠시 뒤에 다시 열어 보세요.');

export function checkTotal(seen, amount) {
  if (seen !== amount) throw conflict('PRICE_CHANGED', `보신 금액은 ${comma(seen)}원인데 지금은 ${comma(amount)}원입니다.`);
}

export function segmentOf(p, segmentNo) {
  const found = p.segments[segmentNo - 1];
  if (!found) throw invalid('SEGMENT_NOT_FOUND', '그 구간은 이 예약에 없습니다.');
  return found;
}

/** 바꾸려는 구간을 확인하고 지금 구간을 돌려준다. 특가로는 바꿀 수 없다. 그러지 않으면 특가 대기열을 건너뛰게 된다. */
export function replaceable(p, segmentNo, to) {
  const old = segmentOf(p, segmentNo);
  if (same(old, to)) throw invalid('SAME_SEGMENT', '지금과 같은 편, 같은 등급입니다.');
  if (quote(['ADULT'], [to]).ticketingMinutes < 60) throw conflict('SALE_FARE', '특가로는 바꿀 수 없습니다.');
  const [from, there] = [flightOf(old), flightOf(to)];
  if (from.origin !== there.origin || from.destination !== there.destination) throw invalid('ROUTE', '출발지와 도착지가 같은 편으로만 바꿀 수 있습니다.');
  checkOrder(p.segments.map((x, i) => i === segmentNo - 1 ? to : x));
  checkOpen(there);
  return old;
}

// ---------- 직원이 볼 일 ----------

export function addWork(kind, locator, note) {
  if (s.work.some(w => w.note === note)) return;
  s.work.unshift({ id: next(), kind, locator, note, createdAt: now() });
  s.pnrs[locator]?.works.push([now(), note]);
}

// ---------- 화면에 주는 모습 ----------

export function view(p) {
  const segments = p.segments.map((x, i) => {
    const { flightId, flightNo, origin, destination, departureAt, arrivalAt, delayMinutes, cancelled } = flightOf(x);
    return { segmentNo: i + 1, flightId, flightNo, aircraft: cabinOf(flightOf(x)).aircraft, origin, destination, departureAt, arrivalAt, delayMinutes, cancelled, bookingClass: x.bookingClass, seats: p.seats, waived: x.waived,
      checkInFrom: plus(departureAt, -CHECK_IN_OPENS), checkInUntil: plus(departureAt, delayMinutes - CHECK_IN_CLOSES) };
  });
  const tickets = [...p.tickets].sort((a, b) => a.passengerNo - b.passengerNo || (a.ticketNo < b.ticketNo ? -1 : 1)).map(({ ticketNo, passengerNo, status, originalNo, issuedAt, coupons }) => ({ ticketNo, passengerNo, status, originalNo, issuedAt,
    coupons: coupons.map(({ couponNo, segmentNo, flightId, bookingClass, status, seat }) => {
      const { flightNo, departureAt } = flight(flightId);
      return { couponNo, segmentNo, flightNo, departureAt, bookingClass, status, seatNo: seat?.seatNo ?? null };
    }) }));
  const troubled = p.cancelReason === 'DISRUPTION' || segments.some(x => x.waived || x.delayMinutes > 0);
  const { locator, status, cancelReason, contactPhone, ticketingOption, ticketingLimit, total, refunded } = p;
  return { locator, status, cancelReason, contactPhone, ticketingOption, ticketingLimit, total, refunded, segments,
    passengers: p.passengers.map(({ birthDate, ...shown }) => shown), fare: p.items, tickets, extras: shown(p), troubles: troubled ? p.troubles : [] };
}

