import { TYPE, api, clock, dayAfter, dayName, fill, find, header, left, make, press, remember, remembered, shortDay, sub, won } from './common.js';
import { cards, cardToken } from './pay.js';

header();

const log = find('#log'), text = find('#text'), problem = find('#problem');
const shown = new Set();   // 이 대화에서 함께 보는 예약
let talk = null;

/** 대화는 처음 필요할 때 연다. 한 시간 동안 쓰지 않으면 서버가 지우므로, 그때는 보여 준 예약과 탈 사람도 비우고 다음부터 새로 연다. */
async function tell(method, path, body) {
  talk ??= api('POST', '/agent/conversations').catch(error => { talk = null; throw error; });
  const { id } = await talk;
  try {
    return await api(method, `/agent/conversations/${id}${path}`, body);
  } catch (error) {
    if (error.code === 'CONVERSATION_NOT_FOUND') {
      talk = null;
      shown.clear();
      opened([]);
      find('#set').textContent = '';
    }
    throw error;
  }
}

const LOOKED = { search_flights: '항공편', quote_fare: '값', price_position: '앞뒤 날짜의 값', fare_rules: '운임 조건', read_booking: '예약', quote_refund: '돌려받을 돈', quote_reissue: '바꿀 때 낼 돈', hold_seats: '좌석 잡기', look_up_rules: '규칙 메모리' };
const DOING = { ISSUE: ['결제하고 항공권 받기', '결제했습니다. 항공권이 나왔습니다.'], CANCEL: ['예약 취소하기', '예약을 취소했습니다.'], VOID: ['무효로 하기', '무효로 했습니다. 낸 돈을 모두 돌려드립니다.'], REFUND: ['환불하기', '환불했습니다.'], REISSUE: ['다른 편으로 바꾸기', '새 항공권으로 바꿨습니다.'] };

const SAMPLES = [
  `${shortDay(dayAfter(8))} 김포에서 제주 가는 가장 싼 편은 얼마예요?`,
  '특가로 산 표는 환불하면 한 푼도 못 받나요?',
  '일곱 살 아이 값은 어른이랑 같아요?',
  '타려던 비행기가 결항되면 어떻게 돼요?',
  '강아지를 데리고 탈 수 있나요?',
];
fill(find('#samples'), SAMPLES.map(s => make('li', {}, make('button', { type: 'button', class: 'chip', onclick: () => ask(s) }, s))));

find('#ask').addEventListener('submit', event => { event.preventDefault(); ask(text.value.trim()); });
text.addEventListener('keydown', event => {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) { event.preventDefault(); find('#ask').requestSubmit(); }
});

function ask(question) {
  if (!question) return;
  const answer = make('div', { class: 'soft' }, '확인하고 있습니다');
  const turn = make('li', {}, make('p', { class: 'question' }, question), answer);
  find('#samples').hidden = true;
  log.append(turn);
  text.value = '';
  press(find('#ask button'), problem, async () => {
    try {
      const reply = await tell('POST', '/messages', { text: question });
      answer.className = 'answer';
      fill(answer, paragraphs(reply), evidence(reply), reply.proposal && proposal(reply.proposal));
      opened(reply.bookings);
    } catch (error) {
      turn.remove();
      text.value = question;
      throw error;
    }
  }).then(() => { turn.scrollIntoView({ block: 'nearest' }); text.focus({ preventScroll: true }); });
}

const NOTE = /\s?\[([A-Z]+-\d+(?:,\s*[A-Z]+-\d+)*)\]/g;

/** 문장 속 근거 번호는 작게 적는다. 전체 내용은 아래 근거에서 펼쳐 본다. */
function paragraphs(reply) {
  return reply.text.split(/\n+/).filter(line => line.trim()).map(line => {
    const parts = line.split(NOTE);
    return make('p', {}, parts.map((part, i) => i % 2 ? make('span', { class: 'cite' }, ` ${part}`) : part));
  });
}

function evidence(reply) {
  const looked = [...new Set(reply.looked.map(l => LOOKED[l.tool]).filter(Boolean))];
  if (!reply.sources.length && !looked.length) return null;
  return make('details', { class: 'evidence small' }, make('summary', {}, '무엇을 보고 답했나요'),
    looked.length > 0 && make('p', {}, `예약 시스템에서 확인한 것: ${looked.join(', ')}`),
    reply.sources.map(s => make('p', {}, make('b', {}, `${s.id} ${s.title}`), make('br'), s.body, s.from && sub(`출처 ${s.from}`))));
}

