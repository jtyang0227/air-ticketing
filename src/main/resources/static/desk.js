import { api, dayAfter, dayName, fill, find, header, make, moment, press, sub, won } from './common.js';

header();

// ---------- 하루 정산 ----------

const REASON = {
  ONLY_COMPANY: ['결제 회사에만 있음', '손님 돈이 나갔는데 항공권이 없을 수 있어 가장 먼저 봅니다.'],
  ONLY_OURS: ['우리 기록에만 있음', '돈을 받지 못했을 수 있습니다.'],
  AMOUNT: ['금액이 다름', '두 기록의 금액이 다릅니다.'],
  OTHER_DAY: ['다른 날에 적힘', '자정 앞뒤로 나뉘어 적힌 거래입니다. 다음 날 정산에서 맞습니다.'],
  SALES: ['판 금액과 받은 금액이 다름', '항공권 판매 기록과 결제 기록이 다릅니다.'],
};
const SOLD = { ISSUE: '발권', VOID: '무효', REFUND: '환불', REISSUE: '재발행' };
const minus = amount => amount < 0 ? `−${won(-amount)}` : won(amount || 0);   // -0을 0으로

async function settle(date) {
  const box = find('#settlement');
  let s;
  try {
    s = await api('GET', `/settlements/${date}`);
  } catch (error) {
    fill(box, make('p', { class: 'error' }, error.message));
    return;
  }
  const net = t => t.approved - t.cancelled;
  const sold = s.sold.reduce((sum, x) => sum + x.amount, 0);
  const same = net(s.paid) === net(s.company) && net(s.paid) === sold && !s.differences.length;
  const none = !s.paid.approvals && !s.company.approvals && !s.sold.length;
  const row = (name, ...cells) => make('tr', {}, make('td', {}, name), cells.map(c => make('td', { class: 'right' }, c)));
  const count = (n, amount) => [minus(amount), sub(`${n.toLocaleString('ko-KR')}건`)];
  fill(box,
    make('p', { class: 'lead' }, none ? '이날은 거래가 없습니다.' : same ? date === dayAfter(0) ? '지금까지 세 기록의 금액이 모두 같습니다. 오늘은 자정이 지난 뒤에 닫습니다.' : '세 기록의 금액이 모두 같습니다. 이날을 닫아도 됩니다.' : `맞지 않는 거래가 ${s.differences.length}건 있습니다. 모두 풀기 전에는 이날을 닫지 않습니다.`),
    !none && make('div', { class: 'scroll' }, make('table', { style: 'margin-top: 24px' },
      make('thead', {}, make('tr', {}, make('th', {}, ''), ['우리 결제 기록', '결제 회사 기록', '항공권 판매 기록'].map(t => make('th', { class: 'right' }, t)))),
      make('tbody', {},
        row('받은 돈', count(s.paid.approvals, s.paid.approved), count(s.company.approvals, s.company.approved), parts(s, true)),
        row('돌려준 돈', count(s.paid.cancels, -s.paid.cancelled), count(s.company.cancels, -s.company.cancelled), parts(s, false))),
      make('tfoot', {}, row('남은 돈', minus(net(s.paid)), minus(net(s.company)), minus(sold))))),
    s.differences.length > 0 && make('div', { class: 'scroll' }, make('table', { style: 'margin-top: 32px' },
      make('thead', {}, make('tr', {}, ['까닭', '예약', '우리 금액', '결제 회사 금액', '때'].map((t, i) => make('th', { class: i === 2 || i === 3 ? 'right' : null }, t)))),
      make('tbody', {}, s.differences.map(d => make('tr', {}, make('td', {}, REASON[d.reason][0], sub(REASON[d.reason][1])), make('td', { class: 'num' }, d.locator ?? '없음', d.orderNo && sub(`주문 ${d.orderNo}`)),
        make('td', { class: 'right' }, minus(d.ours)), make('td', { class: 'right' }, minus(d.company)), make('td', { class: 'num' }, d.at ? moment(d.at) : '')))))));
}

/** 판매 기록은 발권, 무효, 환불, 재발행으로 나뉜다. 재발행은 더 받을 때도 돌려줄 때도 있다. */
function parts(s, income) {
  const of = s.sold.filter(x => x.amount >= 0 === income);
  return [minus(of.reduce((sum, x) => sum + x.amount, 0)), sub(of.map(x => `${SOLD[x.kind] ?? x.kind} ${x.count.toLocaleString('ko-KR')}건`).join(', ') || '0건')];
}

const date = find('#date');
fill(date, Array.from({ length: 60 }, (_, i) => dayAfter(-i)).map(d => make('option', { value: d }, dayName(d))));
date.addEventListener('change', () => settle(date.value));
settle(date.value);

// ---------- 직원이 볼 일 ----------

const WORK = { TIME_LIMIT: '발권 시한', WAITLIST_CONFIRMED: '대기 확정', PAYMENT: '결제' };
api('GET', '/work').then(items => fill(find('#work'), items.length
  ? make('table', {}, make('tbody', {}, items.map(w => make('tr', {}, make('td', {}, WORK[w.kind]), make('td', { class: 'num' }, w.locator ?? ''), make('td', {}, w.note), make('td', { class: 'num' }, moment(w.createdAt))))))
  : make('p', { class: 'soft' }, '기계가 끝내지 못한 일이 없습니다.')));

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
  } }, make('p', {}, make('b', {}, g.question), sub(`${g.asked}번 물음, 처음 ${moment(g.askedAt)}`)),
  make('label', { class: 'field' }, make('span', {}, '규칙 제목'), make('input', { name: 'title', required: true, maxlength: 200, autocomplete: 'off' })),
  make('label', { class: 'field' }, make('span', {}, '규칙 내용'), make('textarea', { name: 'body', required: true, maxlength: 1000, rows: 2 })),
  make('div', { class: 'actions' }, save, drop, problem));
}

function notes() {
  const word = find('#filter').value.trim();
  const found = memory.notes.filter(n => !word || `${n.id} ${n.title} ${n.body}`.includes(word));
  fill(find('#notes'), make('p', { class: 'soft small', style: 'margin: 12px 0' }, word ? `${found.length}개를 찾았습니다.` : `공개된 예약 시스템 명세에서 배운 규칙 ${memory.notes.filter(n => n.kind === 'SPEC').length}개와 직원이 알려 준 규칙 ${memory.notes.filter(n => n.kind === 'LEARNED').length}개입니다.`),
    make('div', { class: 'list' }, found.map(n => make('details', { class: 'note' }, make('summary', {}, make('span', { class: 'soft num' }, n.id), ' ', n.title), make('p', {}, n.body), n.source && sub(`출처 ${n.source}`)))));
}
find('#filter').addEventListener('input', notes);
learn().catch(error => fill(find('#gaps'), make('p', { class: 'error' }, error.message)));
