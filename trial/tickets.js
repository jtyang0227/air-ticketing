// 결제, 발권, 무효, 환불, 재발행. 진짜 서버의 ticket과 payment 패키지다.
// 돈을 받을 때는 돈을 먼저 받고 항공권을 만들며, 돌려줄 때는 항공권을 먼저 못 쓰게 하고 돈을 돌려준다.
import { checkTotal, close, flightOf, giveBack, paying, replaceable, requireFlying, requireHeld, store, swap, take, types } from './bookings.js';
import * as extras from './extras.js';
import { isExtra, keepsValue, requote, rule, sum, withoutSeat } from './fares.js';
import { flight, leaves, near } from './flights.js';
import { conflict, invalid } from './refusal.js';
import { next, now, nowMs, s, save, schedule, scheduleAt, today, when } from './state.js';
import { dayOf } from './time.js';

export const FREE_DAYS = 7;       // 결항이나 지연을 겪은 손님이 수수료 없이 바꿀 수 있는 날의 폭
const OLD_CARD = '0001';   // 체험판을 열기 전에 산 손님의 카드
const ASK_AGAIN = 30000;   // 답이 없는 결제는 30초 뒤에 결제 회사에 다시 묻는다

// ---------- 결제 ----------

export function pay(p, { total, cardToken }, key) {
  if (!asked(p, total, key)) {
    requireHeld(p);
    requireFlying(...p.segments.map(flightOf));
    if (p.ticketingLimit < now()) throw conflict('TIME_LIMIT_PASSED', '발권 시한이 지난 예약입니다.');
    checkTotal(total, p.total);
    approve(p, 'ISSUE', total, cardToken, key);
  }
  return finish(p, key);
}

function asked(p, amount, key) {
  const before = s.payments.find(x => x.key === key);
  if (before && (before.locator !== p.locator || before.amount !== amount)) throw invalid('KEY_REUSED', '다른 결제에 쓴 키입니다.');
  return before;
}

/** 항공권이 나온 예약에 수하물과 자리를 더 판다. 고른 자리는 결제하는 동안 먼저 잡아 둔다. */
export function buyExtras(p, { items, helpsAtExit, expectedTotal, cardToken }, key) {
  if (!asked(p, expectedTotal, key)) {
    requireTicketed(p);
    const wanted = extras.price(p, items, helpsAtExit);
    checkTotal(expectedTotal, sum(wanted));
    approve(p, 'EXTRA', expectedTotal, cardToken, key, { docs: extras.hold(p, wanted) });
  }
  return finish(p, key);
}

/** 결제 회사 흉내. 카드 끝 네 자리로 상황을 고른다. company는 결제 회사의 장부에 적힌 때다. more에는 결제가 끝나면 할 일을 적어 둔다. */
function approve(p, purpose, amount, card, key, more) {
  const payment = { id: next(), locator: p.locator, type: 'APPROVE', purpose, amount, key, cardLast4: card.slice(-4), requestedAt: now(), status: 'REQUESTED', company: null, finishedAt: null, reason: null, ...more };
  s.payments.push(payment);
  p.status = 'TICKETING';
  if (card.endsWith('0002')) return refused(payment, '카드사가 승인을 거절했습니다.');
  if (!card.endsWith('0004')) payment.company = now();
  if (card.endsWith('0003') || card.endsWith('0004')) {
    payment.status = 'UNKNOWN';   // 승인됐는지 모르므로 성공도 실패도 아니다
    schedule(nowMs() + ASK_AGAIN + Math.random() * 12000, 'askAgain', { payment: payment.id });
  } else approved(payment);
}

when('askAgain', ({ payment: id }) => {
  const payment = s.payments.find(x => x.id === id);
  if (payment.company) approved(payment);
  else refused(payment, '결제되지 않았고 돈도 나가지 않았습니다. 다시 결제해 주세요.');
});

function approved(payment) {
  const p = s.pnrs[payment.locator];
  Object.assign(payment, { status: 'DONE', finishedAt: now() });
  try {
    if (payment.purpose === 'ISSUE') issue(p);
    else if (payment.purpose === 'EXTRA') finishExtras(p, payment);
    else finishReissue(p, payment);
  } catch (error) {
    if (!error.code) throw error;
    payment.undone = true;   // 결제하는 사이에 결항했다. 돈만 받고 항공권이 없는 상태로 끝나지 않게 한다
    backToBefore(p, payment);
    refund(p, 'UNDO', payment.amount);
  }
}

function refused(payment, reason) {
  Object.assign(payment, { status: 'FAILED', finishedAt: now(), reason });
  backToBefore(s.pnrs[payment.locator], payment);
}

