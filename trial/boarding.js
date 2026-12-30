// 탑승 수속과 탑승구. 진짜 서버의 boarding 패키지다.
import { age, flightOf, requireFlying, segmentOf } from './bookings.js';
import { CHECK_IN_CLOSES, CHECK_IN_OPENS, capacity, existing, guests, leaves } from './flights.js';
import { conflict, invalid } from './refusal.js';
import { now, s, scheduleAt, when } from './state.js';
import { live } from './tickets.js';
import { dayOf, plus } from './time.js';

const LETTERS = 'ABCDEF';
export const EXIT_ROW_AGE = 15;
/** 미리 파는 자리의 값. 앞의 몇 줄은 먼저 내리는 자리라 값이 다르다. */
export const SEAT = { frontRows: 3, front: 7000, exit: 10000, other: 3000 };
const rowOf = seatNo => parseInt(seatNo, 10);
const exitRow = seats => Math.floor((Math.floor(seats / LETTERS.length) + 1) / 2);
export const seatsOf = seats => Array.from({ length: seats }, (_, i) => `${Math.floor(i / LETTERS.length) + 1}${LETTERS[i % LETTERS.length]}`);

/** 미리 산 자리. 결제하는 동안 잡아 둔 것까지 센다. */
const boughtOn = flightId => Object.values(s.pnrs).flatMap(p => p.extras.filter(e => e.flightId === flightId && ['PENDING', 'ISSUED'].includes(e.status)));

/** 이 편에 탈 손님과 그 편의 쿠폰, 미리 산 자리. 유아는 adultNo의 어른이 안는다. */
const party = (p, flightId) => live(p).flatMap(t => t.coupons.filter(c => c.flightId === flightId && c.status !== 'EXCH')
  .map(coupon => ({ ...p.passengers[t.passengerNo - 1], coupon, boughtSeat: p.extras.find(e => e.flightId === flightId && e.passengerNo === t.passengerNo && e.status === 'ISSUED')?.seatNo ?? null }))).sort((a, b) => a.passengerNo - b.passengerNo);
const adultNo = who => who.associatedAdultNo;

const everyone = flightId => Object.values(s.pnrs).filter(p => p.tickets.length && p.segments.some(x => x.flightId === flightId)).flatMap(p => party(p, flightId).map(who => ({ p, who })));
const sitting = flightId => everyone(flightId).filter(({ who }) => who.coupon.seat);
const takenOn = flightId => [...new Set([...sitting(flightId).map(({ who }) => who.coupon.seat.seatNo), ...boughtOn(flightId).map(e => e.seatNo)])];

// ---------- 탑승 수속 ----------

export function seatMap(p, segmentNo) {
  const f = flightOf(segmentOf(p, segmentNo)), seats = capacity(f);
  return { capacity: seats, exitRow: exitRow(seats), taken: takenOn(f.flightId) };
}

/** 지금 수속하거나 취소할 수 있는 구간의 항공편. */
function open(p, segmentNo) {
  if (p.status !== 'TICKETED') throw conflict('NOT_TICKETED', '항공권이 나온 예약만 탑승 수속을 할 수 있습니다.');
  const f = flightOf(segmentOf(p, segmentNo));
  requireFlying(f);
  if (now() < plus(f.departureAt, -CHECK_IN_OPENS)) throw conflict('CHECK_IN_NOT_OPEN', '탑승 수속은 출발 24시간 전에 열립니다.');
  if (now() > plus(leaves(f), -CHECK_IN_CLOSES)) throw conflict('CHECK_IN_CLOSED', '탑승 수속은 출발 30분 전에 끝났습니다.');
  return f;
}

