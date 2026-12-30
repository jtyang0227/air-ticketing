// 결항과 지연. 진짜 서버의 disruption 패키지다.
// 직원이 알리면 판매만 바로 닫고, 그 편의 예약은 먼저 예약한 순서로 하나씩 처리한다.
import { byTime, close, flightOf } from './bookings.js';
import { checkedIn, forget } from './boarding.js';
import { BRANDS } from './fares.js';
import { SALES_CLOSE, available, cabinOf, capacity, existing, flight, flightsOn, lands, leaves } from './flights.js';
import { conflict } from './refusal.js';
import { next, now, nowMs, s, schedule, scheduleAt, when } from './state.js';
import { maskPhone } from './staff.js';
import { move } from './tickets.js';
import { addDays, comma, dayOf, plus, words } from './time.js';

export const TOLD_DELAY = 30;     // 이만큼 늦어지면 문자로 알린다
export const WAIVED_DELAY = 60;   // 이만큼 늦어지면 수수료 없이 바꾸거나 모두 돌려받을 수 있다
const WITHIN = 24 * 60;    // 원래 시각에서 이 안에 뜨는 편으로만 옮긴다
const EACH = 60;           // 진짜 서버보다 천천히, 예약 하나에 0.06초씩 처리해 줄어드는 것이 보이게 한다

// ---------- 직원이 알리는 일 ----------

export function cancelFlight(flightId, reason) {
  const f = notDeparted(flightId);
  s.flights[flightId] = { ...s.flights[flightId], cancelled: true };
  announce(flightId, 'CANCEL', reason, f.delayMinutes);
}

/** minutes는 예정 시각보다 늦어지는 시간이다. 다시 제시간에 뜨게 됐으면 0을 준다. */
export function delayFlight(flightId, minutes, reason) {
  const f = notDeparted(flightId);
  if (f.delayMinutes === minutes) throw conflict('SAME_DELAY', '지금 알린 시각과 같습니다.');
  if (plus(f.departureAt, minutes) <= now()) throw conflict('PAST_DEPARTURE', '이미 지난 시각으로는 바꿀 수 없습니다. 지금보다 뒤에 떠나게 적어야 합니다.');
  s.flights[flightId] = { ...s.flights[flightId], delayMinutes: minutes };
  scheduleAt(plus(f.departureAt, minutes), 'depart', { flightId });
  announce(flightId, 'DELAY', reason, minutes);
}

function notDeparted(flightId) {
  const f = existing(flightId);
  if (f.cancelled) throw conflict('ALREADY_CANCELLED', '이미 결항한 편입니다. 다시 띄우려면 새 편을 만들어야 합니다.');
  if (now() >= leaves(f)) throw conflict('DEPARTED', '이미 떠난 편입니다.');
  return f;
}

function announce(flightId, kind, reason, delayMinutes) {
  s.disruptions.push({ id: next(), flightId, kind, reason, delayMinutes, announcedAt: now(), done: {} });
  schedule(nowMs() + 800, 'rebook', { flightId });
}

// ---------- 예약을 하나씩 처리하기 ----------

/** 편마다 가장 나중에 알린 것만 본다. */
const latest = flightId => s.disruptions.findLast(d => d.flightId === flightId);
const on = (p, flightId) => p.segments.findIndex(x => x.flightId === flightId) + 1;

/** 30분 넘게 늦어지면 알리고, 전에 알린 손님에게는 작은 변경도 알린다. 결제하고 있는 예약은 결제가 끝난 다음에 처리한다. */
function untouched(d) {
  const told = p => s.disruptions.some(o => o.flightId === d.flightId && o.done[p.locator]);
  const wanted = ['HELD', 'TICKETED', 'TICKETING', ...(d.kind === 'CANCEL' ? ['WAITLISTED'] : [])];
  return byTime().filter(p => wanted.includes(p.status) && on(p, d.flightId) && !d.done[p.locator] && (d.kind === 'CANCEL' || d.delayMinutes >= TOLD_DELAY || told(p)));
}

