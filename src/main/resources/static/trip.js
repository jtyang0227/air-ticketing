import { boarding, coupons, opened } from './checkin.js';
import { AIRPORT, ITEM, TYPE, api, clock, dayAfter, dayName, fill, find, header, later, left, make, moment, newKey, press, remember, remembered, shortDay, sub, won } from './common.js';
import { cards, cardToken } from './pay.js';

header();

const FREE_DAYS = 7;   // 결항이나 지연을 겪은 손님이 수수료 없이 바꿀 수 있는 날의 폭
const box = find('#trip');
const message = find('#message');
let trip, owner, brands, onSale, fixed, timer;

const at = path => `/pnrs/${trip.locator}${path}`;
const mine = () => `lastName=${encodeURIComponent(owner)}`;

find('#open').addEventListener('submit', event => {
  event.preventDefault();
  const data = new FormData(event.target);
  press(find('#open button'), message, () => open(data.get('locator').trim().toUpperCase(), data.get('lastName').trim()));
});

async function open(locator, lastName) {
  const found = await api('GET', `/pnrs/${encodeURIComponent(locator)}?lastName=${encodeURIComponent(lastName)}`);
  owner = lastName;
  remember(locator, lastName);
  await show(found);
}

const STATE = {
  WAITLISTED: () => '좌석이 나기를 기다리고 있습니다. 좌석이 돌아오면 먼저 신청한 순서로 확정합니다. 출발 3시간 전까지 자리가 나지 않으면 대기가 끝납니다.',
  HELD: () => `좌석을 잡아 두었습니다. ${moment(trip.ticketingLimit)}까지 결제하면 항공권이 나옵니다.`,
  TICKETING: () => '결제 결과를 확인하고 있습니다. 답이 늦으면 1분 안에 결제 회사에 다시 물어봅니다. 다시 결제하지 말고 기다려 주세요.',
  TICKETED: () => '항공권이 나왔습니다.',
  CANCELLED: () => ({ REQUEST: '요청하신 대로 취소한 예약입니다.', TIME_LIMIT: '시한까지 결제하지 않아 취소된 예약입니다. 좌석은 다시 판매합니다.', VOID: '무효로 한 예약입니다. 낸 돈을 모두 돌려드렸습니다.', REFUND: '환불한 예약입니다.', DISRUPTION: '타실 편이 결항돼 닫은 예약입니다. 나간 돈은 없습니다.' })[trip.cancelReason],
};

async function show(pnr) {
  // 결과를 기다리던 결제가 새 항공권 없이 끝났으면 결제되지 않은 것이다.
  const notPaid = trip?.status === 'TICKETING' && pnr.status !== 'TICKETING' && trip.locator === pnr.locator && trip.tickets.length === pnr.tickets.length;
  trip = pnr;
  clearTimeout(timer);
  if (!brands) {
    const { products } = await api('GET', '/fare-rules');
    brands = Object.fromEntries(products.map(p => [p.bookingClass, p.name]));
    onSale = new Set(products.filter(p => p.payWithinMinutes < 60).map(p => p.bookingClass));
    fixed = new Set(products.filter(p => p.change.every(line => !line.allowed)).map(p => p.bookingClass));
  }
  const rest = make('span', { class: 'num' });
  fill(box,
    make('h1', { style: 'margin-top: 48px' }, heading(trip.segments)),
    make('p', { style: 'margin-top: 12px' }, '예약번호 ', make('b', { class: 'num' }, trip.locator), `. ${notPaid ? '조금 전 결제는 되지 않았고 돈도 나가지 않았습니다. ' : ''}${STATE[trip.status]()} `, rest),
    trip.troubles.length > 0 && trouble(trip.troubles[0]),
    boarding(trip, owner, show),
    make('div', { class: 'split' }, make('div', {}, schedule(), people()), make('div', {}, await money())));
  if (trip.status === 'HELD') countDown(rest);
  if (trip.status === 'TICKETING') lookAgain(2000);
}

function heading([out, back]) {
  const route = `${AIRPORT[out.origin]}에서 ${AIRPORT[out.destination]}로`;
  const day = dayName(out.departureAt);
  if (back?.destination !== out.origin) return `${route}, ${day} ${clock(out.departureAt)}`;
  return `${route} 왕복, ${dayName(back.departureAt) === day ? day : `${day}부터 ${dayName(back.departureAt)}까지`}`;
}

/** 서버가 잠깐 끊겨도 묻기를 그만두지 않는다. */
function lookAgain(wait) {
  timer = setTimeout(() => open(trip.locator, owner).catch(() => lookAgain(5000)), wait);
}

