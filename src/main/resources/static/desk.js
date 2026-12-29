import { AIRPORT, api, clock, dayAfter, dayName, fill, find, header, later, left, make, moment, press, shortDay, sub, won } from './common.js';

header();

// ---------- 하루 정산 ----------

const REASON = {
  ONLY_COMPANY: ['결제 회사에만 있음', '손님 돈이 나갔는데 항공권이 없을 수 있어 가장 먼저 봅니다.'],
  ONLY_OURS: ['우리 기록에만 있음', '돈을 받지 못했을 수 있습니다.'],
  AMOUNT: ['금액이 다름', '두 기록의 금액이 다릅니다.'],
  OTHER_DAY: ['다른 날에 적힘', '자정 앞뒤로 나뉘어 적힌 거래입니다. 다음 날 정산에서 맞습니다.'],
  SALES: ['판 금액과 받은 금액이 다름', '항공권 판매 기록과 결제 기록이 다릅니다.', '판 금액', '받은 금액'],
  UNUSED: ['맡아 둔 돈이 남은 항공권과 다름', '매출을 빠뜨렸거나 잘못 넘겼을 수 있습니다.', '맡아 둔 돈', '쓰지 않은 항공권'],
};
const SOLD = { ISSUE: '발권', VOID: '무효', REFUND: '환불', REISSUE: '재발행' };
const EARNED = {
  FLOWN: ['태워서 매출이 된 돈', '명'],
  NO_SHOW: ['타지 않아 매출이 된 돈', '명, 돌려주지 않는 운임'],
  KEPT: ['환불하고 남아 매출이 된 돈', '건, 수수료와 돌려주지 않는 운임'],
};
const minus = amount => amount < 0 ? `−${won(-amount)}` : won(amount || 0);   // -0을 0으로
const total = (list, of = x => x.amount) => list.reduce((sum, x) => sum + of(x), 0);

async function settle(date) {
  const box = find('#settlement');
  let s;
  try {
    s = await api('GET', `/settlements/${date}`);
  } catch (error) {
    fill(box, make('p', { class: 'error' }, error.message));
    return;
  }
  if (date !== find('#date').value) return;   // 기다리는 사이에 다른 날을 골랐다
  const net = t => t.approved - t.cancelled;
  const none = !s.paid.approvals && !s.company.approvals && !s.sold.length;
  const row = (name, ...cells) => make('tr', {}, make('td', {}, name), cells.map(c => make('td', { class: 'right' }, c)));
  const count = (n, amount) => [minus(amount), sub(`${n.toLocaleString('ko-KR')}건`)];
  const open = !s.closedAt && !blocking(s) && s.openFrom && s.openFrom <= s.date && s.date < dayAfter(0);
  fill(box,
    make('p', { class: 'lead' }, verdict(s, none, open)),
    open && closing(s),
    !none && make('div', { class: 'scroll' }, make('table', { style: 'margin-top: 24px' },
      make('thead', {}, make('tr', {}, make('th', {}, ''), ['우리 결제 기록', '결제 회사 기록', '항공권 판매 기록'].map(t => make('th', { class: 'right' }, t)))),
      make('tbody', {},
        row('받은 돈', count(s.paid.approvals, s.paid.approved), count(s.company.approvals, s.company.approved), parts(s, true)),
        row('돌려준 돈', count(s.paid.cancels, -s.paid.cancelled), count(s.company.cancels, -s.company.cancelled), parts(s, false))),
      make('tfoot', {}, row('남은 돈', minus(net(s.paid)), minus(net(s.company)), minus(total(s.sold)))))),
    s.differences.length > 0 && make('div', { class: 'scroll' }, make('table', { style: 'margin-top: 32px' },
      make('thead', {}, make('tr', {}, ['까닭', '예약', '우리 금액', '결제 회사 금액', '때'].map((t, i) => make('th', { class: i === 2 || i === 3 ? 'right' : null }, t)))),
      make('tbody', {}, s.differences.map(different)))),
    held(s));
}

