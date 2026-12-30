import { AIRPORT, api, clock, dayAfter, dayName, fill, find, header, later, left, make, press, redraw, speak, sub, unseen } from './common.js';

const staff = await header();
const flies = staff.on('FLIGHT'), counsels = staff.on('COUNSEL');   // 영업 직원은 좌석과 운임을 고칠 편을 고르러 온다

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
  redraw(find('#flights'), flights.length ? make('div', { class: 'scroll' }, make('table', { class: 'flying' },
    make('thead', {}, make('tr', {}, make('th', {}, '편'), make('th', { class: 'right' }, '잡힌 좌석'), make('th', {}, '상태'), make('th', {}, unseen('할 일')))),
    make('tbody', {}, flights.map(f => row(f, open))))) : make('p', { class: 'soft' }, '이날은 뜨는 편이 없습니다.'),
  flies && open.length > 0 && guests(open));
  fill(find('#choosing'), choosing.length > 0 && [make('h2', { style: 'margin-top: 40px' }, '옮길 자리가 없어 손님이 고르는 예약'),
    make('table', { style: 'margin-top: 8px' }, make('tbody', {}, choosing.map(c => make('tr', {}, make('td', { class: 'num' }, counsels ? make('a', { href: `desk-find.html?q=${c.locator}` }, c.locator) : c.locator),
      make('td', { class: 'num' }, `${clock(c.departureAt)} ${c.flightNo}`), make('td', { class: 'num' }, `${c.seats}명`), make('td', { class: 'num right' }, c.contactPhone)))))]);
}

function row(f, open) {
  const act = (name, cancel) => make('button', { type: 'button', class: 'link', 'data-key': `${name}${f.flightId}`, 'aria-label': `${f.flightNo}편 ${name}`, onclick: event => ask(event.target.closest('tr'), f, open, cancel) }, name);
  return make('tr', {},
    make('td', { class: 'num' }, make('b', {}, clock(f.departureAt)), ' ', make('a', { href: `desk-flight.html?flight=${f.flightId}`, 'data-key': `flight${f.flightId}`, title: '이 편 열기' }, f.flightNo), sub(`${AIRPORT[f.origin]}에서 ${AIRPORT[f.destination]}, `, make('span', { class: 'whole' }, f.aircraft))),
    make('td', { class: 'right' }, make('span', { class: 'soft whole' }, `${f.seats}석 중`), ` ${f.booked}석`, f.checkedIn > 0 && sub(`${f.checkedIn}명 수속`)), make('td', {}, state(f)),
    make('td', { class: 'right acts' }, flies && open.includes(f) && [act('지연', false), act('결항', true)]));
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
      speak(`${all?.checked ? '이날 남은 편을 모두' : `${f.flightNo}편을`} ${cancel ? '결항으로' : '늦는다고'} 알렸습니다.`);
    }, () => find(`[data-key="flight${f.flightId}"]`));
  } },
  make('p', {}, cancel ? '되돌릴 수 없습니다. 판매를 바로 닫고, 항공권이 있는 손님은 하루 안에 뜨는 편의 빈자리로 옮긴 다음 문자로 알립니다. 자리가 없으면 손님이 고릅니다.'
    : '예정 시각에서 늦어지는 시간을 적습니다. 30분부터 문자로 알리고, 한 시간부터는 손님이 수수료 없이 바꾸거나 모두 환불받을 수 있습니다.'),
  make('div', { class: 'fields' }, make('label', { class: 'field' }, make('span', {}, '까닭'), reason), minutes && make('label', { class: 'field' }, make('span', {}, '늦어지는 시간(분)'), minutes)),
  all && make('label', { class: 'check' }, all, `이날 남은 ${open.length}편 모두 결항`),
  make('div', { class: 'actions' }, button, make('button', { type: 'button', class: 'link', onclick: () => { under.remove(); operate().then(() => find(`[data-key="${cancel ? '결항' : '지연'}${f.flightId}"]`)?.focus()); } }, '그만두기'), problem))));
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

const days = Array.from({ length: 30 }, (_, i) => dayAfter(i)), asked = new URLSearchParams(location.search).get('date');
fill(flying, days.map(d => make('option', { value: d, selected: d === (days.includes(asked) ? asked : days[1]) }, dayName(d))));
flying.addEventListener('change', () => { find('#flights tr.under')?.remove(); operate(); });
operate();