/** 시한은 서버 시각으로 정해지므로, 끝났는지는 서버에 다시 물어본다. */
function countDown(rest) {
  const seconds = (new Date(trip.ticketingLimit + '+09:00') - Date.now()) / 1000;
  rest.textContent = seconds > 0 ? `${left(seconds)} 남았습니다.` : '';
  if (seconds > 0) timer = setTimeout(() => countDown(rest), 1000);
  else lookAgain(5000);
}

/** 결항이나 지연을 알린 문자. 실제 문자는 나가지 않으므로 보냈다고 치는 글을 여기에 보여 준다. */
function trouble(t) {
  return make('p', { class: 'lead' }, t.message, sub(t.toldAt ? `${moment(t.toldAt)}에 문자로 보낸 글입니다.` : '문자로도 곧 갑니다.'));
}

// ---------- 일정 ----------

/** 산 운임의 이름. 결항으로 옮긴 손님은 앉는 등급이 달라져도 규정은 산 운임을 따른다. */
const bought = s => trip.fare.find(i => i.segmentNo === s.segmentNo && i.kind === 'FARE')?.code[0] ?? s.bookingClass;
const brandOf = s => brands[bought(s)];

function times(s) {
  if (s.cancelled) return [make('s', {}, clock(s.departureAt)), ' ', make('b', {}, '결항')];
  if (!s.delayMinutes) return [make('b', {}, clock(s.departureAt)), ' ', make('span', { class: 'whole' }, `${clock(s.arrivalAt)} 도착`)];
  return [make('s', {}, clock(s.departureAt)), ' ', make('b', {}, clock(later(s.departureAt, s.delayMinutes))), ' ', make('span', { class: 'whole' }, `${clock(later(s.arrivalAt, s.delayMinutes))} 도착`),
    sub(`${left(s.delayMinutes * 60)} 늦음`)];
}

function schedule() {
  const can = trip.status === 'HELD' || trip.status === 'TICKETED';
  return make('section', {}, make('h2', {}, '일정'), make('table', {}, make('tbody', {}, trip.segments.map(s => {
    const change = make('td', { class: 'right' });
    const picker = make('tr', { hidden: true }, make('td', { colspan: 4 }));
    if (trip.status === 'TICKETED' && fixed.has(bought(s)) && !s.waived) change.append(make('span', { class: 'soft small' }, '변경 안 됨'));
    else if (can && Object.values(coupons(trip, s)).every(c => c.status === 'OPEN')) change.append(make('button', { type: 'button', class: 'link', onclick: () => { picker.hidden = !picker.hidden; if (!picker.hidden) pick(s, picker.firstChild); } }, '다른 편으로'));
    return [make('tr', {},
      make('td', { class: 'num' }, dayName(s.departureAt), make('br'), times(s), trip.status === 'TICKETED' && !s.cancelled && !opened(s) && sub(`탑승 수속은 ${moment(s.checkInFrom)}부터`)),
      make('td', {}, `${AIRPORT[s.origin]}에서 ${AIRPORT[s.destination]}`, sub(s.flightNo)),
      make('td', {}, brandOf(s)), change), picker];
  }).flat())));
}

/** 바꿀 편을 고른다. 결제하기 전이면 다시 예약하는 것과 같고, 발권한 뒤면 규정대로 돈을 더 내거나 돌려받는다. 결항이나 지연을 겪었으면 7일 안에서는 돈이 움직이지 않는다. */
async function pick(segment, cell, date = segment.departureAt.slice(0, 10)) {
  const days = Array.from({ length: 30 }, (_, i) => dayAfter(i));
  const near = d => Math.abs(new Date(d) - new Date(segment.departureAt.slice(0, 10))) <= FREE_DAYS * 86400000;
  const free = segment.waived && near(date);
  const result = make('div');
  const problem = make('p', { class: 'error', role: 'alert' });
  const list = make('div', { class: 'choices' });
  const [from, to] = [days.find(near), days.findLast(near)];
  fill(cell,
    segment.waived && from && make('p', { style: 'margin-bottom: 12px' }, `${shortDay(from)}부터 ${shortDay(to)}까지의 편으로는 한 번 수수료 없이 바꿉니다.`),
    make('label', { class: 'field', style: 'max-width: 240px' }, make('span', {}, '날짜'),
      make('select', { onchange: event => pick(segment, cell, event.target.value) }, days.map(d => make('option', { value: d, selected: d === date }, dayName(d))))),
    list, problem, result);
  const flights = await api('GET', `/flights?origin=${segment.origin}&destination=${segment.destination}&date=${date}&seats=${segment.seats}`);
  // 특가로는 바꿀 수 없다. 돈이 움직이지 않을 때는 등급을 고를 까닭이 없으므로 편마다 하나만 보여 준다.
  const choices = flights.flatMap(f => f.classes.filter(c => !c.waitlist && !onSale.has(c.bookingClass) && !(f.flightId === segment.flightId && (free || c.bookingClass === segment.bookingClass)))
    .slice(0, free ? 1 : undefined).map(c => ({ f, c })));
  fill(list, choices.length ? choices.map(({ f, c }) => make('button', { type: 'button', class: 'button quiet', onclick: async event => {
    list.querySelectorAll('button').forEach(b => b.setAttribute('aria-pressed', String(b === event.currentTarget)));
    problem.textContent = '';
    try {
      fill(result, trip.status === 'HELD' ? moveHeld(segment, f, c) : await reissue(segment, f, c));
    } catch (error) {
      fill(result);
      problem.textContent = error.message;
    }
  } }, free ? clock(f.departureAt) : `${clock(f.departureAt)} ${brands[c.bookingClass]}`)) : make('p', { class: 'soft' }, '이날은 바꿀 수 있는 편이 없습니다.'));
}