/** 거래 하나가 아니라 예약 전체의 합계를 견준 줄에는 무엇의 금액인지 적고, 때는 비워 둔다. */
function different(d) {
  const [name, note, ours, theirs] = REASON[d.reason];
  const amount = (value, of) => make('td', { class: 'right' }, minus(value), of && sub(of));
  return make('tr', {}, make('td', {}, name, sub(note)), make('td', { class: 'num' }, d.locator ?? '없음', d.orderNo && sub(`주문 ${d.orderNo}`)),
    amount(d.ours, ours), amount(d.company, theirs), make('td', { class: 'num' }, ours ? '' : moment(d.at)));
}

/** 자정 앞뒤로 나뉜 거래는 다음 날 맞으므로 이날을 닫는 데 걸리지 않는다. */
const blocking = s => s.differences.filter(d => d.reason !== 'OTHER_DAY').length;

function verdict(s, none, open) {
  if (s.closedAt) return `${moment(s.closedAt)}에 닫은 날입니다.`;
  if (blocking(s)) return `맞지 않는 거래가 ${blocking(s)}건 있습니다. 모두 풀기 전에는 이날을 닫지 않습니다.`;
  const same = none ? '이날은 사고판 항공권이 없습니다.' : s.differences.length ? '자정 앞뒤로 나뉘어 적힌 거래 말고는 모두 맞습니다.' : '세 기록의 금액이 모두 같습니다.';
  return same + (s.date === dayAfter(0) ? ' 오늘은 자정이 지난 뒤에 닫습니다.' : open ? ' 이날을 닫아도 됩니다.' : '');
}

/** 닫지 않은 날부터 차례로 닫는다. 앞선 날에 걸린 일이 있으면 그날로 데려간다. */
function closing(s) {
  const problem = make('span', { class: 'error', role: 'alert' });
  const button = make('button', { type: 'button', class: 'button quiet', onclick: () => press(button, problem, async () => {
    const after = await api('POST', `/settlements/${s.date}/close`);
    await work();
    if (after.closedAt || blocking(after)) return settle(s.date);
    if (after.openFrom === s.date) throw Object.assign(new Error('떠난 편의 탑승을 아직 마무리하지 못했습니다. 잠시 뒤에 다시 눌러 주세요.'), { code: 'BOARDING' });
    fill(problem, `${shortDay(after.openFrom)}에 풀지 못한 일이 있어 그날부터는 닫지 못했습니다. `,
      make('button', { type: 'button', class: 'link', onclick: () => { date.value = after.openFrom; settle(date.value); } }, '그날 보기'));
  }) }, '이날까지 닫기');
  return make('div', { class: 'actions' }, button, problem);
}

/** 판 돈은 손님을 태울 때까지 맡아 둔 돈이다. 이날 얼마가 매출로 넘어가고 얼마가 남았는지 보여 준다. */
function held({ closedAt, held: { before, earned, after }, sold }) {
  if (!before && !after && !earned.length) return;
  const counted = closedAt || earned.length;   // 맞지 않아 닫지 못한 날에도 어디까지 셌는지는 보여 준다
  const row = (name, note, amount) => make('tr', {}, make('td', {}, name, note && sub(note)), make('td', { class: 'right' }, minus(amount)));
  return [make('h3', { style: 'margin-top: 40px' }, counted ? `이날 매출 ${won(total(earned))}` : '맡아 둔 돈'),
    make('p', { class: 'soft' }, `항공권을 판 돈은 손님을 태울 때까지 맡아 둔 돈입니다. ${counted ? '비행기가 떠난 날을 닫을 때 매출로 넘깁니다.' : '이날 매출은 이날을 닫을 때 정해집니다.'}`),
    make('table', { class: 'held' },
      make('tbody', {}, row('전날까지 맡아 둔 돈', '', before), row('이날 판 돈', '돌려준 돈을 뺀 금액', total(sold)),
        earned.map(e => row(EARNED[e.kind][0], `${e.count.toLocaleString('ko-KR')}${EARNED[e.kind][1]}`, -e.amount)),
        total(earned, e => e.airport) > 0 && row('공항에 낼 돈', '손님에게 대신 받은 공항시설사용료', -total(earned, e => e.airport))),
      make('tfoot', {}, row('이날까지 맡아 둔 돈', '', after)))];
}

