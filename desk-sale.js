import { AIRPORT, api, clock, dayAfter, dayName, fill, find, header, make, moment, press, sub } from './common.js';

await header();

const time = iso => new Date(iso + '+09:00').getTime();
/** 지금부터 몇 분 뒤의 한국 시각을, 10분 단위로. */
const soon = minutes => new Date(Math.ceil((Date.now() + minutes * 60000) / 600000) * 600000 + 9 * 3600000).toISOString().slice(0, 16);

// ---------- 만들어 둔 특가 ----------

async function list() {
  const sales = await api('GET', '/desk/sales');
  const problem = make('p', { class: 'error', role: 'alert' });
  const row = s => {
    const state = Date.now() < time(s.opensAt) ? '열리기 전' : Date.now() < time(s.closesAt) ? '열려 있음' : '끝남';
    const close = make('button', { type: 'button', class: 'link', onclick: () => press(close, problem, async () => { await api('POST', `/desk/sales/${s.id}/close`); await Promise.all([list(), flights()]); }) }, state === '열리기 전' ? '특가 취소하기' : '지금 닫기');
    return make('tr', {}, make('td', {}, make('a', { href: `sale.html?id=${s.id}` }, s.name), sub(`${state}, ${s.flights}편`), state !== '끝남' && make('p', {}, close)),
      make('td', { class: 'num' }, make('span', { class: 'whole' }, moment(s.opensAt)), sub(make('span', { class: 'whole' }, `${moment(s.closesAt)}까지`))),
      make('td', { class: 'right' }, `${s.sold}석 팔림`, sub(`${s.left}석 남음`)));
  };
  fill(find('#sales'), sales.length ? [make('div', { class: 'scroll' }, make('table', {},
    make('thead', {}, make('tr', {}, ['이름', '기간', '좌석'].map((t, i) => make('th', { class: i > 1 ? 'right' : null }, t)))),
    make('tbody', {}, sales.map(row)))), problem,
  make('p', { class: 'soft small', style: 'margin-top: 12px' }, '취소하거나 닫으면 팔지 못한 좌석은 모두 일반 등급으로 돌아갑니다. 이미 판 항공권은 그대로입니다.')] : make('p', { class: 'soft' }, '아직 만든 특가가 없습니다.'));
}

// ---------- 새 특가 ----------

const ROUTES = [['GMP', 'CJU'], ['CJU', 'GMP'], ['PUS', 'CJU'], ['CJU', 'PUS']];
const form = find('#plan'), message = make('p', { class: 'error', role: 'alert' }), choices = make('div');
const field = (label, input) => make('label', { class: 'field' }, make('span', {}, label), input);
const days = picked => Array.from({ length: 30 }, (_, i) => dayAfter(i)).map(d => make('option', { value: d, selected: d === dayAfter(picked) }, dayName(d)));
const button = make('button', { class: 'button' }, '특가 만들기');
let asked = 0;

/** 고른 노선과 날짜의 편. 다른 특가에 걸린 편은 고를 수 없다. */
async function flights() {
  const mine = ++asked;
  const [origin, destination] = form.elements.route.value.split(' ');
  const [from, to] = [form.elements.from.value, form.elements.to.value];
  try {
    const found = from > to ? [] : await api('GET', `/desk/flights?origin=${origin}&destination=${destination}&from=${from}&to=${to}`);
    if (mine !== asked) return;
    const byDay = Object.groupBy(found, f => f.departureAt.slice(0, 10));
    const one = f => make('label', { class: 'check num' }, make('input', { type: 'checkbox', name: 'flight', value: f.flightId, disabled: Boolean(f.onSale) || !f.left }),
      make('span', { class: f.onSale || !f.left ? 'soft' : null }, `${clock(f.departureAt)} ${f.flightNo}`, sub(f.onSale ? `${f.onSale}에 걸려 있음` : f.left ? `빈 좌석 ${f.left}석` : '빈 좌석 없음')));
    const all = make('button', { type: 'button', class: 'link', onclick: () => choices.querySelectorAll('input:enabled').forEach(box => { box.checked = true; }) }, '모두 고르기');
    fill(choices, found.length ? [make('p', { style: 'margin-top: 20px' }, `특가로 팔 편을 골라 주세요. `, all),
      make('div', { class: 'days' }, Object.entries(byDay).map(([day, list]) => make('fieldset', {}, make('legend', {}, dayName(day)), list.map(one))))]
      : make('p', { class: 'soft', style: 'margin-top: 20px' }, from > to ? '떠나는 날의 처음이 끝보다 늦습니다.' : '이 기간에는 뜨는 편이 없습니다.'));
  } catch (error) {
    if (mine === asked) fill(choices, make('p', { class: 'error' }, error.message));
  }
}

fill(form,
  make('div', { class: 'fields' },
    field('노선', make('select', { name: 'route' }, ROUTES.map(([from, to]) => make('option', { value: `${from} ${to}` }, `${AIRPORT[from]}에서 ${AIRPORT[to]}`)))),
    field('떠나는 날, 처음', make('select', { name: 'from' }, days(7))), field('떠나는 날, 끝', make('select', { name: 'to' }, days(9)))),
  choices,
  make('div', { class: 'fields', style: 'margin-top: 28px' },
    field('특가 이름', make('input', { name: 'name', required: true, maxlength: 40, autocomplete: 'off', placeholder: '새해 특가' })),
    field('편마다 팔 좌석', make('input', { name: 'seats', type: 'number', min: 1, max: 194, value: 20, required: true })),
    field('어른 운임', make('input', { name: 'amount', type: 'number', min: 1000, max: 1000000, step: 100, value: 19900, required: true })),
    field('한 번에 들어올 손님', make('input', { name: 'admitLimit', type: 'number', min: 1, max: 1000, value: 10, required: true }))),
  make('div', { class: 'fields', style: 'margin-top: 16px; max-width: 620px' },
    field('여는 때', make('input', { name: 'opensAt', type: 'datetime-local', value: soon(5), required: true })),
    field('닫는 때', make('input', { name: 'closesAt', type: 'datetime-local', value: soon(24 * 60), required: true }))),
  make('p', { class: 'soft small terms' }, '비행기 좌석은 늘지 않습니다. 특가로 팔 좌석은 같은 편의 일반 등급에서 옮겨 오고, 모자라면 할인 등급에서 옮겨 옵니다. 열리면 손님은 줄을 서고, 정한 수만큼씩 들어와 예약합니다.'),
  make('div', { class: 'actions' }, button, message));
['route', 'from', 'to'].forEach(name => form.elements[name].addEventListener('change', flights));
form.addEventListener('submit', event => {
  event.preventDefault();
  const of = name => form.elements[name].value;
  press(button, message, async () => {
    const flightIds = [...choices.querySelectorAll('input:checked')].map(box => Number(box.value));
    if (!flightIds.length) throw Object.assign(new Error('특가로 팔 편을 하나 이상 골라 주세요.'), { code: 'NO_FLIGHT' });
    await api('POST', '/desk/sales', { name: of('name').trim(), opensAt: of('opensAt'), closesAt: of('closesAt'), admitLimit: Number(of('admitLimit')), seats: Number(of('seats')), amount: Number(of('amount')), flightIds });
    await Promise.all([list(), flights()]);
    find('h1').scrollIntoView({ block: 'start' });
  });
});

flights();
list().catch(error => fill(find('#sales'), make('p', { class: 'error' }, error.message)));
