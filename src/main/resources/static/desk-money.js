import { api, dayAfter, dayName, fill, find, header, make, moment, press, shortDay, speak, sub, unseen, won } from './common.js';

const staff = await header();

const REASON = {
  ONLY_COMPANY: ['결제 회사에만 있음', '손님 돈이 나갔는데 항공권이 없을 수 있어 가장 먼저 봅니다.'],
  ONLY_OURS: ['우리 기록에만 있음', '돈을 받지 못했을 수 있습니다.'],
  AMOUNT: ['금액이 다름', '두 기록의 금액이 다릅니다.'],
  OTHER_DAY: ['다른 날에 적힘', '자정 앞뒤로 나뉘어 적힌 거래입니다. 다음 날 정산에서 맞습니다.'],
  SALES: ['판 금액과 받은 금액이 다름', '항공권 판매 기록과 결제 기록이 다릅니다.', '판 금액', '받은 금액'],
  UNUSED: ['맡아 둔 돈이 남은 항공권과 다름', '매출을 빠뜨렸거나 잘못 넘겼을 수 있습니다.', '맡아 둔 돈', '쓰지 않은 항공권'],
};
const SOLD = { ISSUE: '발권', VOID: '무효', REFUND: '환불', REISSUE: '재발행', EXTRA: '부가서비스' };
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
  const said = verdict(s, none, open);
  speak(said);
  fill(box,
    make('p', { class: 'lead' }, said),
    open && closing(s),
    !none && make('div', { class: 'scroll' }, make('table', { class: 'books', style: 'margin-top: 24px' },
      make('thead', {}, make('tr', {}, make('th', {}, unseen('돈')), ['우리 결제 기록', '결제 회사 기록', '항공권 판매 기록'].map(t => make('th', { class: 'right' }, t)))),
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
  return make('tr', {}, make('td', {}, name, sub(note)), make('td', { class: 'num' }, !d.locator ? '없음' : staff.on('COUNSEL') ? make('a', { href: `desk-find.html?q=${d.locator}` }, d.locator) : d.locator, d.orderNo && sub(`주문 ${d.orderNo}`)),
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
  return [make('h2', { style: 'margin-top: 48px' }, counted ? `이날 매출 ${won(total(earned))}` : '맡아 둔 돈'),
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
