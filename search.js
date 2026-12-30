// 어디에서 어디로, 언제, 몇 명이 가는지 고르는 칸. 첫 화면과 예약 화면이 함께 쓰고, 고른 것은 주소에 적어 넘긴다.
import { AIRPORT, TYPE, dayAfter, dayName, icon, make } from './common.js';

export const DAYS = 30;                // 시간표는 30일 치만 연다
export const first = dayAfter(0);
const last = dayAfter(DAYS - 1);
const days = Array.from({ length: DAYS }, (_, i) => dayAfter(i));
export const LEG = { out: { day: '가는 날', flight: '가는 편' }, back: { day: '오는 날', flight: '오는 편' } };

const addDays = (date, more) => { const d = new Date(date + 'T00:00:00Z'); d.setUTCDate(d.getUTCDate() + more); return d.toISOString().slice(0, 10); };
export const between = (from, to) => (new Date(to) - new Date(from)) / 86400000;
export const after = (date, nights) => [addDays(date, nights), last].sort()[0];   // 시간표의 끝을 넘지 않는다

/** 주소에 적힌 여정. 적혀 있지 않거나 고를 수 없는 값이면 처음 값으로 둔다. 오는 날 없이 가는 날만 적혀 있으면 편도다. */
export function wish(text = location.search) {
  const asked = new URLSearchParams(text);
  const [from, to] = [asked.get('from'), asked.get('to')];
  const flies = from in AIRPORT && to in AIRPORT && from !== to && [from, to].includes('CJU');
  const day = name => days.includes(asked.get(name)) ? asked.get(name) : null;
  const count = (name, least, most) => { const n = Number(asked.get(name)); return Number.isInteger(n) && n >= least && n <= most ? n : least; };
  const out = day('out') ?? dayAfter(7), back = day('back');
  return { origin: flies ? from : 'GMP', destination: flies ? to : 'CJU', round: asked.has('back') || !asked.has('out'), out, back: back >= out ? back : after(out, 2),
    ADULT: count('adult', 1, 9), CHILD: count('child', 0, 8), HELD_INFANT: count('infant', 0, 9) };
}

/** 예약 화면의 주소. 이 주소를 보내면 받은 사람도 같은 여정을 본다. */
export function address({ origin, destination, round, out, back, ADULT, CHILD = 0, HELD_INFANT = 0 }) {
  return 'book.html?' + new URLSearchParams({ from: origin, to: destination, out, ...(round && { back }), adult: ADULT, ...(CHILD && { child: CHILD }), ...(HELD_INFANT && { infant: HELD_INFANT }) });
}

/** 가는 날을 오는 날보다 뒤로 옮기면 오는 날도 같은 기간만큼 뒤로 옮긴다. */
export function setDay(wanted, leg, date) {
  const nights = between(wanted.out, wanted.back);
  wanted[leg] = date;
  if (wanted.back < wanted.out) wanted.back = after(date, nights);
}

/** 칸 하나. 이름표 아래의 고르는 상자가 칸을 가득 채워서 어디를 눌러도 열린다. */
function cell(label, options, value, change, ...more) {
  const box = make('select', { 'aria-label': label, 'data-key': label, onchange: () => change(box.value) },
    options.map(([key, name]) => make('option', { value: key, selected: String(key) === String(value) }, name)));
  return make('div', { class: 'cell' }, make('span', { 'aria-hidden': 'true' }, label), box, more);
}

/** 고르는 칸들. 무엇을 고르든 wanted를 고친 뒤 changed를 부른다. young이면 어린이와 유아의 칸도 연다. */
export function cells(wanted, changed, young = false) {
  const airport = (name, label, ...more) => cell(label, Object.entries(AIRPORT), wanted[name], value => {
    const other = name === 'origin' ? 'destination' : 'origin';
    if (wanted[other] === value) wanted[other] = wanted[name];
    wanted[name] = value;
    // 제주를 오가는 노선만 있다.
    if (wanted.origin !== 'CJU' && wanted.destination !== 'CJU') wanted[other] = 'CJU';
    changed();
  }, ...more);
  const date = leg => cell(LEG[leg].day, days.filter(d => leg === 'out' || d >= wanted.out).map(d => [d, dayName(d)]), wanted[leg], value => { setDay(wanted, leg, value); changed(); });
  const count = (type, from, to) => cell(TYPE[type], Array.from({ length: to - from + 1 }, (_, i) => [from + i, `${from + i}명`]),
    wanted[type], value => { wanted[type] = Number(value); changed(); });
  const swap = make('button', { type: 'button', class: 'swap', 'data-key': 'swap', 'aria-label': '출발과 도착 바꾸기', title: '출발과 도착 바꾸기', onclick: () => {
    [wanted.origin, wanted.destination] = [wanted.destination, wanted.origin];
    changed();
  } }, icon('M4 9h15l-4-4M20 15H5l4 4'));
  return make('div', { class: 'cells' }, airport('origin', '출발', swap), airport('destination', '도착'), date('out'), wanted.round && date('back'),
    count('ADULT', 1, 9), young && [count('CHILD', 0, 8), count('HELD_INFANT', 0, 9)]);
}

/** 왕복이나 편도. */
export function ways(wanted, changed) {
  const way = (name, round) => make('button', { type: 'button', class: 'chip', 'data-key': name, 'aria-pressed': String(wanted.round === round), onclick: () => { wanted.round = round; changed(); } }, name);
  return make('div', { class: 'chips ways', role: 'group', 'aria-label': '왕복이나 편도' }, way('왕복', true), way('편도', false));
}
