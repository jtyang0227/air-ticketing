import { AIRPORT, ITEM, TYPE, api, clock, fees, fill, find, header, later, make, moment, remembered, ride, shortDay, sub, ticketNumber, won } from './common.js';

header();

const PURPOSE = { ISSUE: '항공권 발권', REISSUE: '항공권 변경', VOID: '무효', REFUND: '환불', UNDO: '발권하지 못해 돌려드림', EXTRA: '수하물과 자리' };
const PENDING = { REQUESTED: '처리하는 중', UNKNOWN: '확인하는 중' };
const fact = (name, ...value) => make('div', {}, make('dt', {}, name), make('dd', { class: 'num' }, value));

/** 승객 한 명의 확인증 한 장. 인쇄하면 사람마다 새 쪽에서 시작한다. */
function sheet(pnr, person, ticket, payments, brands) {
  const items = pnr.fare.filter(i => i.passengerNo === person.passengerNo);
  const flown = segmentNo => ticket.coupons.find(c => c.segmentNo === segmentNo);
  const bought = s => items.find(i => i.segmentNo === s.segmentNo && i.kind === 'FARE');
  const sums = {};
  items.forEach(i => { const name = i.kind === 'FARE' ? '운임' : ITEM[i.code] ?? i.code; sums[name] = (sums[name] ?? 0) + i.amount; });
  const segments = pnr.segments.filter(s => flown(s.segmentNo));
  const extras = pnr.extras.filter(e => e.passengerNo === person.passengerNo);
  // 안고 타는 유아는 자리가 없고 맡기는 짐도 어른과 함께 센다.
  const bagKg = s => person.type === 'HELD_INFANT' ? 0 : brands[bought(s).code[0]].bagKg + extras.filter(e => e.kind === 'BAG' && e.segmentNo === s.segmentNo).reduce((sum, e) => sum + e.kg, 0);
  return make('article', { class: 'receipt' },
    make('h1', {}, 'e-티켓 확인증'),
    make('p', { class: 'lead' }, '공부하려고 만든 연습용 확인증입니다. 이 항공권으로는 비행기를 탈 수 없습니다.'),
    make('dl', { class: 'facts' }, fact('탈 사람', `${person.lastName} ${person.firstName}`, sub(TYPE[person.type])),
      fact('항공권 번호', ticketNumber(ticket.ticketNo), ticket.originalNo && sub('처음 번호 ', ticketNumber(ticket.originalNo))), fact('예약번호', pnr.locator), fact('발권한 때', moment(ticket.issuedAt))),
    make('h2', {}, '일정'),
    make('div', { class: 'scroll' }, make('table', {},
      make('thead', {}, make('tr', {}, ['편', '출발', '도착', '운임', '위탁 수하물', '상태'].map(t => make('th', { scope: 'col' }, t)))),
      make('tbody', {}, segments.map(s => {
        const coupon = flown(s.segmentNo), fare = bought(s);
        const at = (iso, airport) => make('td', { class: 'num' }, AIRPORT[airport], sub(`${shortDay(iso)} `, make('b', {}, clock(later(iso, s.delayMinutes)))));
        return make('tr', {}, make('td', { class: 'num' }, s.flightNo), at(s.departureAt, s.origin), at(s.arrivalAt, s.destination),
          make('td', {}, brands[fare.code[0]].name, sub(fare.code)), make('td', { class: 'num' }, bagKg(s) ? `${bagKg(s)}kg` : '없음'), make('td', {}, ride(coupon, segments), coupon.seatNo && sub(`${coupon.seatNo} 자리`)));
      })))),
    extras.length > 0 && [make('h2', {}, '따로 산 수하물과 자리'), make('table', {}, make('tbody', {}, extras.map(e => make('tr', {},
      make('td', {}, e.kind === 'BAG' ? `추가 수하물 ${e.kg}kg` : `${e.seatNo} 자리`), make('td', { class: 'num' }, pnr.segments.find(s => s.segmentNo === e.segmentNo).flightNo),
      make('td', { class: 'num' }, ticketNumber(e.docNo)), make('td', { class: 'right' }, won(e.amount))))))],
    make('div', { class: 'split' },
      make('div', {}, make('h2', {}, '이 항공권의 값'),
        make('table', {}, make('tbody', {}, Object.entries(sums).map(([name, sum]) => make('tr', {}, make('td', {}, name), make('td', { class: 'right' }, won(sum))))),
          make('tfoot', {}, make('tr', {}, make('td', {}, '모두'), make('td', { class: 'right' }, won(items.reduce((sum, i) => sum + i.amount, 0))))))),
      make('div', {}, make('h2', {}, pnr.passengers.length > 1 ? '예약 전체의 결제 내역' : '결제 내역'),
        make('table', {}, make('tbody', {}, payments.map(p => make('tr', {},
          make('td', {}, PURPOSE[p.purpose], sub(`${moment(p.doneAt)}, 카드 끝 번호 ${p.cardLast4}`)),
          make('td', { class: 'right' }, `${p.type === 'CANCEL' ? '−' : ''}${won(p.amount)}`, PENDING[p.status] && sub(PENDING[p.status])))))))),
    make('h2', {}, '환불과 변경 수수료'),
    make('table', { class: 'compare small' },
      make('thead', {}, make('tr', {}, ['운임', '환불', '변경'].map(t => make('th', { scope: 'col' }, t)))),
      make('tbody', {}, [...new Set(segments.map(s => bought(s).code[0]))].map(brand => make('tr', {}, make('th', { scope: 'row' }, brands[brand].name), fees(brands[brand].refund), fees(brands[brand].change))))),
    make('p', { class: 'small soft', style: 'margin-top: 8px' }, '한 사람의 한 구간마다 받는 금액입니다. 변경할 때는 새 운임과의 차액을 함께 냅니다.'));
}

