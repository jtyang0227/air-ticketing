import { api, clock, dayAfter, dayName, fill, find, header, make, shortDay, sub } from './common.js';

await header();

const WORK = { FIND: '예약 찾기', OPEN: '예약 열기', PASSENGERS: '승객 명단', GATE: '탑승구' };
const MANY = 30;   // 한 시간에 예약을 이보다 많이 연 직원에게는 까닭을 물어본다. 전화를 받으며 열 수 있는 수를 넉넉히 잡은 것이다
const date = find('#date');

const table = (names, right, rows) => make('div', { class: 'scroll' }, make('table', { style: 'margin-top: 12px' },
  make('thead', {}, make('tr', {}, names.map((name, i) => make('th', { class: i >= right ? 'right' : null }, name)))),
  make('tbody', {}, rows.map(cells => make('tr', {}, cells.map((cell, i) => make('td', { class: i >= right ? 'right num' : null }, cell)))))));

/** 예약번호들이거나 편이다. 예약번호는 셋까지만 적는다. */
function whom({ work, target }) {
  const all = target.split(' ');
  if (work === 'PASSENGERS' || work === 'GATE') return `${shortDay(all[1])} ${all[0]}`;
  return all.slice(0, 3).join(' ') + (all.length > 3 ? ` 외 ${all.length - 3}건` : '');
}

async function show() {
  const asked = date.value, { viewers, rows, more } = await api('GET', `/staff/privacy?date=${asked}`);
  if (asked !== date.value) return;
  const many = viewers.filter(v => v.busiest > MANY).map(v => v.staff);
  find('#verdict').textContent = !viewers.length ? '이날은 손님의 이름이나 연락처를 본 직원이 없습니다.'
    : many.length ? `한 시간에 예약을 ${MANY}건 넘게 연 직원이 있습니다. ${many.join(', ')}에게 까닭을 물어봐야 합니다.` : `한 시간에 예약을 ${MANY}건 넘게 연 직원은 없습니다.`;
  fill(find('#viewers'), viewers.length > 0 && table(['직원', '본 횟수', '나온 손님', '한 시간에 가장 많이 연 예약'], 1, viewers.map(v => [v.staff, `${v.views}번`, `${v.people}명`, `${v.busiest}건`])));
  fill(find('#rows'), rows.length > 0 && make('section', {}, make('h2', {}, '본 기록'), more && make('p', { class: 'soft' }, `늦은 것부터 ${rows.length}줄만 보여 줍니다.`),
    table(['때', '직원과 접속한 곳', '한 일', '나온 손님'], 3, rows.map(r => [make('span', { class: 'num' }, clock(r.at)), [r.staff, sub(r.ip)], [WORK[r.work], sub(whom(r))], `${r.people}명`]))));
}

fill(date, Array.from({ length: 30 }, (_, i) => dayAfter(-i)).map(d => make('option', { value: d }, dayName(d))));
const again = () => show().catch(error => { find('#verdict').textContent = error.message; });
date.addEventListener('change', again);
again();