/** 판매 기록은 발권, 무효, 환불, 재발행으로 나뉜다. 재발행은 더 받을 때도 돌려줄 때도 있다. */
function parts(s, income) {
  const of = s.sold.filter(x => x.amount >= 0 === income);
  return [minus(total(of)), sub(of.map(x => `${SOLD[x.kind] ?? x.kind} ${x.count.toLocaleString('ko-KR')}건`).join(', ') || '0건')];
}

const date = find('#date');
fill(date, Array.from({ length: 60 }, (_, i) => dayAfter(-i)).map(d => make('option', { value: d }, dayName(d))));
date.addEventListener('change', () => settle(date.value));
settle(date.value);

// ---------- 운항 ----------

const WHY = { WEATHER: '날씨', AIRPORT: '공항 사정', CONNECTION: '비행기 연결 문제', MAINTENANCE: '비행기 점검', AIRLINE: '항공사 사정' };
const flying = find('#flying');
let again;   // 처리하는 동안 1초마다 다시 읽는다

const stillFlying = flights => flights.filter(f => !f.cancelled && new Date(later(f.departureAt, f.delayMinutes) + '+09:00') > Date.now());

async function operate() {
  clearTimeout(again);
  const asked = flying.value;
  let day;
  try {
    day = await api('GET', `/operations/${asked}`);
  } catch (error) {
    if (!find('#flights form')) fill(find('#flights'), make('p', { class: 'error' }, error.message));
    again = setTimeout(operate, 5000);
    return;
  }
  if (asked !== flying.value) return;
  const { flights, choosing } = day;
  if (flights.some(f => f.remaining)) again = setTimeout(operate, 1000);
  if (find('#flights form')) return;   // 직원이 적고 있는 칸을 지우지 않는다
  const open = stillFlying(flights);
  fill(find('#flights'), flights.length ? make('div', { class: 'scroll' }, make('table', { class: 'flying' },
    make('thead', {}, make('tr', {}, make('th', {}, '편'), make('th', { class: 'right' }, '잡힌 좌석'), make('th', {}, '상태'), make('th', {}, ''))),
    make('tbody', {}, flights.map(f => row(f, open))))) : make('p', { class: 'soft' }, '이날은 뜨는 편이 없습니다.'),
  open.length > 0 && guests(open));
  fill(find('#choosing'), choosing.length > 0 && [make('h3', { style: 'margin-top: 32px' }, '옮길 자리가 없어 손님이 고르는 예약'),
    make('table', { style: 'margin-top: 8px' }, make('tbody', {}, choosing.map(c => make('tr', {}, make('td', { class: 'num' }, c.locator),
      make('td', { class: 'num' }, `${clock(c.departureAt)} ${c.flightNo}`), make('td', { class: 'num' }, `${c.seats}명`), make('td', { class: 'num right' }, c.contactPhone)))))]);
}

function row(f, open) {
  const act = (name, cancel) => make('button', { type: 'button', class: 'link', onclick: event => ask(event.target.closest('tr'), f, open, cancel) }, name);
  return make('tr', {},
    make('td', { class: 'num' }, make('b', {}, clock(f.departureAt)), ' ', make('a', { href: `/gate.html?flight=${f.flightId}`, title: '탑승구 보기' }, f.flightNo), sub(`${AIRPORT[f.origin]}에서 ${AIRPORT[f.destination]}`)),
    make('td', { class: 'right' }, `${f.booked}석`, f.checkedIn > 0 && sub(`${f.checkedIn}명 수속`)), make('td', {}, state(f)),
    make('td', { class: 'right acts' }, open.includes(f) && [act('지연', false), act('결항', true)]));
}

