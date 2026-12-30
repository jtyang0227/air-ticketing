import { boarding, coupons, opened } from './checkin.js';
import { AIRPORT, ITEM, TICKET, TYPE, api, bought, clock, dayAfter, dayName, fill, find, flightLine, header, koreaNow, later, left, make, moment, newKey, press, redraw, remember, remembered, ride, shortDay, speak, sub, ticketNumber, won } from './common.js';
import { cards, cardToken } from './pay.js';
import { place } from './seatmap.js';

header();

const FREE_DAYS = 7;   // 결항이나 지연을 겪은 손님이 수수료 없이 바꿀 수 있는 날의 폭
const TOLD_DELAY = 30;   // 이만큼 늦어지면 문자로 알린다
const box = find('#trip');
const message = find('#message');
let trip, owner, brands, bags, onSale, fixed, timer, rest, told = '';

const at = path => `/pnrs/${trip.locator}${path}`;
const mine = () => `lastName=${encodeURIComponent(owner)}`;

find('#open').addEventListener('submit', event => {
  event.preventDefault();
  const data = new FormData(event.target);
  press(find('#open button'), message, () => open(data.get('locator').trim().toUpperCase(), data.get('lastName').trim()).then(fold), title);
});

/** 예약을 연 뒤에 자판이 갈 제목. 지금 어떤 상태인지가 이어서 읽힌다. */
const title = () => find('.title', box);

/** 예약을 열었으면 번호를 적는 칸은 접어 둔다. */
const fold = () => { find('#finder').open = false; };

const read = (locator, lastName) => api('GET', `/pnrs/${encodeURIComponent(locator)}?lastName=${encodeURIComponent(lastName)}`);

async function open(locator, lastName) {
  const found = await read(locator, lastName);
  owner = lastName;
  remember(locator, lastName, found.segments[0]);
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
  // 결과를 기다리던 결제가 새 항공권도 더 산 것도 없이 끝났으면 결제되지 않은 것이다.
  const notPaid = trip?.status === 'TICKETING' && pnr.status !== 'TICKETING' && trip.locator === pnr.locator && trip.tickets.length === pnr.tickets.length && trip.total === pnr.total;
  const changed = trip && trip.status !== pnr.status;
  trip = pnr;
  clearTimeout(timer);
  if (!brands) {
    const { products } = await api('GET', '/fare-rules');
    brands = Object.fromEntries(products.map(p => [p.bookingClass, p.name]));
    bags = Object.fromEntries(products.map(p => [p.bookingClass, p.bagKg]));
    onSale = new Set(products.filter(p => p.payWithinMinutes < 60).map(p => p.bookingClass));
    fixed = new Set(products.filter(p => p.change.every(line => !line.allowed)).map(p => p.bookingClass));
  }
  const [gates, side] = await Promise.all([boarding(trip, owner, show), money()]);
  rest = make('span', { class: 'num' });
  fill(box,
    make('h2', { class: 'title', 'aria-describedby': 'state' }, heading(trip.segments)),
    make('p', { id: 'state', class: ['TICKETED', 'CANCELLED'].includes(trip.status) ? 'state' : 'state open' }, '예약번호 ', make('b', { class: 'num' }, trip.locator), `. ${notPaid ? '조금 전 결제는 되지 않았고 돈도 나가지 않았습니다. ' : ''}${STATE[trip.status]()} `, rest),
    trouble(),
    gates,
    make('div', { class: 'split' }, make('div', {}, schedule(), extras(), people()), side));
  if (changed) title().scrollIntoView({ block: 'nearest' });   // 아래에서 결제했어도 어떻게 됐는지 바로 보이게 한다
  again();
}

/** 기다릴 일이 남은 예약은 시간을 세거나 다시 물어본다. */
function again() {
  if (trip.status === 'TICKETING' || unsettled()) lookAgain(2000);
  else if (trip.status === 'HELD') countDown();
}

