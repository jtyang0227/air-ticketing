// 추가 수하물과 사전 좌석. 진짜 서버의 ticket 패키지에 있는 Extras다.
// 산 값은 예약에 적힌 값에 한 줄로 더한다. 그래서 무효와 환불, 매출이 운임과 같은 길로 흐른다.
import { sellSeats } from './boarding.js';
import { flightOf, requireFlying, segmentOf, store, types } from './bookings.js';
import { isExtra, seated, sum } from './fares.js';
import { CHECK_IN_OPENS, flight, leaves } from './flights.js';
import { conflict, invalid, notFound } from './refusal.js';
import { next, now } from './state.js';
import { plus } from './time.js';

export const BAG = { cabinKg: 10, stepKg: 5, mostKg: 20, stepPrice: 8000 };
const CODE = { BAG: 'XB', SEAT: 'ST' };

const issued = p => p.extras.filter(e => e.status === 'ISSUED');
const at = e => `${e.passengerNo} ${e.segmentNo}`;
/** 구간, 승객, 산 순서대로. */
export const sorted = list => [...list].sort((a, b) => a.segmentNo - b.segmentNo || a.passengerNo - b.passengerNo || (a.docNo < b.docNo ? -1 : 1));

/** 고른 것을 모두 팔 수 있는지 보고 값을 매긴다. 하나라도 안 되면 모두 팔지 않는다. */
export function price(p, wishes, helpsAtExit) {
  const seen = new Set();
  return [...new Set(wishes.map(w => w.segmentNo))].sort((a, b) => a - b).flatMap(segmentNo => {
    const f = flightOf(segmentOf(p, segmentNo)), chosen = wishes.filter(w => w.segmentNo === segmentNo), bags = [];
    requireFlying(f);
    requireEarly(f);
    for (const wish of chosen) {
      if (!types(p)[wish.passengerNo - 1] || !seated(types(p)[wish.passengerNo - 1])) throw invalid('PASSENGER_NOT_FOUND', '자리에 앉는 승객에게만 수하물과 자리를 더할 수 있습니다.');
      if (seen.has(at(wish))) throw invalid('PASSENGER_TWICE', '한 승객의 같은 구간을 두 번 적었습니다.');
      seen.add(at(wish));
      if (wish.bagKg == null && wish.seatNo == null) throw invalid('EXTRA_EMPTY', '더할 수하물이나 자리를 골라 주세요.');
      if (wish.bagKg != null) bags.push(bag(p, wish));
    }
    const seats = sellSeats(p, f, chosen.filter(w => w.seatNo != null), helpsAtExit);
    return [...bags, ...seats.map(({ passengerNo, seatNo, amount }) => ({ passengerNo, segmentNo, kind: 'SEAT', kg: null, flightId: f.flightId, seatNo, amount }))];
  });
}

function bag(p, { passengerNo, segmentNo, bagKg: kg }) {
  const bought = issued(p).filter(e => e.kind === 'BAG' && at(e) === at({ passengerNo, segmentNo })).reduce((total, e) => total + e.kg, 0);
  if (kg <= 0 || kg % BAG.stepKg || bought + kg > BAG.mostKg) {
    throw invalid('BAG_KG', `위탁 수하물은 한 분이 한 구간에 ${BAG.stepKg}kg씩 모두 ${BAG.mostKg}kg까지 더할 수 있습니다.${bought ? ` 이미 ${bought}kg을 더하셨습니다.` : ''}`);
  }
  return { passengerNo, segmentNo, kind: 'BAG', kg, flightId: null, seatNo: null, amount: kg / BAG.stepKg * BAG.stepPrice };
}

/** 탑승 수속이 열리면 자리를 그냥 고를 수 있으므로, 그 전까지만 사고 취소한다. */
function requireEarly(f) {
  if (now() >= plus(f.departureAt, -CHECK_IN_OPENS)) throw conflict('EXTRA_CLOSED', '추가 수하물과 사전 좌석은 출발 24시간 전까지만 사거나 취소할 수 있습니다.');
}

/** 결제하는 동안 문서를 만들어 잡아 둔다. 번호는 항공권과 같은 줄에서 뽑는다. */
export function hold(p, items) {
  const docs = items.map(item => ({ docNo: '000' + String(next()).padStart(10, '0'), ...item, status: 'PENDING', issuedAt: null, returnedAt: null }));
  p.extras.push(...docs);
  return docs.map(e => e.docNo);
}

const those = (p, docs) => p.extras.filter(e => docs.includes(e.docNo));

export function issue(p, docs) {
  if (those(p, docs).some(e => now() >= leaves(flightOf(p.segments[e.segmentNo - 1])))) throw conflict('DEPARTED', '이미 떠난 편이라 부가서비스를 낼 수 없습니다.');
  those(p, docs).forEach(e => Object.assign(e, { status: 'ISSUED', issuedAt: now(), soldWith: docs[0] }));
  restate(p);
}

export const abandon = (p, docs) => those(p, docs).forEach(e => { e.status = 'FAILED'; });

/** 산 것 하나만 취소하고 돌려줄 값을 준다. 이미 돌려준 것이면 0이다. */
export function giveBack(p, docNo) {
  const one = p.extras.find(e => e.docNo === docNo);
  if (one?.status === 'RETURNED') return 0;
  if (one?.status !== 'ISSUED') throw notFound('EXTRA_NOT_FOUND', '그 번호의 부가서비스가 이 예약에 없습니다.');
  const f = flightOf(p.segments[one.segmentNo - 1]);
  if (!f.cancelled) requireEarly(f);
  giveBackAll(p, e => e === one);
  restate(p);
  return one.amount;
}

/** 항공권을 되돌리거나 편을 바꾸면 함께 되돌린다. 값은 부르는 쪽이 항공권 값과 함께 돌려준다. */
export const giveBackAll = (p, which) => issued(p).filter(which).forEach(e => Object.assign(e, { status: 'RETURNED', returnedAt: now() }));

/** 부가서비스 줄을 지금 가지고 있는 것으로 다시 쓴다. 한 승객이 한 구간에 여러 번 산 것은 한 줄로 더한다. */
function restate(p) {
  const lines = Object.values(Object.groupBy(issued(p), e => `${at(e)} ${e.kind}`)).map(list => ({ passengerNo: list[0].passengerNo, segmentNo: list[0].segmentNo, code: CODE[list[0].kind], kind: 'FEE', amount: sum(list), refundable: true }));
  store(p, [...p.items.filter(i => !isExtra(i)), ...lines]);
}

/** 화면에 주는 모습. */
export const shown = p => sorted(issued(p)).map(({ docNo, passengerNo, segmentNo, kind, kg, seatNo, amount }) => ({ docNo, passengerNo, segmentNo, kind, kg, seatNo, amount }));

/** 직원이 보는 이력의 글. */
export function named(p, e) {
  const { lastName, firstName } = p.passengers[e.passengerNo - 1];
  return `${lastName} ${firstName} ${e.kg ? `${e.segmentNo}번째 구간 수하물 ${e.kg}kg` : `${flight(e.flightId).flightNo}편 자리 ${e.seatNo}`}`;
}