function backToBefore(p, payment) {
  p.status = payment.purpose === 'ISSUE' ? 'HELD' : 'TICKETED';
  if (payment.change) giveBack([payment.change.to], p.seats);
  if (payment.docs) extras.abandon(p, payment.docs);
}

/** 거절당한 결제도 기록으로 남으므로, 오류를 던지기 전에 적어 둔다. */
function finish(p, key) {
  const { status, reason, undone } = s.payments.find(x => x.key === key);
  if (status === 'FAILED' || undone) save();
  if (status === 'FAILED') throw conflict('PAYMENT_FAILED', reason);
  if (undone) throw conflict('ISSUE_FAILED', '항공권을 만들지 못해 결제를 취소했습니다. 돈은 빠져나가지 않습니다.');
  return p;
}

/** 나중에 받은 결제부터 거슬러 올라가며 원래 승인 건에 돌려준다. */
function refund(p, purpose, amount) {
  for (const paid of s.payments.filter(x => x.locator === p.locator && x.type === 'APPROVE' && x.status === 'DONE').reverse()) {
    const part = Math.min(amount, paid.amount - (paid.returned ?? 0));
    if (part <= 0) continue;
    paid.returned = (paid.returned ?? 0) + part;
    amount -= part;
    s.payments.push({ id: next(), locator: p.locator, type: 'CANCEL', purpose, amount: part, cardLast4: paid.cardLast4, status: 'DONE', company: now(), finishedAt: now() });
  }
  // 체험판을 열기 전에 산 손님은 결제 기록이 따로 없어서 한 줄로 적는다.
  if (amount > 0) s.payments.push({ id: next(), locator: p.locator, type: 'CANCEL', purpose, amount, cardLast4: OLD_CARD, status: 'DONE', company: now(), finishedAt: now() });
}

/** 돈이 오간 기록을 먼저 부탁한 것부터. 되지 않은 결제는 직원에게만 보여 준다. */
export function payments(p, all = false) {
  const before = p.paidBefore ? [{ id: p.no, type: 'APPROVE', purpose: 'ISSUE', amount: p.paidBefore, status: 'DONE', cardLast4: OLD_CARD, finishedAt: p.bookedAt }] : [];
  return [...before, ...s.payments.filter(x => x.locator === p.locator && (all || x.status !== 'FAILED'))].map(({ id, type, purpose, amount, status, cardLast4, reason, requestedAt, finishedAt }) =>
    ({ orderNo: id, type, purpose, amount, status, cardLast4, ...(all ? { reason } : {}), doneAt: finishedAt ?? requestedAt }));
}

export const sell = (p, kind, amount, more) => s.entries.push({ day: today(), kind, amount, locator: p.locator, ...more });

// ---------- 항공권 ----------

const ticketNo = () => '000' + String(next()).padStart(10, '0');

function openTickets(p, segmentNos, originals = {}, issuedAt = now()) {
  for (const { passengerNo } of p.passengers) {
    const coupons = segmentNos.map((segmentNo, i) => {
      const { flightId, bookingClass } = p.segments[segmentNo - 1];
      return { couponNo: i + 1, segmentNo, flightId, bookingClass, status: 'OPEN', seat: null };
    });
    p.tickets.push({ ticketNo: ticketNo(), passengerNo, status: 'ISSUED', originalNo: originals[passengerNo] ?? null, issuedAt, fareNo: p.priced.length, coupons });
  }
  for (const no of segmentNos) {
    const { flightId } = p.segments[no - 1];
    if (!s.jobs.some(job => job.name === 'depart' && job.flightId === flightId)) scheduleAt(leaves(flight(flightId)), 'depart', { flightId });
  }
}

/** 승객마다 항공권 한 장, 구간마다 쿠폰 한 장을 만든다. */
function issue(p) {
  const flights = p.segments.map(flightOf);
  requireFlying(...flights);
  if (now() >= leaves(flights[0])) throw conflict('DEPARTED', '이미 떠난 편이라 발권할 수 없습니다.');
  openTickets(p, p.segments.map((_, i) => i + 1));
  sell(p, 'ISSUE', p.total);
  p.status = 'TICKETED';
}

/** 체험판을 열기 전에 산 손님의 항공권. 판 기록은 이미 셌으므로 다시 적지 않는다. */
export function alreadyIssued(p, issuedAt) {
  openTickets(p, [1], {}, issuedAt);
}

export const live = p => p.tickets.filter(t => t.status === 'ISSUED');

function requireTicketed(p) {
  if (p.status === 'TICKETING') throw paying();
  if (p.status !== 'TICKETED') throw conflict('NOT_TICKETED', '항공권이 나온 예약이 아닙니다.');
}