when('rebook', ({ flightId }) => {
  const d = latest(flightId), f = flight(flightId);
  if (d.kind === 'DELAY' && now() >= leaves(f)) return;
  const left = untouched(d), p = left.find(x => x.status !== 'TICKETING');
  if (p) d.done[p.locator] = d.kind === 'CANCEL' ? lost(d, p, on(p, flightId)) : late(d, p, on(p, flightId));
  if (left.length > (p ? 1 : 0)) schedule(nowMs() + (p ? EACH : 3000), 'rebook', { flightId });
});

/** 지연을 알린 편을 그 뒤에 산 손님에게도 알린다. */
export function tellLater(p) {
  for (const { flightId } of p.segments) if (latest(flightId)) schedule(nowMs() + 1000, 'rebook', { flightId });
}

function lost(d, p, segmentNo) {
  const f = flight(d.flightId), start = `${at(f.departureAt, f)}이 ${WHY[d.reason]} 때문에 결항됐습니다.`;
  if (p.status !== 'TICKETED') {
    const waiting = p.status === 'WAITLISTED';
    close(p, 'DISRUPTION', p.segments);
    return tell(d, p, segmentNo, 'CLOSED', start + (waiting ? ' 대기 신청을 닫았습니다.' : ' 결제 전인 예약은 취소했고, 나간 돈은 없습니다.'));
  }
  forget(p, d.flightId);
  const to = seatsFor(p, segmentNo)[0];
  let seatRefund = 0;   // 미리 산 자리의 값. 새 편에는 그 자리가 없어 돌려준다
  if (to) {
    s.taken[to.flightId + to.bookingClass] = (s.taken[to.flightId + to.bookingClass] ?? 0) + p.seats;
    seatRefund = move(p, segmentNo, to);
  }
  waive(p);
  if (!to) return tell(d, p, segmentNo, 'CHOICE', `${start} 하루 안에 뜨는 편에 빈자리가 없어 옮겨 드리지 못했습니다. 앞뒤 7일 안의 ${FREE}`);
  const moved = flight(to.flightId);
  return tell(d, p, segmentNo, 'MOVED', `${start} ${at(leaves(moved), moved)}으로 좌석을 옮겨 두었습니다. ${seatRefund ? `미리 사신 자리 값 ${comma(seatRefund)}원은 돌려드립니다. ` : ''}${FREE}`, moved);
}

function late(d, p, segmentNo) {
  const f = flight(d.flightId), after = p.segments[segmentNo] && flightOf(p.segments[segmentNo]);
  const missed = after && !after.cancelled && leaves(after) <= lands(f) ? after : null;
  const waived = p.status === 'TICKETED' && (f.delayMinutes >= WAIVED_DELAY || missed);
  if (waived) waive(p);
  const when = f.delayMinutes ? `이 ${WHY[d.reason]} 때문에 ${length(f.delayMinutes)} 늦은 ${words(leaves(f))}에 출발합니다.` : '이 원래 시각대로 출발합니다.';
  return tell(d, p, segmentNo, 'TOLD', at(f.departureAt, f) + when + (missed ? ` 이어지는 ${missed.flightNo}편은 타실 수 없습니다.` : '') + (waived ? ` ${FREE}` : ''));
}

/** 결항했거나 아직 떠나지 않은 구간은 모두 수수료 없이 바꾸거나 돌려받을 수 있게 한다. */
function waive(p) {
  for (const x of p.segments) if (flightOf(x).cancelled || leaves(flightOf(x)) > now()) x.waived = true;
}

