// 진짜 서버와 같은 주소로 답하는 흉내 서버. 요청 하나가 트랜잭션 하나다. 거절하면 그 요청이 바꾼 것을 모두 되돌린다.
import * as air from './air.js';
import * as boarding from './boarding.js';
import * as bookings from './bookings.js';
import * as desk from './desk.js';
import * as disruptions from './disruptions.js';
import { conditions, quote } from './fares.js';
import { flight, planes, status } from './flights.js';
import { guide } from './guide.js';
import * as news from './news.js';
import * as practice from './practice.js';
import { Refusal } from './refusal.js';
import * as sales from './sales.js';
import { seed } from './samples.js';
import * as settlement from './settlement.js';
import * as staff from './staff.js';
import { catchUp, load, rollback, s, save } from './state.js';
import * as tickets from './tickets.js';
import { WATCH } from './watch.js';

const { find, view } = bookings;
const routes = [];
/** path의 :이름은 주소에서 읽어 work에 넘긴다. */
function route(method, path, work, status = 200) {
  routes.push({ method, form: new RegExp(`^${path.replace(/:(\w+)/g, '(?<$1>[^/]+)')}$`), work, status });
}
/** 결제 결과를 아직 모르면 성공(200)이라고 하지 않고 202를 준다. */
const paid = p => p.status === 'TICKETING' ? 202 : 200;

/** 결항, 탑승 수속처럼 그 편의 예약을 모두 봐야 하는 일에 앞서, 수로만 있던 손님을 예약으로 옮긴다. */
function open(...flightIds) {
  flightIds.forEach(practice.adopt);
  catchUp(time);
}
const flightAt = (p, segmentNo) => bookings.segmentOf(p, Number(segmentNo)).flightId;

route('GET', '/flights', ({ query }) => bookings.search(query));
route('GET', '/fares/calendar', ({ query }) => bookings.calendar(query));
route('GET', '/flights/status', ({ query }) => status(query.date));
route('GET', '/planes', planes);
route('GET', '/fare-rules', conditions);
route('GET', '/guide', guide);
route('POST', '/quotes', ({ body }) => quote(body.passengers, body.segments));

route('POST', '/pnrs', ({ body, headers }) => {
  const p = sales.bookInLine(body, headers['X-Line-Token'], headers['Idempotency-Key']);
  disruptions.tellLater(p);
  return view(p);
}, 201);
const booking = (method, path, work, status) => route(method, `/pnrs/:locator${path}`, r => {
  const p = find(r.locator, r.query.lastName ?? r.body?.lastName), { segmentNo } = r;
  return work({ ...r, p, segmentNo: segmentNo && Number(segmentNo) }) ?? view(p);
}, status);
booking('GET', '', () => {});
booking('POST', '/cancel', ({ p }) => bookings.cancel(p));
booking('POST', '/segments/:segmentNo', ({ p, segmentNo, body }) => bookings.changeSegment(p, segmentNo, { flightId: body.flightId, bookingClass: body.bookingClass }));
booking('POST', '/payment', ({ p, body, headers }) => { tickets.pay(p, body, headers['Idempotency-Key']); }, paid);
booking('GET', '/payments', ({ p }) => tickets.payments(p));
booking('POST', '/extras', ({ p, body, headers }) => { tickets.buyExtras(p, body, headers['Idempotency-Key']); }, paid);
booking('POST', '/extras/:docNo/cancel', ({ p, docNo }) => tickets.returnExtra(p, docNo));
booking('GET', '/void', ({ p }) => ({ total: tickets.voidQuote(p) }));
booking('POST', '/void', ({ p }) => tickets.voidTickets(p));
booking('GET', '/refund', ({ p }) => tickets.refundQuote(p));
booking('POST', '/refund', ({ p, body }) => tickets.refundTickets(p, body.expectedRefund));
booking('GET', '/segments/:segmentNo/reissue', ({ p, segmentNo, query }) => tickets.reissueQuote(p, segmentNo, { flightId: Number(query.flightId), bookingClass: query.bookingClass }));
booking('POST', '/segments/:segmentNo/reissue', ({ p, segmentNo, body, headers }) => {
  tickets.reissue(p, segmentNo, body, headers['Idempotency-Key']);
  disruptions.tellLater(p);
}, paid);
booking('GET', '/segments/:segmentNo/seats', ({ p, segmentNo }) => { open(flightAt(p, segmentNo)); return boarding.seatMap(p, segmentNo); });
booking('GET', '/segments/:segmentNo/passes', ({ p, segmentNo }) => boarding.passes(p, segmentNo));
booking('POST', '/segments/:segmentNo/check-in', ({ p, segmentNo, body }) => {
  open(flightAt(p, segmentNo));
  boarding.checkIn(p, segmentNo, body.seats, body.helpsAtExit);
});
booking('POST', '/segments/:segmentNo/check-in/undo', ({ p, segmentNo }) => boarding.undo(p, segmentNo));

/** 손님의 이름이나 연락처를 주는 답은, 주기 전에 누가 보는지 적는다. */
const label = f => `${f.flightNo} ${f.departureAt.slice(0, 10)}`;
route('GET', '/gates/:id', ({ id }) => {
  open(Number(id));
  const view = boarding.gate(Number(id));
  staff.saw('GATE', label(view.flight), view.seats.length);
  return view;
});
route('POST', '/gates/:id/scan', ({ id, body }) => boarding.scan(Number(id), body.code));

route('GET', '/sales', sales.notClosed);
route('GET', '/sales/:id', ({ id }) => sales.board(id));
route('POST', '/sales/:id/line', ({ id }) => sales.enter(id));
route('GET', '/sales/:id/line/:token', ({ id, token }) => sales.look(id, token));