/** 아직 쓰지 않은 구간. 탑승 수속을 마친 구간이 있으면 멈추고, 하나도 남지 않았으면 할 일이 없다. */
function openSegments(p) {
  const coupons = live(p).flatMap(t => t.coupons);
  if (coupons.some(c => c.status === 'CKIN' || c.status === 'LFTD')) throw conflict('COUPON_CHECKED_IN', '탑승 수속을 마친 승객이 있습니다. 수속을 먼저 취소해야 합니다.');
  const used = new Set(coupons.filter(c => c.status !== 'OPEN').map(c => c.segmentNo));
  const open = [...new Set(coupons.map(c => c.segmentNo))].filter(no => !used.has(no)).sort();
  if (!open.length) throw conflict('COUPON_USED', '남은 구간이 없는 항공권입니다.');
  return open;
}

function mark(p, ticket, coupon) {
  for (const t of live(p)) {
    t.status = ticket;
    t.coupons.filter(c => c.status === 'OPEN').forEach(c => { c.status = coupon; });
  }
}

// ---------- 무효와 환불 ----------

/** 발권한 날에는 수수료 없이 없던 일로 할 수 있다. */
export function voidQuote(p) {
  requireTicketed(p);
  if (live(p).some(t => t.originalNo)) throw conflict('VOID_REISSUED', '재발행한 항공권은 무효로 할 수 없습니다. 환불로 정리해야 합니다.');
  if (dayOf(live(p)[0].issuedAt) !== today()) throw conflict('VOID_DAY', '무효는 발권한 날에만 할 수 있습니다. 환불로 정리해야 합니다.');
  if (openSegments(p).length !== p.segments.length) throw conflict('COUPON_USED', '이미 탑승한 구간이 있어 무효로 할 수 없습니다.');
  return p.total;
}

export function voidTickets(p) {
  if (p.cancelReason === 'VOID') return;
  const paid = voidQuote(p);
  mark(p, 'VOID', 'VOID');
  extras.giveBackAll(p, () => true);
  sell(p, 'VOID', -paid);
  close(p, 'VOID', p.segments);
  returnMoney(p, 'VOID', paid);
}

function returnMoney(p, purpose, amount) {
  p.refunded += amount;
  refund(p, purpose, amount);
}

/** 타지 않은 구간만 규정대로 계산한다. 부가서비스 값은 언제나, 결항이나 지연을 겪은 구간은 수수료까지 낸 돈을 모두 돌려준다. */
export function refundQuote(p, at = now()) {
  requireTicketed(p);
  const open = openSegments(p);
  const lines = p.items.filter(i => i.kind === 'FARE' && open.includes(i.segmentNo)).sort((a, b) => a.segmentNo - b.segmentNo || a.passengerNo - b.passengerNo).map(fare => {
    const { waived } = p.segments[fare.segmentNo - 1];
    const { allowed, fee } = waived ? { allowed: true, fee: 0 } : rule(fare.code, 'refund', leaves(flightOf(p.segments[fare.segmentNo - 1])), at);
    const beside = what => sum(p.items.filter(i => i.passengerNo === fare.passengerNo && i.segmentNo === fare.segmentNo && i.kind !== 'FARE' && what(i)));
    const tax = beside(i => !isExtra(i) && (waived || i.refundable)), extra = beside(isExtra);
    const kept = allowed ? Math.min(fee, fare.amount) : 0;
    return { passengerNo: fare.passengerNo, segmentNo: fare.segmentNo, fareBasis: fare.code, fareRefundable: allowed, fare: fare.amount, fee: kept, tax, extra,
      refund: (allowed ? fare.amount - kept : 0) + tax + extra, waived };
  });
  return { total: lines.reduce((total, l) => total + l.refund, 0), lines };
}

export function refundTickets(p, expected) {
  if (p.cancelReason === 'REFUND') return;
  const { total } = refundQuote(p);
  checkTotal(expected, total);
  const open = openSegments(p);
  mark(p, 'REFUNDED', 'RFND');
  extras.giveBackAll(p, e => open.includes(e.segmentNo));
  // 산 값에서 돌려준 돈을 뺀 나머지는 매출이 된다. 타지 않아서 떠난 날에 이미 매출로 넘긴 운임은 다시 세지 않는다.
  const items = p.items.filter(i => open.includes(i.segmentNo));
  const gone = no => { const { waived, ...x } = p.segments[no - 1]; return !waived && dayOf(leaves(flightOf(x))) < today(); };
  const early = sum(items.filter(i => gone(i.segmentNo) && !i.refundable && !keepsValue(items.find(f => f.kind === 'FARE' && f.segmentNo === i.segmentNo).code)));
  sell(p, 'REFUND', -total, { kept: Math.max(0, sum(items) - total - early) });
  close(p, 'REFUND', p.segments.filter((_, i) => open.includes(i + 1)));
  returnMoney(p, 'REFUND', total);
}