/** 돈이 움직이는 일은 여기서 손님이 누를 때만 일어난다. 표는 5분 동안 한 번만 쓸 수 있다. */
function proposal(p) {
  const [name, done] = DOING[p.action];
  const pays = (p.action === 'ISSUE' || p.action === 'REISSUE') && p.amount > 0;
  const card = pays && cards();
  const wrong = make('p', { class: 'error', role: 'alert' });
  const amount = p.amount === 0 ? (p.action === 'REISSUE' ? '더 내실 돈이 없습니다. ' : '') : pays ? `${won(p.amount)}을 냅니다. ` : `${won(Math.abs(p.amount))}을 돌려받습니다. `;
  const button = make('button', { type: 'button', class: 'button', onclick: () => press(button, wrong, async () => {
    const pnr = await tell('POST', '/confirm', { token: p.token, cardToken: card ? cardToken(card) : null });
    const owner = pnr.passengers[0].lastName;
    remember(pnr.locator, owner);
    fill(box, make('p', {}, pnr.status === 'TICKETING' ? '결제 결과를 확인하고 있습니다. 예약 화면에서 이어서 볼 수 있습니다. ' : done + ' ', make('a', { href: 'trip.html' }, `예약 ${pnr.locator} 보기`)));
  }, () => find('a', box)) }, name);
  const box = make('div', { class: 'proposal' }, make('p', {}, make('b', {}, `예약 ${p.locator}`), `. ${amount}${clock(p.expiresAt)}까지 누를 수 있습니다.`), card, make('div', { class: 'actions' }, button, wrong));
  return box;
}

// ---------- 오른쪽 칸 ----------

function opened(locators) {
  locators.forEach(locator => shown.add(locator));
  find('#opened').textContent = shown.size ? `지금 함께 보는 예약은 ${[...shown].join(', ')}입니다.` : '';
}

find('#open').addEventListener('submit', event => {
  event.preventDefault();
  const form = event.target, data = new FormData(form);
  press(find('button', form), find('.error', form), async () => {
    const pnr = await tell('POST', '/bookings', { locator: data.get('locator').trim().toUpperCase(), lastName: data.get('lastName').trim() });
    opened([pnr.locator]);
  });
});

function person() {
  const type = make('select', { 'aria-label': '나이', onchange: () => { birth.hidden = type.value === 'ADULT'; find('input', birth).required = !birth.hidden; } },
    Object.entries(TYPE).map(([value, name]) => make('option', { value }, name)));
  const birth = make('label', { class: 'field', hidden: true }, make('span', {}, '생일'), make('input', { type: 'date', name: 'birth' }));
  const field = (label, name) => make('label', { class: 'field' }, make('span', {}, label), make('input', { name, required: true, pattern: '[A-Za-z ]{1,40}', autocomplete: 'off' }));
  return make('div', { class: 'one' }, make('label', { class: 'field' }, make('span', {}, '나이'), type), field('성', 'last'), field('이름', 'first'), birth);
}
find('#people').append(person());
find('#more').addEventListener('click', () => find('#people').append(person()));

find('#party').addEventListener('submit', event => {
  event.preventDefault();
  const form = event.target;
  press(find('button.button', form), find('.error', form), async () => {
    let adult = 0;
    const passengers = [...form.querySelectorAll('.one')].map(row => ({ type: find('select', row).value, lastName: find('[name=last]', row).value.trim(), firstName: find('[name=first]', row).value.trim(), birthDate: find('[name=birth]', row).value || null }))
      .map(p => ({ ...p, associatedAdult: p.type === 'HELD_INFANT' ? ++adult : null }));
    const order = Object.keys(TYPE);
    passengers.sort((a, b) => order.indexOf(a.type) - order.indexOf(b.type));
    await tell('PUT', '/travellers', { passengers, contactPhone: form.elements.phone.value });
    find('#set').textContent = `${passengers.length}명으로 정했습니다. 이제 좌석을 잡아 달라고 말할 수 있습니다.`;
  });
});

const last = remembered();
if (last) { find('[name=locator]').value = last.locator; find('[name=lastName]').value = last.lastName; }
