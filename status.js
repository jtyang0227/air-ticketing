import { AIRPORT, HOURS, api, clock, dayAfter, dayName, fill, find, header, later, left, make, minutes, place, sub } from './common.js';

header();

const STATE = { SCHEDULED: '예정', CHECK_IN: '탑승 수속 중', BOARDING: '탑승 중', FLYING: '운항 중', ARRIVED: '도착', CANCELLED: '결항' };
const date = find('#date'), where = find('#where'), board = find('#board');
let flights = [], again;

/** 예정보다 늦으면 예정 시각을 지우고 바뀐 시각을 적는다. */
function time(f, iso, airport) {
  const moved = later(iso, f.delayMinutes);
  return make('td', { class: 'num' }, f.cancelled ? make('s', {}, clock(iso)) : f.delayMinutes ? [make('s', { class: 'soft' }, clock(iso)), ' ', make('b', {}, clock(moved))] : make('b', {}, clock(iso)), sub(AIRPORT[airport]));
}

function note(f) {
  const late = f.delayMinutes > 0 && f.state !== 'CANCELLED' ? `${left(f.delayMinutes * 60)} 늦음` : '';
  const more = f.state === 'CHECK_IN' ? `${clock(later(f.departureAt, f.delayMinutes - 30))}까지 수속` : '';
  return [late, more].filter(Boolean).join(', ');
}

/** 하루 시간 자 위의 막대. 떠 있는 편은 지금까지 온 만큼 칠한다. */
function bar(f, now) {
  const [from, to] = [f.departureAt, f.arrivalAt].map(iso => minutes(iso) + (f.state === 'CANCELLED' ? 0 : f.delayMinutes));
  const come = f.state === 'ARRIVED' ? 100 : f.state === 'FLYING' ? Math.round((now - from) / (to - from) * 100) : 0;
  return make('i', { class: f.state === 'CANCELLED' ? 'lost' : null, style: `left: ${place(from)}%; width: ${place(to) - place(from)}%; --come: ${come}%` });
}

function draw() {
  const today = date.value === dayAfter(0);
  const [hour, minute] = new Date().toLocaleTimeString('en-GB', { timeZone: 'Asia/Seoul' }).split(':').map(Number);
  const now = hour * 60 + minute;
  const [end, airport] = where.value.split(' ');
  const rows = flights.filter(f => !airport || f[end] === airport);
  const line = today && place(now) > 0 && place(now) < 100 && (() => make('u', { style: `left: ${place(now)}%` }));
  fill(board, rows.length ? make('table', { class: 'board' },
    make('thead', {}, make('tr', {}, make('th', {}, '편'), make('th', {}, '출발'), make('th', {}, '도착'), make('th', { class: 'axis', 'aria-hidden': 'true' }, HOURS.map(h => make('span', { style: `left: ${place(h * 60)}%` }, h + '시'))), make('th', {}, '상태'))),
    make('tbody', {}, rows.map(f => make('tr', {}, make('td', { class: 'num' }, f.flightNo, sub(f.aircraft)), time({ ...f, cancelled: f.state === 'CANCELLED' }, f.departureAt, f.origin), time({ ...f, cancelled: f.state === 'CANCELLED' }, f.arrivalAt, f.destination),
      make('td', { class: 'axis', 'aria-hidden': 'true' }, line && line(), bar(f, now)),
      make('td', {}, make(['SCHEDULED', 'ARRIVED'].includes(f.state) ? 'span' : 'b', {}, STATE[f.state]), sub(note(f)))))))
    : make('p', { class: 'soft' }, '이날은 뜨는 편이 없습니다.'));
}

async function load() {
  clearTimeout(again);
  const asked = date.value;
  try {
    const read = await api('GET', `/flights/status?date=${asked}`);
    if (asked !== date.value) return;
    flights = read;
    draw();
  } catch (error) {
    if (asked === date.value) fill(board, make('p', { class: 'error' }, error.message));
  }
  again = setTimeout(load, 10000);   // 화면을 켜 두면 지연과 결항이 저절로 바뀐다
}

fill(date, Array.from({ length: 30 }, (_, i) => dayAfter(i)).map(d => make('option', { value: d }, dayName(d))));
fill(where, make('option', { value: '' }, '모든 편'), Object.entries(AIRPORT).flatMap(([code, name]) => [
  make('option', { value: `origin ${code}` }, `${name}에서 떠나는 편`), make('option', { value: `destination ${code}` }, `${name}에 도착하는 편`)]));
date.addEventListener('change', load);
where.addEventListener('change', draw);
load();