function state(f) {
  const working = f.remaining > 0 && `처리하는 중, 예약 ${f.remaining}건 남음`;
  if (f.cancelled) {
    const done = [[f.moved, '다른 편으로 옮김'], [f.choice, '손님이 고름'], [f.closed, '결제 전이라 닫음']].filter(([n]) => n).map(([n, what]) => `${what} ${n}건`);
    return [make('b', {}, '결항'), ` ${WHY[f.reason]}`, sub(working || done.join(', ') || '탈 손님이 없었습니다.')];
  }
  if (f.delayMinutes) return [make('b', {}, clock(later(f.departureAt, f.delayMinutes))), ` 출발, ${left(f.delayMinutes * 60)} 늦음`, sub(WHY[f.reason], working ? `. ${working}` : f.told ? `. 예약 ${f.told}건에 알림` : '')];
  return make('span', { class: 'soft' }, '제시간');
}

/** 결항은 되돌릴 수 없으므로 무엇이 일어나는지 먼저 적고, 까닭을 고른 다음에 누르게 한다. */
function ask(line, f, open, cancel) {
  find('#flights tr.under')?.remove();
  const problem = make('p', { class: 'error', role: 'alert' });
  const button = make('button', { class: 'button' }, cancel ? '결항 알리기' : '지연 알리기');
  const reason = make('select', { name: 'reason' }, Object.entries(WHY).map(([key, name]) => make('option', { value: key }, name)));
  const minutes = !cancel && make('input', { name: 'minutes', type: 'number', min: 0, max: 1439, step: 5, value: f.delayMinutes || 60, required: true });
  const all = cancel && open.length > 1 && make('input', { name: 'all', type: 'checkbox' });
  const under = make('tr', { class: 'under' }, make('td', { colspan: 4 }, make('form', { onsubmit: event => {
    event.preventDefault();
    press(button, problem, async () => {
      // 도중에 멈춘 뒤 다시 눌러도 남은 편부터 이어지게, 누를 때마다 아직 뜨는 편을 다시 읽는다.
      for (const one of all?.checked ? stillFlying((await api('GET', `/operations/${flying.value}`)).flights) : [f]) {
        await api('POST', `/operations/flights/${one.flightId}/${cancel ? 'cancel' : 'delay'}`, cancel ? { reason: reason.value } : { minutes: Number(minutes.value), reason: reason.value });
      }
      under.remove();
      await operate();
    });
  } },
  make('p', {}, cancel ? '되돌릴 수 없습니다. 판매를 바로 닫고, 항공권이 있는 손님은 하루 안에 뜨는 편의 빈자리로 옮긴 다음 문자로 알립니다. 자리가 없으면 손님이 고릅니다.'
    : '예정 시각에서 늦어지는 시간을 적습니다. 30분부터 문자로 알리고, 한 시간부터는 손님이 수수료 없이 바꾸거나 모두 환불받을 수 있습니다.'),
  make('div', { class: 'fields' }, make('label', { class: 'field' }, make('span', {}, '까닭'), reason), minutes && make('label', { class: 'field' }, make('span', {}, '늦어지는 시간(분)'), minutes)),
  all && make('label', { class: 'check' }, all, `이날 남은 ${open.length}편 모두 결항`),
  make('div', { class: 'actions' }, button, make('button', { type: 'button', class: 'link', onclick: () => { under.remove(); operate(); } }, '그만두기'), problem))));
  line.after(under);
  reason.focus();
}

/** 결항을 연습하려면 타고 갈 손님이 있어야 한다. */
function guests(open) {
  const problem = make('span', { class: 'error', role: 'alert' });
  const button = make('button', { type: 'button', class: 'link', onclick: () => press(button, problem, async () => {
    await Promise.all(open.map(f => api('POST', `/practice/flights/${f.flightId}/guests`, { seats: 50 })));
    await operate();
  }) }, '연습용 손님 태우기');
  return make('p', { class: 'small', style: 'margin-top: 12px' }, button, ` 가짜 손님이 이날 뜨는 편마다 50석까지 항공권을 삽니다. `, problem);
}