async function load() {
  const box = find('#receipt');
  const last = remembered();
  const empty = text => fill(box, make('h1', {}, 'e-티켓 확인증'), make('p', { class: 'lead' }, text, ' ', make('a', { href: 'trip.html' }, '내 예약으로 가기')));
  if (!last) return empty('어느 예약의 확인증인지 알 수 없습니다. 내 예약에서 예약을 연 다음 확인증을 눌러 주세요.');
  const name = `lastName=${encodeURIComponent(last.lastName)}`;
  const pnr = await api('GET', `/pnrs/${encodeURIComponent(last.locator)}?${name}`);
  const tickets = pnr.tickets.filter(t => t.status === 'ISSUED');
  if (!tickets.length) return empty(pnr.tickets.length ? '무효로 하거나 환불한 예약이라 쓸 수 있는 항공권이 없습니다.' : '결제가 끝나 항공권이 나온 뒤에 볼 수 있습니다.');
  const [payments, { products }] = await Promise.all([api('GET', `/pnrs/${pnr.locator}/payments?${name}`), api('GET', '/fare-rules')]);
  const brands = Object.fromEntries(products.map(p => [p.bookingClass, p]));
  document.title = `e-티켓 확인증 ${pnr.locator} - ZX항공`;   // PDF로 저장할 때 파일 이름이 된다
  fill(box, make('div', { class: 'actions no-print', style: 'margin: 0 0 32px' }, make('button', { type: 'button', class: 'button', onclick: () => print() }, '인쇄하거나 PDF로 저장하기'), make('a', { href: 'trip.html' }, '내 예약으로 돌아가기')),
    tickets.map(t => sheet(pnr, pnr.passengers.find(p => p.passengerNo === t.passengerNo), t, payments, brands)));
}

load().catch(error => fill(find('#receipt'), make('p', { class: 'error' }, error.message), make('a', { href: 'trip.html' }, '내 예약으로 가기')));