// ---------- 부가서비스 ----------

function finishExtras(p, payment) {
  extras.issue(p, payment.docs);
  sell(p, 'EXTRA', payment.amount);
  p.status = 'TICKETED';
}

/** 산 것 하나만 취소한다. 같은 번호를 다시 취소해도 돈은 한 번만 돌아간다. */
export function returnExtra(p, docNo) {
  requireTicketed(p);
  const amount = extras.giveBack(p, docNo);
  if (!amount) return;
  sell(p, 'EXTRA', -amount);
  refund(p, 'EXTRA', amount);
}

// ---------- 재발행 ----------

/** 옛 편에 미리 산 자리는 새 편에 없으므로 그 값(seatRefund)을 돌려준다. charge에서 이미 뺐다. */
function changed(p, segmentNo, items, changeFee, waived) {
  const newTotal = sum(items);
  return { charge: newTotal - p.total, changeFee, seatRefund: p.total - sum(withoutSeat(p.items, segmentNo)), newTotal, waived, items };
}
const free = (p, segmentNo) => changed(p, segmentNo, withoutSeat(p.items, segmentNo), 0, true);

export function reissueQuote(p, segmentNo, to) {
  requireTicketed(p);
  const open = openSegments(p), old = replaceable(p, segmentNo, to);
  if (!open.includes(segmentNo)) throw conflict('COUPON_USED', '이미 탑승한 구간은 바꿀 수 없습니다.');
  if (old.waived && near(flightOf(old).departureAt, flightOf(to).departureAt) <= FREE_DAYS) return free(p, segmentNo);
  const basis = p.items.find(i => i.segmentNo === segmentNo && i.kind === 'FARE').code;
  const { allowed, fee } = rule(basis, 'change', leaves(flightOf(old)));
  if (!allowed) throw conflict('REISSUE_NOT_ALLOWED', '이 운임은 지금 다른 편으로 바꿀 수 없습니다.');
  return changed(p, segmentNo, requote(withoutSeat(p.items, segmentNo), types(p), segmentNo, to, fee), fee * p.seats, false);
}

export function reissue(p, segmentNo, { flightId, bookingClass, expectedCharge, cardToken }, key) {
  const to = { flightId, bookingClass };
  if (expectedCharge > 0 && key && asked(p, expectedCharge, key)) return finish(p, key);
  const quote = reissueQuote(p, segmentNo, to);
  checkTotal(expectedCharge, quote.charge);
  if (quote.charge > 0) {
    if (!key || !cardToken) throw invalid('CARD_REQUIRED', '추가 요금을 결제할 카드가 필요합니다.');
    take([to], p.seats);   // 결제하는 동안 새 편의 좌석을 먼저 잡아 둔다
    approve(p, 'REISSUE', quote.charge, cardToken, key, { change: { segmentNo, to } });
    return finish(p, key);
  }
  swap(p.segments[segmentNo - 1], to, p.seats);
  exchange(p, segmentNo, to, quote);
  if (quote.charge < 0) refund(p, 'REISSUE', -quote.charge);
  return p;
}

function finishReissue(p, payment) {
  const { segmentNo, to } = payment.change, old = p.segments[segmentNo - 1];
  p.status = 'TICKETED';
  const quote = reissueQuote(p, segmentNo, to);
  payment.change = null;
  exchange(p, segmentNo, to, quote);
  giveBack([{ flightId: old.flightId, bookingClass: old.bookingClass }], p.seats);
}

/** 결항한 구간을 우리가 다른 편으로 옮기고, 미리 산 자리가 있었으면 돌려줄 그 값을 준다. 운임은 산 그대로다. 새 편의 좌석은 부르는 쪽이 이미 잡았다. */
export function move(p, segmentNo, to) {
  const quote = free(p, segmentNo);
  exchange(p, segmentNo, to, quote);
  if (quote.seatRefund) refund(p, 'REISSUE', quote.seatRefund);
  return quote.seatRefund;
}

/** 옛 항공권은 교환됨으로 남기고, 새 번호를 만들어 원래 번호를 적는다. 이미 탄 구간은 새 항공권에 넣지 않는다. */
function exchange(p, segmentNo, to, { items, charge }) {
  const open = openSegments(p), originals = Object.fromEntries(live(p).map(t => [t.passengerNo, t.ticketNo]));
  mark(p, 'EXCHANGED', 'EXCH');
  p.segments[segmentNo - 1] = { ...to, waived: false };
  store(p, items);
  openTickets(p, open, originals);
  extras.giveBackAll(p, e => e.kind === 'SEAT' && e.segmentNo === segmentNo);
  if (charge) sell(p, 'REISSUE', charge);
}