/** 고른 사람들이 함께 되거나 함께 안 된다. 이미 수속한 사람은 자리만 바뀐다. */
export function checkIn(p, segmentNo, wishes, helpsAtExit) {
  const f = open(p, segmentNo), people = party(p, f.flightId);
  requireNotBoarded(people);
  const seats = choose(people, wishes, f, helpsAtExit);
  let last = Math.max(0, ...sitting(f.flightId).map(({ who }) => who.coupon.seat.sequenceNo));
  for (const [who, seatNo] of seats) {
    who.coupon.seat = { seatNo, sequenceNo: who.coupon.seat?.sequenceNo ?? ++last, checkedInAt: now(), boardedAt: null };
    who.coupon.status = 'CKIN';
  }
  people.filter(i => adultNo(i) && [...seats.keys()].some(a => a.passengerNo === adultNo(i))).forEach(i => { i.coupon.status = 'CKIN'; });
}

export function undo(p, segmentNo) {
  const f = open(p, segmentNo);
  requireNotBoarded(party(p, f.flightId));
  forget(p, f.flightId);
}

/** 뜨지 않게 된 편의 수속과 탑승을 없던 일로 한다. */
export function forget(p, flightId) {
  for (const { coupon } of party(p, flightId)) Object.assign(coupon, { seat: null, status: ['CKIN', 'LFTD'].includes(coupon.status) ? 'OPEN' : coupon.status });
}

function requireNotBoarded(people) {
  if (people.some(({ coupon }) => !['OPEN', 'CKIN'].includes(coupon.status))) throw conflict('ALREADY_BOARDED', '이미 탑승한 구간입니다.');
}

/** 한 편에서 자리를 고르는 규칙. 탑승 수속할 때와 미리 살 때 똑같이 본다. taken은 남이 앉거나 산 자리이고, 고를 때마다 늘어난다. */
function seating(people, f, helps) {
  const all = seatsOf(capacity(f)), exit = exitRow(all.length), taken = new Set(takenOn(f.flightId));
  return {
    passenger(passengerNo) {
      const who = people.find(x => x.passengerNo === passengerNo && !adultNo(x));
      if (!who) throw invalid('PASSENGER_NOT_FOUND', '자리에 앉을 승객이 아닙니다.');
      return who;
    },
    /** 일행끼리 맞바꿀 수 있도록, 지금 자리에서 먼저 일어난다. */
    leave: who => [who.coupon.seat?.seatNo, who.boughtSeat].forEach(no => taken.delete(no)),
    take(who, seatNo) {
      if (!all.includes(seatNo)) throw invalid('NO_SUCH_SEAT', `${seatNo}는 이 비행기에 없는 자리입니다.`);
      if (taken.has(seatNo)) throw conflict('SEAT_TAKEN', `${seatNo}는 방금 다른 손님이 골랐습니다. 다른 자리를 골라 주세요.`);
      taken.add(seatNo);
      if (rowOf(seatNo) === exit && seatNo !== who.boughtSeat) requireHelper(who, people, f, helps);   // 비상구 옆을 산 손님에게는 살 때 이미 물었다
    },
    anywhere: count => together(all.filter(no => !taken.has(no) && rowOf(no) !== exit), count),
  };
}

function choose(people, wishes, f, helps) {
  const cabin = seating(people, f, helps), seats = new Map();
  for (const { passengerNo, seatNo } of wishes) {
    const who = cabin.passenger(passengerNo), bought = who.boughtSeat;
    if (seats.has(who)) throw invalid('PASSENGER_TWICE', '한 승객에게 자리를 두 번 적었습니다.');
    if (bought && seatNo && seatNo !== bought) throw conflict('SEAT_BOUGHT', `미리 산 ${bought} 자리가 있어 다른 자리로 바꿀 수 없습니다.`);
    seats.set(who, bought ?? seatNo ?? who.coupon.seat?.seatNo ?? null);
    cabin.leave(who);
  }
  seats.forEach((seatNo, who) => { if (seatNo) cabin.take(who, seatNo); });
  const anywhere = [...seats.keys()].filter(who => !seats.get(who));
  if (anywhere.length) cabin.anywhere(anywhere.length).forEach((no, i) => seats.set(anywhere[i], no));
  return seats;
}