function moveHeld(segment, f, c) {
  const problem = make('p', { class: 'error', role: 'alert' });
  const button = make('button', { type: 'button', class: 'button', onclick: () => press(button, problem, async () => show(await api('POST', at(`/segments/${segment.segmentNo}`), { lastName: owner, flightId: f.flightId, bookingClass: c.bookingClass }))) }, '이 편으로 바꾸기');
  return [make('p', { class: 'after' }, `${dayName(f.departureAt)} ${clock(f.departureAt)} ${brands[c.bookingClass]} 운임으로 다시 계산합니다. 어른 한 명의 값은 ${won(c.total)}입니다.`), make('div', { class: 'actions' }, button, problem)];
}

async function reissue(segment, f, c) {
  const to = { flightId: f.flightId, bookingClass: c.bookingClass };
  const quote = await api('GET', at(`/segments/${segment.segmentNo}/reissue?${mine()}&flightId=${to.flightId}&bookingClass=${to.bookingClass}`));
  const problem = make('p', { class: 'error', role: 'alert' });
  const card = quote.charge > 0 && cards();
  const change = headers => api('POST', at(`/segments/${segment.segmentNo}/reissue`), { lastName: owner, ...to, expectedCharge: quote.charge, cardToken: card ? cardToken(card) : null }, headers);
  const work = card ? paying(change) : async () => show(await change());
  const button = make('button', { type: 'button', class: 'button', onclick: () => press(button, problem, work) },
  quote.charge > 0 ? `${won(quote.charge)} 내고 바꾸기` : quote.charge < 0 ? `${won(-quote.charge)} 돌려받고 바꾸기` : '바꾸기');
  const why = quote.waived ? `${dayName(f.departureAt)} ${clock(f.departureAt)} ${f.flightNo}편으로 바꿉니다. 결항이나 지연 때문이라 더 내실 돈이 없습니다.`
    : `변경 수수료 ${won(quote.changeFee)}과 운임 차액 ${won(quote.charge - quote.changeFee)}을 더한 값입니다.`;
  return [make('p', { class: 'after' }, `${why} 새 항공권 번호로 다시 나옵니다.`), card, make('div', { class: 'actions' }, button, problem)];
}

// ---------- 탈 사람과 항공권 ----------

const TICKET = { ISSUED: '쓸 수 있음', EXCHANGED: '새 항공권으로 바꿈', VOID: '무효', REFUNDED: '환불함' };
const COUPON = { OPEN: '타기 전', CKIN: '탑승 수속함', LFTD: '탑승함', FLWN: '탑승함', VOID: '무효', RFND: '환불함', EXCH: '바꿈' };

const number = no => make('span', { class: 'whole' }, `${no.slice(0, 3)}-${no.slice(3)}`);

function people() {
  const ticketed = trip.tickets.length > 0;
  return make('section', {}, make('h2', {}, ticketed ? '항공권' : '탈 사람'), make('table', {},
    ticketed && make('thead', {}, make('tr', {}, ['탈 사람', '항공권 번호', '상태'].map(t => make('th', {}, t)))),
    make('tbody', {}, trip.passengers.flatMap(p => {
      const name = make('td', {}, `${p.lastName} ${p.firstName}`, sub(TYPE[p.type]));
      const tickets = trip.tickets.filter(t => t.passengerNo === p.passengerNo);
      return tickets.length ? tickets.map((t, i) => make('tr', { class: t.status === 'ISSUED' ? null : 'old' }, i ? make('td') : name,
        make('td', { class: 'num' }, number(t.ticketNo), t.originalNo && sub('처음 번호 ', number(t.originalNo))),
        make('td', {}, TICKET[t.status] ?? t.status, t.status === 'ISSUED' && sub(t.coupons.map(c => `${c.flightNo} ${COUPON[c.status] ?? c.status}${c.seatNo ? ` ${c.seatNo}` : ''}`).join(', '))))) : make('tr', {}, name);
    }))));
}

// ---------- 돈 ----------

