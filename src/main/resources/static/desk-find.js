import { AIRPORT, STATUS, TICKET, TYPE, api, arrive, clock, dayAfter, dayName, fill, find, header, later, left, make, moment, press, remember, ride, speak, sub, ticketNumber, won } from './common.js';

const staff = await header();

const CLOSED = { REQUEST: '손님이 취소함', TIME_LIMIT: '시한까지 결제하지 않음', VOID: '무효로 함', REFUND: '환불함', DISRUPTION: '결항으로 닫음' };
const form = find('#search'), message = find('#message'), list = find('#found'), box = find('#booking');
let opened;   // 지금 열어 둔 예약번호

const state = b => b.status === 'CANCELLED' && b.cancelReason ? CLOSED[b.cancelReason] : STATUS[b.status];

async function search(q, date) {
  opened = null;
  fill(box);
  const { found, more } = await api('GET', `/desk/pnrs?q=${encodeURIComponent(q)}&date=${date}`);
  const many = !found.length ? '찾는 예약이 없습니다. 이름으로 찾았다면 떠나는 날이 맞는지 확인해 주세요.'
    : more ? `${found.length}건이 넘게 있어 나중에 만든 것부터 ${found.length}건만 보여 줍니다.` : `${found.length}건을 찾았습니다.`;
  speak(many);
  if (!found.length) return fill(list, make('p', { class: 'lead' }, many));
  const open = f => make('button', { type: 'button', class: 'link num', onclick: event => press(event.currentTarget, message, async () => { await show(f.locator); arrive(find('h2', box), false); }) }, f.locator);
  fill(list, found.length > 1 && [
    make('p', { class: 'lead' }, many),
    make('div', { class: 'scroll' }, make('table', { style: 'margin-top: 12px' },
      make('thead', {}, make('tr', {}, ['예약번호', '탈 사람', '일정'].map(t => make('th', {}, t)))),
      make('tbody', {}, found.map(f => make('tr', {}, make('td', {}, open(f), sub(STATUS[f.status])), make('td', {}, f.name, f.people > 1 && ` 외 ${f.people - 1}명`, sub(make('span', { class: 'whole' }, f.phone))),
        make('td', { class: 'num' }, f.legs.map(s => make('span', { class: 'line whole' }, `${moment(s.departureAt)} ${s.flightNo}${s.cancelled ? ' 결항' : ''}`))))))))]);
  if (found.length === 1) await show(found[0].locator);
}

function times(s) {
  if (s.cancelled) return [make('s', {}, clock(s.departureAt)), ' 결항'];
  return s.delayMinutes ? [make('s', {}, clock(s.departureAt)), ' ', make('b', {}, clock(later(s.departureAt, s.delayMinutes))), sub(`${left(s.delayMinutes * 60)} 늦음`)] : make('b', {}, clock(s.departureAt));
}