/** 탑승 수속이 열리기 전에 미리 파는 자리. 모두 팔 수 있는지 보고 저마다의 값을 준다. */
export function sellSeats(p, f, wishes, helps) {
  const cabin = seating(party(p, f.flightId), f, helps), exit = exitRow(capacity(f));
  return wishes.map(({ passengerNo, seatNo }) => {
    const who = cabin.passenger(passengerNo), row = rowOf(seatNo);
    if (who.boughtSeat) throw conflict('SEAT_BOUGHT', `${who.boughtSeat} 자리를 이미 사셨습니다. 바꾸시려면 산 자리를 먼저 취소해 주세요.`);
    cabin.take(who, seatNo);
    return { passengerNo, seatNo, amount: row === exit ? SEAT.exit : row <= SEAT.frontRows ? SEAT.front : SEAT.other };
  });
}

function requireHelper(who, people, f, helps) {
  const holds = people.some(x => adultNo(x) === who.passengerNo);
  if (who.type !== 'ADULT' || holds || (who.birthDate && age(who.birthDate, dayOf(f.departureAt)) < EXIT_ROW_AGE)) throw conflict('EXIT_ROW', '비상구 옆자리에는 유아를 안지 않은 15세 이상만 앉을 수 있습니다.');
  if (!helps) throw invalid('EXIT_ROW_CONSENT', '비상구 옆자리에 앉으려면 비상시에 승무원을 돕겠다고 확인해 주셔야 합니다.');
}

/** 자리를 한 줄로 늘어놓은 것. 통로는 한 자리, 줄이 바뀌면 여러 자리만큼 떨어진 것으로 본다. */
const place = seatNo => { const column = LETTERS.indexOf(seatNo.at(-1)); return rowOf(seatNo) * 10 + column + Math.floor(column / 3); };

/** 빈자리 가운데 일행이 가장 가까이 앉는 곳. 그런 곳이 여럿이면 앞쪽을 고른다. */
function together(free, people) {
  let best = null, least = Infinity;
  for (let i = 0; i + people <= free.length; i++) {
    const width = place(free[i + people - 1]) - place(free[i]);
    if (width < least) [best, least] = [free.slice(i, i + people), width];
  }
  if (!best) throw conflict('ONLY_EXIT_ROW', '비상구 옆자리만 남았습니다. 앉을 수 있는지 확인하고 좌석표에서 직접 골라 주세요.');
  return best;
}

// ---------- 탑승권 ----------

const dayOfYear = day => (Date.parse(day) - Date.parse(day.slice(0, 4) + '-01-01')) / 86400000 + 1;
const three = n => String(n).padStart(3, '0'), four = n => String(n).padStart(4, '0');

/** IATA 규격(결의 792호, BCBP)에서 한 구간짜리에 꼭 있어야 하는 60자. */
function codeOf(p, who, f) {
  const { seatNo, sequenceNo } = who.coupon.seat;
  const name = `${who.lastName}/${who.firstName}`.slice(0, 20).padEnd(20);
  return `M1${name}E${p.locator.padEnd(7)}${f.origin}${f.destination}${f.flightNo.slice(0, 2).padEnd(3)}${four(f.flightNo.slice(2))} ${three(dayOfYear(dayOf(f.departureAt)))}Y${seatNo.padStart(4, '0')}${four(sequenceNo)} 100`;
}

const FORM = /^M1(.{20})E([A-Z0-9 ]{7})([A-Z]{3})([A-Z]{3})([A-Z0-9]{2}[A-Z0-9 ])(\d{4}[\d ])(\d{3})[A-Z](\d{3}[A-Z])(\d{4}[\d ])\d[0-9A-F]{2}/;

export function passes(p, segmentNo) {
  const f = flightOf(segmentOf(p, segmentNo));
  return party(p, f.flightId).filter(who => who.coupon.seat).map(who => ({ passengerNo: who.passengerNo, seatNo: who.coupon.seat.seatNo, sequenceNo: who.coupon.seat.sequenceNo, code: codeOf(p, who, f) }));
}

// ---------- 탑승구 ----------