function heading([out, back]) {
  const route = `${AIRPORT[out.origin]}에서 ${AIRPORT[out.destination]}로`;
  const day = dayName(out.departureAt);
  if (back?.destination !== out.origin) return `${route}, ${day} ${clock(out.departureAt)}`;
  return `${route} 왕복, ${dayName(back.departureAt) === day ? day : `${day}부터 ${dayName(back.departureAt)}까지`}`;
}

/** 서버가 잠깐 끊겨도 묻기를 그만두지 않는다. */
function lookAgain(wait) {
  timer = setTimeout(async () => {
    try {
      const found = await read(trip.locator, owner);
      if (JSON.stringify(found) === JSON.stringify(trip)) return again();   // 바뀐 것이 없으면 그대로 둔다. 읽던 곳과 고르던 것이 사라지지 않는다
      const before = trip.troubles.length;
      await show(found);
      speak(found.troubles.length > before ? found.troubles[0].message : find('#state').textContent);
    } catch {
      lookAgain(5000);
    }
  }, wait);
}

/** 시한은 서버 시각으로 정해지므로, 끝났는지는 서버에 다시 물어본다. */
function countDown() {
  const seconds = (new Date(trip.ticketingLimit + '+09:00') - Date.now()) / 1000;
  rest.textContent = seconds > 0 ? `${left(seconds)} 남았습니다.` : '';
  if (seconds > 0) timer = setTimeout(countDown, 1000);
  else lookAgain(5000);
}

/** 항공사가 결항이나 지연을 알렸는데 이 예약은 아직 처리하지 않은 구간. 먼저 예약한 손님부터 하나씩 처리하므로 막 알린 편은 몇 초가 걸린다. */
function unsettled() {
  const wanted = s => s.cancelled || (s.delayMinutes >= TOLD_DELAY && trip.status !== 'WAITLISTED' && koreaNow() < later(s.departureAt, s.delayMinutes));
  const done = s => trip.troubles.some(t => t.flightNo === s.flightNo && t.departureAt === s.departureAt && (s.cancelled ? t.kind === 'CANCEL' : t.delayMinutes === s.delayMinutes));
  return trip.status !== 'CANCELLED' && trip.segments.find(s => wanted(s) && !done(s));
}

/** 결항이나 지연을 알린 문자. 실제 문자는 나가지 않으므로 보냈다고 치는 글을 여기에 보여 준다. */
function trouble() {
  const wait = unsettled(), [t] = trip.troubles;
  if (wait) return make('p', { class: 'state trouble' }, `${wait.flightNo}편이 ${wait.cancelled ? '결항했습니다' : '늦어졌습니다'}. 먼저 예약하신 분부터 차례로 처리하고 있습니다. 차례가 되면 어떻게 됐는지 여기에 바로 나옵니다.`);
  return t && make('p', { class: 'state trouble' }, t.message, sub(t.toldAt ? `${moment(t.toldAt)}에 문자로 보낸 글입니다.` : '문자로도 곧 갑니다.'));
}

// ---------- 일정 ----------

function schedule() {
  const can = trip.status === 'HELD' || trip.status === 'TICKETED';
  return make('section', {}, make('h2', {}, '일정'), trip.segments.map(s => {
    const picker = make('div', { class: 'picker', hidden: true });
    const change = trip.status === 'TICKETED' && fixed.has(bought(trip, s)) && !s.waived ? make('span', { class: 'soft small' }, '변경 안 됨')
      : can && Object.values(coupons(trip, s)).every(c => c.status === 'OPEN') && make('button', { type: 'button', class: 'link', 'aria-expanded': 'false', onclick: event => { picker.hidden = !picker.hidden; event.currentTarget.setAttribute('aria-expanded', String(!picker.hidden)); if (!picker.hidden) pick(s, picker); } }, '다른 편으로');
    return flightLine([make('b', {}, dayName(s.departureAt)), sub(brands[bought(trip, s)]), trip.status === 'TICKETED' && !s.cancelled && !opened(s) && sub(`탑승 수속은 ${moment(s.checkInFrom)}부터`)], s, change, picker);
  }));
}