/** 예약 하나를 손님 이름을 묻지 않고 연다. */
async function show(locator) {
  opened = locator;
  const { pnr, history } = await api('GET', `/desk/pnrs/${locator}`);
  if (opened !== locator) return;
  const flightOf = e => pnr.segments.find(s => s.segmentNo === e.segmentNo).flightNo;
  const extras = p => pnr.extras.filter(e => e.passengerNo === p.passengerNo).map(e => `${flightOf(e)} ${e.kind === 'BAG' ? `추가 수하물 ${e.kg}kg` : `${e.seatNo} 미리 삼`}`).join(', ');
  const person = p => make('tr', {}, make('td', {}, `${p.lastName} ${p.firstName}`, sub(TYPE[p.type])), make('td', { class: 'num' }, pnr.tickets.filter(t => t.passengerNo === p.passengerNo).map(t =>
    make('span', { class: t.status === 'ISSUED' ? 'line' : 'line soft' }, ticketNumber(t.ticketNo), sub(t.status === 'ISSUED' ? t.coupons.map(c => `${c.flightNo} ${ride(c, pnr.segments)}${c.seatNo ? ` ${c.seatNo}` : ''}`).join(', ') : TICKET[t.status]))), extras(p) && sub(extras(p))));
  fill(box,
    make('h2', { style: 'margin-top: 56px' }, `예약 ${pnr.locator}, ${state(pnr)}`),
    make('p', { style: 'margin-top: 8px' }, `연락처 ${pnr.contactPhone}. `, pnr.status === 'HELD' && `${moment(pnr.ticketingLimit)}까지 결제해야 합니다. `,
      make('button', { type: 'button', class: 'link', onclick: () => { remember(pnr.locator, pnr.passengers[0].lastName); location.href = 'trip.html'; } }, '손님 화면에서 열기')),
    make('div', { class: 'split' },
      make('div', {},
        make('section', { style: 'margin-top: 32px' }, make('h3', {}, '일정'), make('table', {}, make('tbody', {}, pnr.segments.map(s => make('tr', {},
          make('td', { class: 'num' }, dayName(s.departureAt), ' ', times(s)), make('td', {}, `${AIRPORT[s.origin]}에서 ${AIRPORT[s.destination]}`),
          make('td', { class: 'num right' }, staff.on('FLIGHT') || staff.on('SALES') ? make('a', { href: `desk-flight.html?flight=${s.flightId}` }, s.flightNo) : s.flightNo, sub(`${s.bookingClass} ${s.seats}석`))))))),
        make('section', { style: 'margin-top: 32px' }, make('h3', {}, '탈 사람과 항공권'), make('table', {}, make('tbody', {}, pnr.passengers.map(person)))),
        pnr.total && make('p', { style: 'margin-top: 16px' }, `값은 모두 ${won(pnr.total)}입니다.`, pnr.refunded > 0 && ` ${won(pnr.refunded)}을 돌려주었습니다.`)),
      make('section', { style: 'margin-top: 32px' }, make('h3', {}, '있었던 일'), make('ol', { class: 'history' }, history.map((e, i) =>
        make('li', {}, make('span', { class: 'num soft small' }, i && moment(history[i - 1].at) === moment(e.at) ? '' : moment(e.at)), make('span', {}, e.text)))))));
  find('h2', box).scrollIntoView({ block: 'nearest' });
}

fill(form.elements.date, Array.from({ length: 60 }, (_, i) => dayAfter(i - 30)).map(d => make('option', { value: d, selected: d === dayAfter(0) }, dayName(d))));
form.addEventListener('submit', event => {
  event.preventDefault();
  press(find('button', form), message, () => search(form.elements.q.value.trim(), form.elements.date.value));
});

const asked = new URLSearchParams(location.search).get('q');
if (asked) {
  form.elements.q.value = asked;
  search(asked, form.elements.date.value).catch(error => { message.textContent = error.message; });
}

// ---------- 직원이 볼 일 ----------

const WORK = { TIME_LIMIT: '발권 시한', WAITLIST_CONFIRMED: '대기 확정', PAYMENT: '결제' };
async function work() {
  const items = await api('GET', '/work');
  const problem = make('p', { class: 'error', role: 'alert' });
  const line = w => {
    const done = make('button', { type: 'button', class: 'link', onclick: () => press(done, problem, async () => { await api('POST', `/work/${w.id}/close`); await work(); }) }, '처리함');
    return make('tr', {}, make('td', { class: 'whole' }, WORK[w.kind], w.locator && sub(make('a', { href: `desk-find.html?q=${w.locator}` }, w.locator))), make('td', {}, w.note, sub(moment(w.createdAt))), make('td', { class: 'right' }, done));
  };
  fill(find('#work'), items.length ? [make('table', {}, make('tbody', {}, items.map(line))), problem] : make('p', { class: 'soft' }, '기계가 끝내지 못한 일이 없습니다.'));
}
work().catch(error => fill(find('#work'), make('p', { class: 'error' }, error.message)));