const infants = (p, who) => p.passengers.filter(x => adultNo(x) === who.passengerNo).length;
const seatOf = (p, who) => ({ seatNo: who.coupon.seat.seatNo, sequenceNo: who.coupon.seat.sequenceNo, name: `${who.lastName} ${who.firstName}`, infants: infants(p, who), boardedAt: who.coupon.seat.boardedAt });

export function gate(flightId) {
  const f = existing(flightId), seats = capacity(f);
  const { flightNo, origin, destination, departureAt, arrivalAt, delayMinutes, cancelled } = f;
  const ticketed = Object.values(s.pnrs).filter(p => p.status === 'TICKETED').reduce((sum, p) => sum + p.segments.filter(x => x.flightId === flightId).length * p.seats, 0);
  return { flight: { id: flightId, flightNo, origin, destination, departureAt, arrivalAt, delayMinutes, cancelled }, capacity: seats, exitRow: exitRow(seats), ticketed,
    seats: sitting(flightId).map(({ p, who }) => seatOf(p, who)).sort((a, b) => a.sequenceNo - b.sequenceNo) };
}

/** 탑승권 하나를 찍고 앉을 자리를 돌려준다. 안고 타는 유아도 함께 탄 것으로 적는다. */
export function scan(flightId, code) {
  const read = FORM.exec(code);
  if (!read) throw invalid('BAD_PASS', '탑승권으로 읽을 수 없는 코드입니다.');
  const [, , locator, origin, destination, airline, number, day, seat, sequence] = read.map(x => x.trim());
  const flightNo = airline + Number(number), f = existing(flightId);
  if (flightNo !== f.flightNo || origin !== f.origin || destination !== f.destination || Number(day) !== dayOfYear(dayOf(f.departureAt))) {
    throw conflict('WRONG_FLIGHT', `이 비행기의 탑승권이 아닙니다. ${flightNo === f.flightNo ? '다른 날의 ' : ''}${flightNo}편 탑승권입니다.`);
  }
  if (f.cancelled || now() >= leaves(f)) throw conflict('GATE_CLOSED', f.cancelled ? '결항한 편입니다.' : '이미 떠난 편입니다.');
  const p = s.pnrs[locator], people = p ? party(p, flightId) : [];
  const who = people.find(x => x.coupon.seat?.seatNo === seat.replace(/^0+/, '') && x.coupon.seat.sequenceNo === Number(sequence));
  if (!who) throw conflict('OLD_PASS', '자리를 바꿨거나 수속을 취소해 쓸 수 없는 탑승권입니다. 새 탑승권을 열어 보여 주셔야 합니다.');
  if (who.coupon.seat.boardedAt) throw conflict('ALREADY_BOARDED', `${who.coupon.seat.seatNo} 손님은 이미 탔습니다.`);
  [who, ...people.filter(x => adultNo(x) === who.passengerNo)].forEach(x => { x.coupon.status = 'LFTD'; });
  who.coupon.seat.boardedAt = now();
  return seatOf(p, who);
}

/** 떠난 편을 마무리한다. 수속만 하고 타지 않은 손님은 항공권을 다시 타기 전으로 돌려놓아 규정대로 환불받을 수 있게 한다. */
when('depart', ({ flightId }) => {
  const f = existing(flightId);
  if (f.cancelled) return;
  if (now() < leaves(f)) return scheduleAt(leaves(f), 'depart', { flightId });   // 그사이 지연을 알렸다
  for (const { who: { coupon } } of everyone(flightId)) {
    if (coupon.status === 'LFTD') coupon.status = 'FLWN';
    else if (coupon.status === 'CKIN') Object.assign(coupon, { status: 'OPEN', seat: null });
  }
});

/** 직원 화면의 수속한 손님 수. 예약으로 옮겨 적지 않은 편은 손님마다 정해 둔 시각으로 센다. */
export const checkedIn = f => s.adopted[f.flightId] ? sitting(f.flightId).length
  : sitting(f.flightId).length + guests(f).filter(g => !g.refundedAt && g.sitsAt && g.sitsAt <= now()).reduce((sum, g) => sum + g.seats, 0);
