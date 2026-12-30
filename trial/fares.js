// 값 매기기. 진짜 서버의 fare 패키지와 같은 규정과 셈이다.
import { flight } from './flights.js';
import { notFound } from './refusal.js';
import { now } from './state.js';
import { dayOf, daysBetween } from './time.js';

/** 출발까지 남은 날이 이만큼 이상일 때의 규정. -1은 출발한 뒤다. */
export const BRANDS = {
  Y: { basis: 'YFLEX', name: '일반', childPercent: 75, minutes: 1440, bagKg: 15, refund: [[7, 0], [0, 5000], [-1, 15000]], change: [[0, 0], [-1, 10000]] },
  M: { basis: 'MSAVE', name: '할인', childPercent: 75, minutes: 180, bagKg: 15, refund: [[7, 5000], [0, 15000], [-1, null]], change: [[0, 10000], [-1, null]] },
  K: { basis: 'KSALE', name: '특가', childPercent: 100, minutes: 10, bagKg: 0, refund: [[-1, null]], change: [[-1, null]] },
};
const byBasis = Object.fromEntries(Object.values(BRANDS).map(b => [b.basis, b]));

export const SURCHARGES = [
  { code: 'BP', name: '공항시설사용료', kind: 'TAX', adult: 4000, child: 2000, infant: 0, refundable: true },
  { code: 'YQ', name: '유류할증료', kind: 'TAX', adult: 7700, child: 7700, infant: 0, refundable: true },
  { code: 'OB', name: '예매수수료', kind: 'FEE', adult: 1000, child: 1000, infant: 0, refundable: false },
];
const WHO = { ADULT: 'adult', CHILD: 'child', HELD_INFANT: 'infant' };
export const seated = type => type !== 'HELD_INFANT';
/** 따로 산 위탁 수하물(XB)과 자리(ST). */
export const isExtra = i => i.code === 'XB' || i.code === 'ST';
export const sum = items => items.reduce((total, i) => total + i.amount, 0);
const KINDS = ['FARE', 'TAX', 'FEE'];
/** 예약에 적어 둘 때의 순서. 승객, 구간, 운임 다음에 세금과 수수료. */
export const inOrder = items => [...items].sort((a, b) => a.passengerNo - b.passengerNo || a.segmentNo - b.segmentNo || KINDS.indexOf(a.kind) - KINDS.indexOf(b.kind) || (a.code < b.code ? -1 : 1));
/** 어른 한 명의 총액. */
export const adultTotal = amount => amount + SURCHARGES.reduce((total, x) => total + x.adult, 0);

/** 떠난 편이면 출발한 뒤의 규정을 쓴다. */
export function rule(basis, category, departure, at = now()) {
  const days = at < departure ? daysBetween(dayOf(at), dayOf(departure)) : -1;
  const [, fee] = byBasis[basis][category].find(([from]) => days >= from);
  return { allowed: fee !== null, fee: fee ?? 0 };
}
/** 출발한 뒤에도 환불이나 변경이 되는 운임인지. 되지 않으면 타지 않은 손님의 운임은 매출이 된다. */
export const keepsValue = basis => ['refund', 'change'].some(category => byBasis[basis][category].at(-1)[1] !== null);

export function price(types, segmentNo, { flightId, bookingClass }, open = flight(flightId)?.classes[bookingClass]) {
  const brand = BRANDS[bookingClass];
  if (!open) throw notFound('CLASS_NOT_FOUND', `그 편에는 ${bookingClass} 등급이 없습니다.`);
  return types.flatMap((type, i) => {
    const amount = { ADULT: open.amount, CHILD: Math.floor(open.amount * brand.childPercent / 10000) * 100, HELD_INFANT: 0 }[type];
    const extras = SURCHARGES.map(x => ({ passengerNo: i + 1, segmentNo, code: x.code, kind: x.kind, amount: x[WHO[type]], refundable: x.refundable }));
    return [{ passengerNo: i + 1, segmentNo, code: brand.basis, kind: 'FARE', amount, refundable: false }, ...extras.filter(x => x.amount)];
  });
}

export function quote(types, seats) {
  const items = seats.flatMap((seat, i) => price(types, i + 1, seat));
  return { total: sum(items), items, ticketingMinutes: Math.min(...seats.map(seat => BRANDS[seat.bookingClass].minutes)) };
}

/** 산 자리는 그 편에만 있으므로, 편을 바꾸면 값에서 뺀다. 산 수하물은 손님을 따라간다. */
export const withoutSeat = (items, segmentNo) => items.filter(i => i.code !== 'ST' || i.segmentNo !== segmentNo);

/** 한 구간을 다른 편으로 바꿀 때의 새 값. 예매수수료와 산 수하물은 그대로 두고, 변경 수수료를 더한다. */
export function requote(old, types, segmentNo, to, changeFee) {
  const kept = old.filter(i => i.segmentNo !== segmentNo || (i.kind === 'FEE' && i.code !== 'CP'));
  const fees = types.map((type, i) => {
    const before = sum(old.filter(x => x.passengerNo === i + 1 && x.segmentNo === segmentNo && x.code === 'CP'));
    return { passengerNo: i + 1, segmentNo, code: 'CP', kind: 'FEE', amount: before + (seated(type) ? changeFee : 0), refundable: false };
  });
  return [...kept, ...price(types, segmentNo, to).filter(i => i.kind !== 'FEE'), ...fees.filter(i => i.amount)];
}

/** 화면에 보여 주는 운임 조건. */
export function conditions() {
  const lines = rules => rules.map(([from, fee], i) => ({
    when: from > 0 ? `출발 ${from}일 전까지` : from === 0 ? (i ? `출발 ${rules[i - 1][0] - 1}일 전부터 출발할 때까지` : '출발할 때까지') : i ? '출발한 뒤' : '언제나',
    allowed: fee !== null, fee: fee ?? 0,
  }));
  const products = Object.entries(BRANDS).map(([bookingClass, b]) => ({ bookingClass, name: b.name, childPercent: b.childPercent, payWithinMinutes: b.minutes, bagKg: b.bagKg, refund: lines(b.refund), change: lines(b.change) }));
  return { products, surcharges: SURCHARGES };
}

