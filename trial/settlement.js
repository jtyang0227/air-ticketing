// 하루 정산. 진짜 서버의 settlement 패키지다.
// 우리 결제 기록, 결제 회사 기록, 항공권 판매 기록을 나란히 놓고, 태운 만큼만 매출로 넘긴다.
import { BRANDS, SURCHARGES, adultTotal, keepsValue, rule, sum } from './fares.js';
import { DAYS, firstDay, firstFares, flightsOn, guests, leaves } from './flights.js';
import { conflict } from './refusal.js';
import { now, s, today } from './state.js';
import { addDays, dayOf, daysBetween } from './time.js';

const extra = Object.fromEntries(SURCHARGES.map(x => [x.code, x.adult]));
const add = (list, of) => list.reduce((total, x) => total + of(x), 0);

/** 체험판을 열기 전에 산 손님의 거래. 적어 두지 않고 항공편마다 바로 계산한다. 진짜로 오간 돈이 아니라 화면을 채우는 숫자다. */
function before() {
  const days = Array.from({ length: daysBetween(firstDay(), today()) + DAYS }, (_, i) => addDays(firstDay(), i));
  return days.flatMap(flightsOn).flatMap(f => guests(f).flatMap(g => {
    const { amount } = firstFares(f.flightId)[g.bookingClass], paid = adultTotal(amount) * g.seats;
    const sold = { day: dayOf(g.boughtAt), kind: 'ISSUE', amount: paid };
    if (!g.refundedAt) return [sold];
    const { allowed, fee } = rule(BRANDS[g.bookingClass].basis, 'refund', f.departureAt, g.refundedAt);
    const back = ((allowed ? amount - Math.min(fee, amount) : 0) + extra.BP + extra.YQ) * g.seats;
    return [sold, { day: dayOf(g.refundedAt), kind: 'REFUND', amount: -back, kept: paid - back }];
  }));
}

/** 이날 떠난 편과 환불에서 매출이 된 돈. airport는 손님에게 받아 공항에 낼 돈이라 매출에 넣지 않는다. */
function earnings(day, sales) {
  const gone = [addDays(day, -1), day].flatMap(flightsOn).filter(f => !f.cancelled && dayOf(leaves(f)) === day);
  const known = gone.filter(f => !s.adopted[f.flightId]).flatMap(f => guests(f).filter(g => !g.refundedAt).map(g => {
    const { amount } = firstFares(f.flightId)[g.bookingClass];
    if (g.sitsAt) return { kind: 'FLOWN', count: g.seats, amount: (amount + extra.YQ + extra.OB) * g.seats, airport: extra.BP * g.seats };
    return !keepsValue(BRANDS[g.bookingClass].basis) && { kind: 'NO_SHOW', count: g.seats, amount: (amount + extra.OB) * g.seats, airport: 0 };
  }));
  const ids = new Set(gone.map(f => f.flightId));
  const booked = Object.values(s.pnrs).flatMap(p => p.tickets.flatMap(t => t.coupons.filter(c => ids.has(c.flightId)).map(c => {
    const items = p.items.filter(i => i.passengerNo === t.passengerNo && i.segmentNo === c.segmentNo);
    if (c.status === 'FLWN') return { kind: 'FLOWN', count: 1, amount: sum(items.filter(i => i.code !== 'BP')), airport: sum(items.filter(i => i.code === 'BP')) };
    const unused = c.status === 'OPEN' || c.status === 'RFND' && s.entries.find(e => e.locator === p.locator && e.kind === 'REFUND').day > day;
    const mine = unused && !p.segments[c.segmentNo - 1].waived && !keepsValue(items.find(i => i.kind === 'FARE').code);
    return mine && { kind: 'NO_SHOW', count: 1, amount: sum(items.filter(i => !i.refundable)), airport: 0 };
  })));
  const kept = sales.filter(x => x.day === day && x.kind === 'REFUND').map(x => ({ kind: 'KEPT', count: 1, amount: x.kept, airport: 0 }));
  return [...known, ...booked, ...kept].filter(Boolean);
}

/** 새벽 2시 10분에 어제를 저절로 닫는다. 그 전에 직원이 닫았으면 그때가 닫은 때다. */
const closedAt = day => s.closings[day] ?? (`${addDays(day, 1)}T02:10:00` <= now() ? `${addDays(day, 1)}T02:10:00` : null);

function byKind(list, ...parts) {
  const kinds = [...new Set(list.map(x => x.kind))].sort();
  return kinds.map(kind => ({ kind, ...Object.fromEntries(parts.map(part => [part, add(list.filter(x => x.kind === kind), x => x[part] ?? 1)])) }));
}
/** 부가서비스처럼 팔기도 하고 되돌리기도 하는 것은 받은 돈과 돌려준 돈을 따로 센다. */
const soldBy = list => [true, false].flatMap(come => byKind(list.filter(x => x.amount >= 0 === come), 'count', 'amount')).sort((a, b) => a.kind < b.kind ? -1 : a.kind > b.kind ? 1 : 0);

const totals = list => {
  const [come, back] = [list.filter(x => x.amount > 0), list.filter(x => x.amount < 0)];
  return { approvals: come.length, approved: add(come, x => x.amount), cancels: back.length, cancelled: -add(back, x => x.amount) };
};

export function settlement(day) {
  const guestSales = before(), sales = [...guestSales, ...s.entries], sold = sales.filter(x => x.day === day);
  const signed = p => ({ amount: p.type === 'APPROVE' ? p.amount : -p.amount });
  const ours = s.payments.filter(p => p.status === 'DONE' && dayOf(p.finishedAt) === day), theirs = s.payments.filter(p => p.company && dayOf(p.company) === day);
  const known = guestSales.filter(x => x.day === day);
  const first = sales.reduce((least, x) => x.day < least ? x.day : least, day);
  let held = add(sales.filter(x => x.day < day), x => x.amount);
  for (let d = first; d < day; d = addDays(d, 1)) if (closedAt(d)) held -= add(earnings(d, sales), x => x.amount + x.airport);
  const earned = closedAt(day) ? earnings(day, sales) : [];
  const yesterday = addDays(today(), -1);
  return {
    date: day, paid: totals([...known, ...ours.map(signed)]), company: totals([...known, ...theirs.map(signed)]), sold: soldBy(sold),
    held: { before: held, earned: byKind(earned, 'count', 'amount', 'airport'), after: held + add(sold, x => x.amount) - add(earned, x => x.amount + x.airport) },
    differences: [...new Set([...ours, ...theirs])].map(different).filter(Boolean), closedAt: closedAt(day), openFrom: closedAt(yesterday) ? today() : yesterday,
  };
}

/** 결제 회사에는 있는데 우리는 아직 모르는 거래와, 자정 앞뒤로 나뉘어 적힌 거래. */
function different(p) {
  const line = { orderNo: p.id, locator: p.locator, company: p.company ? p.amount : 0, at: p.company ?? p.finishedAt };
  if (p.status !== 'DONE') return { reason: 'ONLY_COMPANY', ...line, ours: 0 };
  return dayOf(p.finishedAt) !== dayOf(p.company) && { reason: 'OTHER_DAY', ...line, ours: p.amount };
}

export function closeDay(day) {
  if (now() < `${addDays(day, 1)}T00:10:00`) throw conflict('DAY_NOT_OVER', '아직 끝나지 않은 날은 닫을 수 없습니다.');
  if (!closedAt(day) && !settlement(day).differences.some(d => d.reason === 'ONLY_COMPANY')) s.closings[day] = now();
  return settlement(day);
}
