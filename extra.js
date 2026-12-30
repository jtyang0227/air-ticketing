import { opened } from './checkin.js';
import { AIRPORT, api, bought, clock, dayName, fill, find, header, keys, make, press, remembered, won } from './common.js';
import { cards, cardToken } from './pay.js';
import { chooser, legend, place, rowOf, rowsIn, sitting } from './seatmap.js';

header();

const box = find('#extra');
const back = () => make('a', { href: 'trip.html' }, '내 예약으로 돌아가기');
const nothing = text => fill(box, make('h1', {}, '수하물과 자리'), make('p', { class: 'lead' }, text, ' ', back()));

async function load() {
  const last = remembered();
  if (!last) return nothing('어느 예약에 더할지 알 수 없습니다. 내 예약에서 예약을 먼저 열어 주세요.');
  const mine = `lastName=${encodeURIComponent(last.lastName)}`;
  const [pnr, guide, { products }] = await Promise.all([api('GET', `/pnrs/${encodeURIComponent(last.locator)}?${mine}`), api('GET', '/guide'), api('GET', '/fare-rules')]);
  if (pnr.status !== 'TICKETED') return nothing('항공권이 나온 예약에만 수하물과 자리를 더할 수 있습니다.');
  const segments = pnr.segments.filter(s => !s.cancelled && !opened(s));
  if (!segments.length) return nothing('출발까지 24시간이 남지 않아 더 팔지 않습니다. 자리는 탑승 수속을 할 때 무료로 고릅니다.');

  const people = sitting(pnr);
  let ready = false;   // 화면을 다 만들기 전에는 값을 셈하지 않는다
  const round = pnr.segments.length > 1;
  const leg = s => round ? `${s.segmentNo === 1 ? '가는' : '오는'} 편 ${s.flightNo}` : s.flightNo;
  const owned = (kind, s, p) => pnr.extras.filter(e => e.kind === kind && e.segmentNo === s.segmentNo && e.passengerNo === p.no);

  // ---------- 위탁 수하물 ----------

  const { stepKg, mostKg, stepPrice, cabinKg } = guide.bag;
  const bagPrice = kg => kg / stepKg * stepPrice;
  const freeKg = s => products.find(p => p.bookingClass === bought(pnr, s)).bagKg;
  const bags = segments.flatMap(s => people.map(p => {
    const had = owned('BAG', s, p).reduce((sum, e) => sum + e.kg, 0);
    const steps = Array.from({ length: (mostKg - had) / stepKg }, (_, i) => (i + 1) * stepKg);
    const select = make('select', { onchange: total, disabled: !steps.length }, make('option', { value: 0 }, steps.length ? '더하지 않음' : '더 살 수 없음'), steps.map(kg => make('option', { value: kg }, `${kg}kg 더하기, ${won(bagPrice(kg))}`)));
    return { s, p, select, says: `${leg(s)}, ${freeKg(s) + had ? `지금 ${freeKg(s) + had}kg` : '지금은 없음'}` };
  }));

  // ---------- 자리 ----------

  const { frontRows, front, exit, other } = guide.seat;
  const seatPrice = (no, atExit) => atExit ? exit : rowOf(no) <= frontRows ? front : other;
  const marks = ({ capacity, exitRow }) => [[1, frontRows, won(front)], [frontRows + 1, exitRow - 1, won(other)], [exitRow, exitRow, `비상구\n${won(exit)}`], [exitRow + 1, rowsIn(capacity), won(other)]];
  const boards = await Promise.all(segments.map(async s => {
    const before = new Map(people.flatMap(p => owned('SEAT', s, p).map(e => [p.no, e.seatNo])));
    const chosen = new Map(people.map(p => [p.no, before.get(p.no) ?? null]));
    const board = await chooser({ name: `who-${s.segmentNo}`, read: () => api('GET', `/pnrs/${pnr.locator}/segments/${s.segmentNo}/seats?${mine}`),
      people, chosen, fixed: new Set(before.keys()), marks, says: (no, atExit) => won(seatPrice(no, atExit)), changed: total });
    const panel = make('div', { class: 'seating' }, board.list, make('div', {}, board.map, legend(['free', '빈자리'], ['taken', '다른 손님'], ['mine', '고른 자리'])), make('div', {}, board.consent));
    return { ...board, s, panel, picked: p => before.has(p.no) ? null : chosen.get(p.no) };
  }));
  const tabs = boards.map(b => make('button', { type: 'button', class: 'chip', onclick: () => open(b) }, `${leg(b.s)}, ${dayName(b.s.departureAt)} ${clock(b.s.departureAt)}`));
  const open = now => boards.forEach((b, i) => {
    b.panel.hidden = b !== now;
    tabs[i].setAttribute('aria-pressed', String(b === now));
  });

  // ---------- 결제 ----------

  /** 고른 것을 승객과 구간마다 하나로 묶는다. 서버도 이 모양으로 받는다. */
  const items = () => bags.map(({ s, p, select }) => ({ passengerNo: p.no, segmentNo: s.segmentNo, bagKg: Number(select.value) || null, seatNo: boards.find(b => b.s === s).picked(p) }))
    .filter(i => i.bagKg || i.seatNo);
  const amount = i => (i.bagKg ? bagPrice(i.bagKg) : 0) + (i.seatNo ? seatPrice(i.seatNo, boards.find(b => b.s.segmentNo === i.segmentNo).exit(i.seatNo)) : 0);
  const sum = make('table');
  const none = make('p', { class: 'soft' }, '더할 수하물이나 자리를 고르면 여기에 값이 나옵니다.');
  const card = cards();
  const problem = make('p', { class: 'error', role: 'alert' });
  let key = keys();
  const button = make('button', { type: 'button', class: 'button', onclick: () => press(button, problem, async () => {
    const chosen = items(), asked = boards.filter(b => b.asks());
    const wish = { lastName: last.lastName, items: chosen, helpsAtExit: asked.length > 0 && asked.every(b => b.helps()), expectedTotal: chosen.reduce((all, i) => all + amount(i), 0), cardToken: cardToken(card) };
    try {
      await api('POST', `/pnrs/${pnr.locator}/extras`, wish, key(wish));
    } catch (error) {
      if (!error.unsure) key = keys();   // 거절은 끝난 결제라 같은 것을 다시 사도 새 키를 쓴다
      if (error.code === 'SEAT_TAKEN') await Promise.all(boards.map(b => b.look()));
      throw error;
    }
    location.href = 'trip.html#extras';
  }) });
  const pay = make('div', { style: 'margin-top: 24px' }, card, make('div', { class: 'actions' }, button, back(), problem));

  function total() {
    if (!ready) return;
    const chosen = items();
    const all = chosen.reduce((rest, i) => rest + amount(i), 0);
    const line = i => {
      const s = segments.find(x => x.segmentNo === i.segmentNo);
      const what = [i.bagKg && `추가 수하물 ${i.bagKg}kg`, i.seatNo && `${i.seatNo} 자리, ${place(i.seatNo)}`].filter(Boolean);
      return make('tr', {}, make('td', {}, people.find(p => p.no === i.passengerNo).name, round && `, ${leg(s)}`), make('td', {}, what.map(w => make('span', { class: 'line' }, w))), make('td', { class: 'right' }, won(amount(i))));
    };
    fill(sum, make('tbody', {}, chosen.map(line)), make('tfoot', {}, make('tr', {}, make('td', {}, '모두'), make('td'), make('td', { class: 'right' }, won(all)))));
    button.textContent = `${won(all)} 결제하기`;
    sum.hidden = pay.hidden = !chosen.length;
    none.hidden = chosen.length > 0;
  }

  const [first] = segments;
  fill(box, make('h1', {}, '수하물과 자리'),
    make('p', { class: 'lead' }, `예약번호 ${pnr.locator}, ${AIRPORT[first.origin]}에서 ${AIRPORT[first.destination]}로 ${dayName(first.departureAt)} ${clock(first.departureAt)}에 떠납니다. 출발 24시간 전까지 살 수 있고, 그때까지는 하나씩 취소해 낸 값을 모두 돌려받을 수 있습니다.`),
    make('section', {}, make('h2', {}, '위탁 수하물'), make('p', {}, `기내에는 누구나 ${cabinKg}kg까지 가지고 탑니다. 맡기는 짐은 ${stepKg}kg마다 ${won(stepPrice)}이고, 한 사람이 한 편에 ${mostKg}kg까지 더할 수 있습니다.`),
      people.map(p => make('div', { class: 'person bags' }, make('b', {}, p.name), bags.filter(b => b.p === p).map(b => make('label', { class: 'field' }, make('span', {}, b.says), b.select))))),
    make('section', {}, make('h2', {}, '자리'), make('p', {}, '미리 고르지 않아도 탑승 수속을 할 때 남은 자리를 무료로 고릅니다.'), boards.length > 1 && make('div', { class: 'chips' }, tabs), boards.map(b => b.panel)),
    make('section', { class: 'panel pay' }, make('h2', {}, '결제'), none, sum, pay));
  open(boards[0]);
  ready = true;
  total();
}

load().catch(error => fill(box, make('p', { class: 'error' }, error.message), back()));