/** 바꿀 편을 고른다. 결제하기 전이면 다시 예약하는 것과 같고, 발권한 뒤면 규정대로 돈을 더 내거나 돌려받는다. 결항이나 지연을 겪었으면 7일 안에서는 돈이 움직이지 않는다. */
async function pick(segment, box, date = segment.departureAt.slice(0, 10)) {
  const days = Array.from({ length: 30 }, (_, i) => dayAfter(i));
  const near = d => Math.abs(new Date(d) - new Date(segment.departureAt.slice(0, 10))) <= FREE_DAYS * 86400000;
  const free = segment.waived && near(date);
  const result = make('div');
  const problem = make('p', { class: 'error', role: 'alert' });
  const list = make('div', { class: 'chips choices' });
  const [from, to] = [days.find(near), days.findLast(near)];
  redraw(box,
    segment.waived && from && make('p', { style: 'margin-bottom: 12px' }, `${shortDay(from)}부터 ${shortDay(to)}까지의 편으로는 한 번 수수료 없이 바꿉니다.`),
    make('label', { class: 'field', style: 'max-width: 240px' }, make('span', {}, '날짜'),
      make('select', { 'data-key': 'date', onchange: event => pick(segment, box, event.target.value) }, days.map(d => make('option', { value: d, selected: d === date }, dayName(d))))),
    list, problem, result);
  const flights = await api('GET', `/flights?origin=${segment.origin}&destination=${segment.destination}&date=${date}&seats=${segment.seats}`);
  // 특가로는 바꿀 수 없다. 돈이 움직이지 않을 때는 등급을 고를 까닭이 없으므로 편마다 하나만 보여 준다.
  const choices = flights.flatMap(f => f.classes.filter(c => !c.waitlist && !onSale.has(c.bookingClass) && !(f.flightId === segment.flightId && (free || c.bookingClass === segment.bookingClass)))
    .slice(0, free ? 1 : undefined).map(c => ({ f, c })));
  fill(list, choices.length ? choices.map(({ f, c }) => make('button', { type: 'button', class: 'chip', onclick: async event => {
    list.querySelectorAll('button').forEach(b => b.setAttribute('aria-pressed', String(b === event.currentTarget)));
    problem.textContent = '';
    try {
      fill(result, trip.status === 'HELD' ? moveHeld(segment, f, c) : await reissue(segment, f, c));
      speak(find('.after', result).textContent);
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
    : `변경 수수료 ${won(quote.changeFee)}과 운임 차액 ${won(quote.charge - quote.changeFee + quote.seatRefund)}을 더한 값입니다.`;
  const seat = quote.seatRefund > 0 && ` 미리 산 자리는 새 편에서 쓸 수 없어 그 값 ${won(quote.seatRefund)}을 ${quote.waived ? '돌려드립니다' : '뺐습니다'}. 자리는 다시 고르시면 됩니다.`;
  const bag = trip.extras.some(e => e.kind === 'BAG' && e.segmentNo === segment.segmentNo) && ' 더 산 수하물은 새 편으로 옮겨 갑니다.';
  return [make('p', { class: 'after' }, why, seat, bag, ' 새 항공권 번호로 다시 나옵니다.'), card, make('div', { class: 'actions' }, button, problem)];
}

// ---------- 수하물과 자리 ----------

/** 무료로 맡기는 짐과, 따로 산 수하물과 자리. 탑승 수속이 열리기 전까지 더 사거나 하나씩 취소한다. */
function extras() {
  if (trip.status !== 'TICKETED') return;
  const free = s => bags[bought(trip, s)];
  const says = kg => kg ? `한 사람이 ${kg}kg까지 무료로 맡깁니다.` : '무료로 맡기는 짐이 없는 운임입니다.';
  const same = trip.segments.every(s => free(s) === free(trip.segments[0]));
  const problem = make('p', { class: 'error', role: 'alert' });
  const line = e => {
    const segment = trip.segments.find(s => s.segmentNo === e.segmentNo), who = trip.passengers.find(p => p.passengerNo === e.passengerNo);
    const cancel = make('button', { type: 'button', class: 'link small', onclick: () => press(cancel, problem, async () => {
      const left = await api('POST', at(`/extras/${e.docNo}/cancel`), { lastName: owner });
      told = `${e.kind === 'BAG' ? `추가 수하물 ${e.kg}kg을` : `${e.seatNo} 자리를`} 취소했습니다. ${won(e.amount)}은 결제한 카드로 돌려드립니다.`;
      await show(left);
      speak(told);
      told = '';
    }, () => find('#extras h2')) }, '취소하기');
    return make('tr', {}, make('td', {}, e.kind === 'BAG' ? `추가 수하물 ${e.kg}kg` : `${e.seatNo} 자리, ${place(e.seatNo)}`, sub(`${who.lastName} ${who.firstName}, ${segment.flightNo}`)),
      make('td', { class: 'right' }, won(e.amount), (segment.cancelled || !opened(segment)) && sub(cancel)));
  };
  return make('section', { id: 'extras' }, make('h2', {}, '수하물과 자리'),
    same ? make('p', {}, says(free(trip.segments[0]))) : trip.segments.map(s => make('p', {}, `${s.flightNo}편은 ${says(free(s))}`)),
    told && make('p', { style: 'margin-top: 12px' }, told),
    trip.extras.length > 0 && make('table', { style: 'margin-top: 12px' }, make('tbody', {}, trip.extras.map(line))),
    problem, trip.segments.some(s => !s.cancelled && !opened(s)) && make('p', { style: 'margin-top: 16px' }, make('a', { href: 'extra.html' }, '수하물 더하기, 자리 미리 고르기')));
}

// ---------- 탈 사람과 항공권 ----------

function people() {
  const ticketed = trip.tickets.length > 0;
  return make('section', {}, make('h2', {}, ticketed ? '항공권' : '탈 사람'), make('div', { class: 'scroll' }, make('table', {},
    ticketed && make('thead', {}, make('tr', {}, ['탈 사람', '항공권 번호', '상태'].map(t => make('th', {}, t)))),
    make('tbody', {}, trip.passengers.flatMap(p => {
      const name = make('td', { class: 'whole' }, `${p.lastName} ${p.firstName}`, sub(TYPE[p.type]));
      const tickets = trip.tickets.filter(t => t.passengerNo === p.passengerNo);
      return tickets.length ? tickets.map((t, i) => make('tr', { class: t.status === 'ISSUED' ? null : 'old' }, i ? make('td') : name,
        make('td', { class: 'num' }, ticketNumber(t.ticketNo), t.originalNo && sub('처음 번호 ', ticketNumber(t.originalNo))),
        make('td', {}, t.coupons.every(c => c.status === 'FLWN') ? '다 씀' : TICKET[t.status], t.status === 'ISSUED' && sub(t.coupons.map((c, i) => [i > 0 && ', ', make('span', { class: 'whole' }, `${c.flightNo} ${ride(c, trip.segments)}${c.seatNo ? ` ${c.seatNo}` : ''}`)]))))) : make('tr', {}, name);
    })))), trip.tickets.some(t => t.status === 'ISSUED') && make('p', { style: 'margin-top: 16px' }, make('a', { href: 'receipt.html' }, 'e-티켓 확인증 보기')));
}

// ---------- 돈 ----------

/** 오른쪽 판. 낸 돈이나 낼 돈과, 그 돈으로 지금 할 수 있는 일을 둔다. */
async function money() {
  if (!trip.total) return trip.status === 'WAITLISTED' && make('div', { class: 'panel' }, make('section', {}, make('h2', {}, '결제'), make('p', {}, '좌석이 확정되면 그때 값을 알려 드리고 결제합니다.'), make('div', { class: 'actions' }, cancelButton('대기 그만두기'))));
  const sums = {};
  trip.fare.forEach(i => { const code = i.kind === 'FARE' ? '운임' : ITEM[i.code] ?? i.code; sums[code] = (sums[code] ?? 0) + i.amount; });
  const paid = trip.tickets.length > 0;
  return make('div', { class: 'panel' }, make('section', {}, make('h2', {}, paid ? '낸 돈' : trip.status === 'CANCELLED' ? '내지 않은 돈' : '낼 돈'),
    make('table', {}, make('tbody', {}, Object.entries(sums).map(([name, sum]) => make('tr', {}, make('td', {}, name), make('td', { class: 'right' }, won(sum))))),
      make('tfoot', {}, make('tr', {}, make('td', {}, '모두'), make('td', { class: 'right' }, won(trip.total))),
        trip.refunded > 0 && make('tr', {}, make('td', {}, '돌려받은 돈'), make('td', { class: 'right' }, won(trip.refunded)))))),
  trip.status === 'HELD' && pay(), trip.status === 'TICKETED' && await giveBack());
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
  const way = (name, what, answer, work) => {
    const button = !answer.error && make('button', { type: 'button', class: 'button quiet', onclick: () => press(button, problem, async () => show(await work())) }, `${won(answer.total)} 돌려받기`);
    return make('div', { class: 'way-out' }, make('b', {}, name), sub(answer.error ?? what), button);
  };
  // 왕복은 편마다 조건이 다르다. 낸 돈에서 무엇을 빼는지 편 이름까지 적는다.
  const lines = refund.lines ?? [];
  const fee = lines.reduce((sum, l) => sum + l.fee, 0);
  const kept = [
    trip.segments.filter(s => !lines.some(l => l.segmentNo === s.segmentNo)).map(s => `이미 탄 ${s.flightNo}편의 값`),
    trip.segments.filter(s => lines.some(l => l.segmentNo === s.segmentNo && !l.fareRefundable)).map(s => `${s.flightNo}편의 운임`),
    fee ? `환불 수수료 ${won(fee)}` : [],
    [...new Set(trip.fare.filter(i => i.kind === 'FEE' && !i.refundable).map(i => ITEM[i.code]))],
  ].flat();
  const what = lines.every(l => l.waived) ? '결항이나 지연 때문이라 수수료 없이 낸 돈을 모두 돌려받습니다.'
    : lines.every(l => !l.fareRefundable) ? `운임은 돌려받지 못하고 공항시설사용료와 유류할증료${lines.some(l => l.extra) ? ', 더 산 수하물과 자리 값' : ''}만 돌려받습니다.`
    : `낸 돈에서 ${kept.join(', ')}를 뺀 금액입니다.`;
  return make('section', {}, make('h2', {}, '타지 않게 됐다면'),
    way('무효로 하기', '오늘 발권한 항공권이라 오늘 안에는 낸 돈을 모두 돌려받습니다.', none, () => api('POST', at('/void'), { lastName: owner })),
    way('환불하기', what, refund, () => api('POST', at('/refund'), { lastName: owner, expectedRefund: refund.total })), problem);
}

const last = remembered();
if (last) {
  find('[name=locator]').value = last.locator;
  find('[name=lastName]').value = last.lastName;
  open(last.locator, last.lastName).then(() => { fold(); if (location.hash) find(location.hash)?.scrollIntoView(); }, error => { message.textContent = error.message; });
} else {
  fill(find('#trip'), make('p', { class: 'lead', style: 'margin-top: 32px' }, '이 브라우저에서 한 예약이 아직 없습니다. 예약하면 여기에 바로 나옵니다. ', make('a', { href: 'book.html' }, '항공편 찾기')));
}