/** 같은 노선에서 일행이 함께 앉을 수 있는 좌석을 이른 편부터, 같은 편에서는 원래 등급부터. 특가 등급은 뺀다. */
function seatsFor(p, segmentNo) {
  const old = p.segments[segmentNo - 1], from = flightOf(old), until = plus(from.departureAt, WITHIN);
  const flights = [0, 1].flatMap(days => flightsOn(addDays(dayOf(from.departureAt), days))).filter(f => f.origin === from.origin && f.destination === from.destination
    && !f.cancelled && f.departureAt >= plus(now(), SALES_CLOSE) && leaves(f) >= from.departureAt && leaves(f) <= until && fits(f, p, segmentNo));
  return flights.sort((a, b) => leaves(a) < leaves(b) ? -1 : 1).flatMap(f => Object.keys(f.classes).sort((a, b) => (b === old.bookingClass) - (a === old.bookingClass) || (a < b ? -1 : 1))
    .filter(c => BRANDS[c].minutes >= 60 && available(f.flightId, c) >= p.seats).map(bookingClass => ({ flightId: f.flightId, bookingClass })));
}

/** 앞 구간에서 내린 뒤에 떠나고 다음 구간이 떠나기 전에 내려야 한다. 함께 결항한 구간은 어차피 옮겨지므로 보지 않는다. */
function fits(f, p, segmentNo) {
  return p.segments.map(flightOf).every((other, i) => other.cancelled || i + 1 === segmentNo || (i + 1 < segmentNo ? leaves(f) > lands(other) : leaves(other) > lands(f)));
}

// ---------- 손님에게 보내는 문자의 글 ----------

const WHY = { WEATHER: '날씨', AIRPORT: '공항 사정', CONNECTION: '비행기 연결 문제', MAINTENANCE: '비행기 점검', AIRLINE: '항공사 사정' };
const FREE = '다른 편으로 바꾸거나 모두 환불받으셔도 수수료가 없습니다.';
const at = (time, f) => `${words(time)} ${f.flightNo}편`;
const length = minutes => minutes < 60 ? `${minutes}분` : `${Math.floor(minutes / 60)}시간${minutes % 60 ? ` ${minutes % 60}분` : ''}`;

function tell(d, p, segmentNo, outcome, body, moved) {
  const { flightNo, departureAt } = flight(d.flightId);
  p.troubles.unshift({ kind: d.kind, reason: d.reason, segmentNo, flightNo, departureAt, delayMinutes: d.delayMinutes, outcome,
    movedTo: moved?.flightNo ?? null, movedDepartureAt: moved?.departureAt ?? null, message: `[ZX항공] ${body} 예약번호 ${p.locator}`, toldAt: now() });
  return outcome;
}

// ---------- 직원이 보는 하루 ----------

export function operations(day) {
  const flights = flightsOn(day), choosing = [];
  const rows = flights.map(f => {
    const d = latest(f.flightId), done = Object.values(d?.done ?? {}), count = outcome => done.filter(x => x === outcome).length;
    const booked = byTime().filter(p => ['HELD', 'TICKETING', 'TICKETED'].includes(p.status) && on(p, f.flightId));
    for (const p of booked) {
      if (p.status === 'TICKETED' && s.disruptions.some(x => x.flightId === f.flightId && x.done[p.locator] === 'CHOICE')) {
        choosing.push({ locator: p.locator, flightNo: f.flightNo, departureAt: f.departureAt, seats: p.seats, contactPhone: maskPhone(p.contactPhone) });
      }
    }
    const { flightId, flightNo, origin, destination, departureAt, delayMinutes, cancelled } = f;
    return { flightId, flightNo, aircraft: cabinOf(f).aircraft, origin, destination, departureAt, delayMinutes, cancelled, reason: d?.reason ?? null,
      seats: capacity(f), booked: cancelled ? booked.reduce((sum, p) => sum + p.seats, 0) : capacity(f) - Object.keys(f.classes).reduce((sum, c) => sum + available(flightId, c), 0),
      checkedIn: checkedIn(f), remaining: d ? untouched(d).length : 0, moved: count('MOVED'), choice: count('CHOICE'), closed: count('CLOSED'), told: count('TOLD') };
  });
  return { flights: rows, choosing };
}