async function money() {
  if (!trip.total) return trip.status === 'WAITLISTED' && make('section', {}, cancelButton('대기 그만두기'));
  const sums = {};
  trip.fare.forEach(i => { const code = i.kind === 'FARE' ? '운임' : ITEM[i.code] ?? i.code; sums[code] = (sums[code] ?? 0) + i.amount; });
  const paid = trip.tickets.length > 0;
  return [make('section', {}, make('h2', {}, paid ? '낸 돈' : trip.status === 'CANCELLED' ? '내지 않은 돈' : '낼 돈'),
    make('table', {}, make('tbody', {}, Object.entries(sums).map(([name, sum]) => make('tr', {}, make('td', {}, name), make('td', { class: 'right' }, won(sum))))),
      make('tfoot', {}, make('tr', {}, make('td', {}, '모두'), make('td', { class: 'right' }, won(trip.total))),
        trip.refunded > 0 && make('tr', {}, make('td', {}, '돌려받은 돈'), make('td', { class: 'right' }, won(trip.refunded)))))),
  trip.status === 'HELD' && pay(), trip.status === 'TICKETED' && await giveBack()];
}

/** 거절은 끝난 결제라서 다음에는 새 키를 쓴다. 끝났는지 모를 때는 같은 키로 다시 물어야 두 번 결제되지 않는다. */
function paying(send) {
  let key = newKey();
  return async () => {
    try {
      await show(await send({ 'Idempotency-Key': key }));
    } catch (error) {
      if (!error.unsure) key = newKey();
      throw error;
    }
  };
}

function pay() {
  const card = cards();
  const problem = make('p', { class: 'error', role: 'alert' });
  const work = paying(headers => api('POST', at('/payment'), { lastName: owner, total: trip.total, cardToken: cardToken(card) }, headers));
  const button = make('button', { type: 'button', class: 'button', onclick: () => press(button, problem, work) }, `${won(trip.total)} 결제하기`);
  return make('section', {}, make('h2', {}, '결제'), card, make('div', { class: 'actions' }, button, cancelButton('예약 취소하기'), problem));
}

function cancelButton(name) {
  const problem = make('span', { class: 'error', role: 'alert' });
  const button = make('button', { type: 'button', class: 'link', onclick: () => press(button, problem, async () => show(await api('POST', at('/cancel'), { lastName: owner }))) }, name);
  return [button, problem];
}

async function giveBack() {
  const ask = async path => { try { return await api('GET', at(`${path}?${mine()}`)); } catch (error) { return { error: error.message }; } };
  const [none, refund] = await Promise.all([ask('/void'), ask('/refund')]);
  const problem = make('p', { class: 'error', role: 'alert' });
  const row = (name, what, answer, work) => {
    const button = !answer.error && make('button', { type: 'button', class: 'button quiet', onclick: () => press(button, problem, async () => show(await work())) }, `${won(answer.total)} 돌려받기`);
    return make('tr', {}, make('td', {}, make('b', {}, name), sub(answer.error ?? what)), make('td', { class: 'right' }, button));
  };
  // 왕복은 편마다 조건이 다르다. 낸 돈에서 무엇을 빼는지 편 이름까지 적는다.
  const lines = refund.lines ?? [];
  const fee = lines.reduce((sum, l) => sum + l.fee, 0);
  const kept = [
    trip.segments.filter(s => !lines.some(l => l.segmentNo === s.segmentNo)).map(s => `이미 탄 ${s.flightNo}편의 값`),
    trip.segments.filter(s => lines.some(l => l.segmentNo === s.segmentNo && !l.fareRefundable)).map(s => `${s.flightNo}편의 운임`),
    fee ? `환불 수수료 ${won(fee)}` : [],
    [...new Set(trip.fare.filter(i => i.kind === 'FEE').map(i => ITEM[i.code]))],
  ].flat();
  const what = lines.every(l => l.waived) ? '결항이나 지연 때문이라 수수료 없이 낸 돈을 모두 돌려받습니다.'
    : lines.every(l => !l.fareRefundable) ? '운임은 돌려받지 못하고 공항시설사용료와 유류할증료만 돌려받습니다.'
    : `낸 돈에서 ${kept.join(', ')}를 뺀 금액입니다.`;
  return make('section', {}, make('h2', {}, '타지 않게 됐다면'), make('table', {}, make('tbody', {},
    row('무효로 하기', '오늘 발권한 항공권이라 오늘 안에는 낸 돈을 모두 돌려받습니다.', none, () => api('POST', at('/void'), { lastName: owner })),
    row('환불하기', what, refund, () => api('POST', at('/refund'), { lastName: owner, expectedRefund: refund.total })))), problem);
}

const last = remembered();
if (last) {
  find('[name=locator]').value = last.locator;
  find('[name=lastName]').value = last.lastName;
  open(last.locator, last.lastName).catch(error => { message.textContent = error.message; });
}