route('POST', '/practice/flights/:id/guests', ({ id, body }) => practice.buySeats(Number(id), body.seats));
route('POST', '/practice/flights/:id/check-in', ({ id }) => { open(Number(id)); practice.come(Number(id), 10, 'sit'); }, 202);
route('POST', '/practice/flights/:id/board', ({ id }) => { open(Number(id)); practice.come(Number(id), 20, 'board'); }, 202);
route('POST', '/practice/sales', ({ body }) => sales.openSale(body));
route('POST', '/practice/sales/:id/crowd', ({ id, body }) => sales.crowd(id, body.people, body.overSeconds), 202);

route('GET', '/operations/:date', ({ date }) => {
  const day = disruptions.operations(date);
  return staff.on('FLIGHT') ? day : { ...day, choosing: [] };
});
route('POST', '/operations/flights/:id/cancel', ({ id, body }) => { open(Number(id)); disruptions.cancelFlight(Number(id), body.reason); }, 202);
route('POST', '/operations/flights/:id/delay', ({ id, body }) => { open(Number(id)); disruptions.delayFlight(Number(id), body.minutes, body.reason); }, 202);
route('GET', '/settlements/:date', ({ date }) => settlement.settlement(date));
route('POST', '/settlements/:date/close', ({ date }) => settlement.closeDay(date));
route('GET', '/work', () => s.work);

route('GET', '/desk/pnrs', ({ query }) => {
  const result = desk.search(query);
  staff.saw('FIND', result.found.map(f => f.locator).join(' '), result.found.length);
  return result;
});
route('GET', '/desk/pnrs/:locator', ({ locator }) => {
  const id = locator.toUpperCase();
  open(...desk.boughtBefore(id));
  const opened = desk.open(id);
  staff.saw('OPEN', id, opened.pnr.passengers.length);
  return opened;
});
route('GET', '/desk/flights', ({ query }) => desk.candidates(query));
route('GET', '/desk/flights/:id', ({ id }) => { open(Number(id)); return desk.sheet(Number(id)); });
route('GET', '/desk/flights/:id/passengers', ({ id }) => {
  open(Number(id));
  const people = desk.boarders(Number(id));
  if (people.length) staff.saw('PASSENGERS', label(flight(Number(id))), people.length);
  return people;
});
route('POST', '/desk/flights/:id/classes', ({ id, body }) => desk.change(Number(id), body));
route('GET', '/desk/sales', desk.sales);
route('POST', '/desk/sales', ({ body }) => desk.openSale(body), 201);
route('POST', '/desk/sales/:id/close', ({ id }) => desk.closeSale(id));

route('GET', '/news', news.shown);
route('GET', '/desk/watch', () => WATCH);   // 브라우저 안에는 잴 서버가 없으므로 진짜 서버에서 남긴 기록을 준다
route('GET', '/desk/news', news.all);
route('POST', '/desk/news', ({ body }) => news.add(body), 201);
route('PUT', '/desk/news/:id', ({ id, body }) => news.change(Number(id), body));
route('POST', '/desk/news/:id/close', ({ id }) => news.close(Number(id)));

route('GET', '/practice/staff', () => ({ staff: staff.STAFF }));
route('POST', '/staff/login', ({ body }) => staff.enter(body.loginId), 204);
route('POST', '/staff/logout', staff.leave, 204);
route('GET', '/staff/me', staff.me);
route('GET', '/staff/privacy', ({ query }) => staff.privacy(query.date));

route('POST', '/work/:id/close', ({ id }) => { s.work = s.work.filter(w => w.id !== Number(id)); });

route('POST', '/agent/conversations', air.start);
route('POST', '/agent/conversations/:id/messages', ({ id, body }) => air.ask(id, body.text));
route('POST', '/agent/conversations/:id/bookings', ({ id, body }) => air.openBooking(id, body));
route('PUT', '/agent/conversations/:id/travellers', ({ id, body }) => air.setTravellers(id, body));
route('POST', '/agent/conversations/:id/confirm', ({ id, body }) => air.confirm(id, body));
route('GET', '/agent/memory', air.memory);
route('POST', '/agent/memory/gaps/:gap/answer', ({ gap, body }) => air.learn(Number(gap), body));
route('POST', '/agent/memory/gaps/:gap/reject', ({ gap }) => air.reject(Number(gap)));

let time;   // 이 요청이 온 때

/** 답은 { status, body }다. 화면이 쓰는 주소가 아니면 404로 답한다. */
export function answer(method, url, { headers = {}, body } = {}) {
  const { pathname, searchParams } = new URL(url, 'http://trial');
  const found = routes.find(r => r.method === method && r.form.test(pathname));
  if (!found) return refused(new Refusal(404, 'NOT_FOUND', '체험판에는 없는 기능입니다.'));
  time = Date.now();
  load(time);
  catchUp(time);
  seed();
  save();
  try {
    staff.guard(method, pathname);
    const names = Object.fromEntries(Object.entries(found.form.exec(pathname).groups ?? {}).map(([k, v]) => [k, decodeURIComponent(v)]));
    const result = found.work({ ...names, query: Object.fromEntries(searchParams), headers, body });
    save();
    return { status: typeof found.status === 'function' ? found.status(result) : found.status, body: result };
  } catch (error) {
    rollback();
    return refused(error);
  }
}

function refused(error) {
  if (!(error instanceof Refusal)) {
    console.error(error);
    return { status: 500, body: { code: 'TRIAL_BROKEN', detail: '체험판이 이 요청을 처리하지 못했습니다. 화면을 새로 고친 뒤 다시 해 보세요.' } };
  }
  const { status, code, detail } = error;
  return { status, body: { code, detail } };
}