fill(flying, Array.from({ length: 30 }, (_, i) => dayAfter(i)).map(d => make('option', { value: d, selected: d === dayAfter(1) }, dayName(d))));
flying.addEventListener('change', () => { find('#flights tr.under')?.remove(); operate(); });
operate();

// ---------- 직원이 볼 일 ----------

const WORK = { TIME_LIMIT: '발권 시한', WAITLIST_CONFIRMED: '대기 확정', PAYMENT: '결제' };
async function work() {
  const items = await api('GET', '/work');
  const problem = make('p', { class: 'error', role: 'alert' });
  const line = w => {
    const done = make('button', { type: 'button', class: 'link', onclick: () => press(done, problem, async () => { await api('POST', `/work/${w.id}/close`); await work(); }) }, '처리함');
    return make('tr', {}, make('td', {}, WORK[w.kind], sub(moment(w.createdAt))), make('td', { class: 'num' }, w.locator ?? ''), make('td', {}, w.note), make('td', { class: 'right' }, done));
  };
  fill(find('#work'), items.length ? [make('table', {}, make('tbody', {}, items.map(line))), problem] : make('p', { class: 'soft' }, '기계가 끝내지 못한 일이 없습니다.'));
}
work().catch(error => fill(find('#work'), make('p', { class: 'error' }, error.message)));

// ---------- 메모리 ----------

let memory;
async function learn() {
  memory = await api('GET', '/agent/memory');
  const box = find('#gaps');
  if (!memory.gaps.length) fill(box, make('p', { class: 'soft' }, '모두 답했습니다. AIR가 모르는 질문을 받으면 여기에 쌓입니다.'));
  else fill(box, make('p', { class: 'soft' }, '답을 적어 넣으면 그때부터 AIR가 그 규칙으로 답합니다. 승인하지 않은 글은 기억이 되지 않습니다.'), memory.gaps.map(gap));
  notes();
}

function gap(g) {
  const problem = make('p', { class: 'error', role: 'alert' });
  const save = make('button', { class: 'button quiet' }, '기억에 넣기');
  const drop = make('button', { type: 'button', class: 'link', onclick: () => press(drop, problem, async () => { await api('POST', `/agent/memory/gaps/${g.id}/reject`); await learn(); }) }, '넣지 않기');
  return make('form', { class: 'gap', onsubmit: event => {
    event.preventDefault();
    const data = new FormData(event.target);
    press(save, problem, async () => { await api('POST', `/agent/memory/gaps/${g.id}/answer`, { title: data.get('title'), body: data.get('body') }); await learn(); });
  } }, make('p', {}, make('b', {}, g.question), sub(`${g.asked}번 물음, ${g.asked > 1 ? '마지막은 ' : ''}${moment(g.askedAt)}`)),
  make('label', { class: 'field' }, make('span', {}, '규칙 제목'), make('input', { name: 'title', required: true, maxlength: 200, autocomplete: 'off' })),
  make('label', { class: 'field' }, make('span', {}, '규칙 내용'), make('textarea', { name: 'body', required: true, maxlength: 1000, rows: 2 })),
  make('div', { class: 'actions' }, save, drop, problem));
}

function notes() {
  const word = find('#filter').value.trim();
  const found = memory.notes.filter(n => !word || `${n.id} ${n.title} ${n.body}`.includes(word));
  fill(find('#notes'), make('p', { class: 'soft small', style: 'margin: 12px 0' }, word ? `${found.length}개를 찾았습니다.` : `공개된 예약 시스템 명세와 국내 규정에서 배운 규칙 ${memory.notes.filter(n => n.kind === 'SPEC').length}개와 직원이 알려 준 규칙 ${memory.notes.filter(n => n.kind === 'LEARNED').length}개입니다.`),
    make('div', { class: 'list' }, found.map(n => make('details', { class: 'note' }, make('summary', {}, make('span', { class: 'soft num' }, n.id), ' ', n.title), make('p', {}, n.body), n.source && sub(`출처 ${n.source}`)))));
}
find('#filter').addEventListener('input', notes);
learn().catch(error => fill(find('#gaps'), make('p', { class: 'error' }, error.message)));
