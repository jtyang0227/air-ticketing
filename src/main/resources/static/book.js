import { AIRPORT, ITEM, TYPE, api, clock, dayAfter, dayName, fill, find, header, keys, left, make, press, remember, shortDay, won } from './common.js';

header();
addEventListener('pageshow', event => { if (event.persisted) location.reload(); });   // 뒤로 눌러 돌아오면 좌석과 값이 낡았다

const DAYS = 30;                       // 시간표는 30일 치만 연다
const OPENS = 6 * 60, CLOSES = 22 * 60;  // 시간 자의 양쪽 끝
const [first, last] = [dayAfter(0), dayAfter(DAYS - 1)];
const wanted = { origin: 'GMP', destination: 'CJU', date: dayAfter(7), ADULT: 1, CHILD: 0, HELD_INFANT: 0 };
const chosen = [];                     // 고른 구간. 두 번째는 오는 편이다
let conditions;
let young = false;                     // 어린이와 유아 칸을 열었는지
let asked = 0;                         // 늦게 온 옛 답을 버리기 위한 번호

const seats = () => wanted.ADULT + wanted.CHILD;
/** 탈 사람마다 유형과, 그 유형에서 몇 번째인지. */
const people = () => ['ADULT', 'CHILD', 'HELD_INFANT'].flatMap(type => Array.from({ length: wanted[type] }, (_, i) => [type, i]));

// ---------- 문장으로 된 검색 ----------

function choice(label, options, value, change) {
  const box = make('select', { 'aria-label': label, onchange: () => change(box.value) },
    options.map(([key, name]) => make('option', { value: key, selected: String(key) === String(value) }, name)));
  return box;
}

function sentence() {
  const airports = Object.entries(AIRPORT);
  const count = (type, from, to) => choice(TYPE[type], Array.from({ length: to - from + 1 }, (_, i) => [from + i, `${TYPE[type]} ${from + i}명`]),
    wanted[type], value => { wanted[type] = Number(value); refresh(); summary(); });
  const airport = (name, label) => choice(label, airports, wanted[name], value => {
    const other = name === 'origin' ? 'destination' : 'origin';
    if (wanted[other] === value) wanted[other] = wanted[name];
    wanted[name] = value;
    // 제주를 오가는 노선만 있다.
    if (wanted.origin !== 'CJU' && wanted.destination !== 'CJU') wanted[other] = 'CJU';
    refresh();
  });
  fill(find('#search'),
    airport('origin', '출발'), '에서 ', airport('destination', '도착'), '로, ',
    choice('날짜', Array.from({ length: DAYS }, (_, i) => dayAfter(i)).map(d => [d, dayName(d)]), wanted.date, value => { wanted.date = value; refresh(); }), '에 ',
    count('ADULT', 1, 9), young && [', ', count('CHILD', 0, 8), ', ', count('HELD_INFANT', 0, 9)]);
  find('#young').hidden = young;
}

// ---------- 31일 최저가 ----------

async function month() {
  const days = await api('GET', `/fares/calendar?origin=${wanted.origin}&destination=${wanted.destination}&from=${first}&days=31`);
  const lowest = new Map();
  days.forEach(d => { if (!lowest.has(d.date)) lowest.set(d.date, d); });   // 싼 등급부터 온다
  const totals = [...lowest.values()].map(d => d.total);
  const [least, most] = [Math.min(...totals), Math.max(...totals)];
  const cheapest = [...lowest.values()].find(d => d.total === least)?.date;
  return () => {
    find('#month-title').textContent = totals.length ? `${AIRPORT[wanted.origin]}에서 ${AIRPORT[wanted.destination]}, 날마다 가장 싼 값` : '살 수 있는 날이 없습니다';
    // 값을 적은 글자(56px)는 막대보다 넓어 옆 막대 위까지 걸친다. 걸치는 막대 가운데 가장 높은 것보다 위에 적는다.
    const wide = find('#month').clientWidth / 31;
    const reach = Math.ceil(28 / wide - 0.5);
    const tall = date => lowest.has(date) ? height(lowest.get(date).total, most) : 0;
    const above = i => Math.max(...Array.from({ length: 2 * reach + 1 }, (_, n) => tall(dayAfter(i - reach + n))));
    // 가장 싼 날의 값도 적는다. 고른 날과 가까워 두 글자가 겹치면 고른 날만 적는다.
    const both = !lowest.has(wanted.date) || Math.abs(new Date(cheapest) - new Date(wanted.date)) / 86400000 * wide > 60;
    const bar = i => {
      const date = dayAfter(i);
      const day = lowest.get(date);
      const [, m, d] = date.split('-').map(Number);
      const week = new Date(date + 'T00:00:00').getDay();
      const pressed = date === wanted.date;
      const label = day && (pressed || (date === cheapest && both));
      return make('button', {
        type: 'button', class: [(i === 0 || d === 1) && 'first', week === 0 && 'rest'].filter(Boolean).join(' '), 'data-month': m + '월',
        'aria-pressed': String(pressed), disabled: date > last, title: day ? `${dayName(date)} ${day.brand} ${won(day.total)}` : `${dayName(date)} 살 수 있는 좌석 없음`,
        'aria-label': day ? `${dayName(date)} ${won(day.total)}부터` : `${dayName(date)} 좌석 없음`,
        onclick: () => { wanted.date = date; refresh(); },
      },
      label && make('em', { style: `bottom: ${28 + above(i)}px` }, won(day.total)),
      day && make('i', { style: `height: ${tall(date)}px` }),
      make('span', {}, d));
    };
    fill(find('#month'), Array.from({ length: 31 }, (_, i) => bar(i)));
  };
}

/** 막대는 0원에서 시작한다. 그러지 않으면 값 차이가 실제보다 커 보인다. */
const height = (total, most) => Math.round(total / most * 104);

// ---------- 하루의 항공편 ----------

const minutes = iso => Number(iso.slice(11, 13)) * 60 + Number(iso.slice(14, 16));
const place = m => Math.min(100, Math.max(0, (m - OPENS) / (CLOSES - OPENS) * 100));

async function flights() {
  const found = await api('GET', `/flights?origin=${wanted.origin}&destination=${wanted.destination}&date=${wanted.date}&seats=${seats()}`);
  return () => {
    find('#day-title').textContent = `${dayName(wanted.date)}에 뜨는 편`;
    const kinds = conditions.products;
    const rule = lines => lines.every(l => !l.allowed) ? '안 됨' : lines[0].fee ? `${won(lines[0].fee)}부터` : '무료';
    const head = make('div', { class: 'row head' },
      make('div', { class: 'ruler' }, [6, 8, 10, 12, 14, 16, 18, 20].slice(1).map(h => make('span', { style: `left: ${place(h * 60)}%` }, h + '시'))),
      kinds.map(k => make('div', {}, make('b', {}, k.name), make('span', { class: 'soft small' }, `환불 ${rule(k.refund)}`, make('br'), `변경 ${rule(k.change)}`))));
    const rows = found.map(f => {
      const [from, to] = [place(minutes(f.departureAt)), place(minutes(f.arrivalAt))];
      const late = from > 62;
      return make('div', { class: 'row' },
        make('div', { class: 'track' }, make('div', { class: 'flight num' + (late ? ' late' : ''), style: late ? `right: ${100 - to}%` : `left: ${from}%` },
          make('i'),
          make('p', {}, make('span', {}, make('b', {}, clock(f.departureAt)), ` ${clock(f.arrivalAt)} 도착`)),
          make('p', { class: 'soft small' }, make('span', {}, f.flightNo, f.delayMinutes > 0 && `, ${left(f.delayMinutes * 60)} 늦게 출발`)))),
        kinds.map(k => fare(f, k, f.classes.find(c => c.bookingClass === k.bookingClass))));
    });
    fill(find('#day'), head, rows.length ? rows : make('p', { class: 'none soft' }, '이날은 살 수 있는 편이 없습니다. 위에서 다른 날을 골라 주세요.'));
    const [kept, back] = [conditions.surcharges.filter(s => !s.refundable), conditions.surcharges.filter(s => s.refundable)].map(list => list.map(s => s.name));
    find('#terms').textContent = `모두 세금과 수수료를 더한 어른 한 명의 값입니다. 환불과 변경 조건은 운임에 대한 것이고, 타지 않은 편의 ${back.join('와 ')}는 특가라도 돌려드립니다. ${kept.join(', ')}는 돌려드리지 않습니다.`;
    // 막대의 길이는 비행시간이다. 자의 너비에 맞춰 나중에 그린다.
    found.forEach((f, i) => {
      const flight = document.querySelectorAll('#day .flight')[i];
      find('i', flight).style.width = (place(minutes(f.arrivalAt)) - place(minutes(f.departureAt))) / 100 * flight.parentElement.clientWidth + 'px';
    });
  };
}

function fare(flight, kind, open) {
  if (!open) return make('div', { class: 'fare soft', style: 'cursor: default' }, make('span', { class: 'kind small' }, kind.name), '없음');
  const picked = chosen.some(c => c.flight.flightId === flight.flightId && c.kind.bookingClass === kind.bookingClass);
  return make('button', { type: 'button', class: 'fare', 'aria-pressed': String(picked), onclick: () => choose(flight, kind, open) },
    make('span', { class: 'kind small' }, kind.name),
    make('b', {}, open.total.toLocaleString('ko-KR')),
    make('span', { class: 'soft small' }, open.waitlist ? `${open.bookableSeats ? open.bookableSeats + '석뿐' : '매진'}, 대기 가능` : open.bookableSeats < 9 ? `${open.bookableSeats}석 남음` : '여유 있음'));
}

async function refresh() {
  const mine = ++asked;
  sentence();
  try {
    const draw = await Promise.all([month(), flights()]);
    if (mine === asked) draw.forEach(d => d());
  } catch (error) {
    if (mine === asked) fill(find('#day'), make('p', { class: 'none error' }, error.message));
  }
}

// ---------- 고른 편과 탈 사람 ----------

let returning = false;

function choose(flight, kind, open) {
  chosen.splice(returning ? 1 : 0, 2, { flight, kind, waitlist: open.waitlist });
  returning = false;
  refresh();
  summary();
  find('#chosen').scrollIntoView({ behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth', block: 'start' });
}

async function summary() {
  const box = find('#chosen');
  box.hidden = !chosen.length;
  if (!chosen.length) return;
  const waiting = chosen.some(c => c.waitlist);
  const segments = chosen.map(c => ({ flightId: c.flight.flightId, bookingClass: c.kind.bookingClass }));
  const message = make('p', { class: 'error', role: 'alert' });
  let quote;
  try {
    quote = await api('POST', '/quotes', { segments, passengers: people().map(([type]) => type) });
  } catch (error) {
    fill(box, make('p', { class: 'error' }, error.message));
    return;
  }
  const button = make('button', { class: 'button' }, waiting ? '대기 신청하기' : `${won(quote.total)}에 좌석 잡기`);
  const form = make('form', { onsubmit: event => { event.preventDefault(); press(button, message, () => book(form, segments, quote.total, waiting)); } },
    people().map(person),
    make('div', { class: 'fields', style: 'max-width: 340px; margin-top: 20px' }, field('연락처', { name: 'phone', required: true, pattern: '[0-9+\\-]{8,20}', autocomplete: 'off', placeholder: '010-0000-0000' })),
    make('div', { class: 'actions' }, button, message));
  fill(box,
    make('h2', {}, '고른 편'),
    make('table', {},
      make('tbody', {}, chosen.map(c => make('tr', {},
        make('td', { class: 'num' }, `${dayName(c.flight.departureAt)} ${clock(c.flight.departureAt)}`),
        make('td', {}, `${AIRPORT[c.flight.origin]}에서 ${AIRPORT[c.flight.destination]}, ${c.flight.flightNo} ${c.kind.name}`),
        make('td', { class: 'right' }, make('button', { type: 'button', class: 'link', onclick: () => { chosen.splice(chosen.indexOf(c), 2); refresh(); summary(); } }, '빼기')))),
      Object.entries(items(quote)).map(([code, sum]) => make('tr', {}, make('td', {}, ITEM[code] ?? '운임'), make('td'), make('td', { class: 'right' }, won(sum))))),
      make('tfoot', {}, make('tr', {}, make('td', {}, '모두'), make('td'), make('td', { class: 'right' }, won(quote.total))))),
    waiting && chosen.length > 1 ? make('p', { style: 'margin-top: 12px' }, '좌석이 모자란 편은 한 편씩만 대기할 수 있습니다. 오는 편을 빼거나, 좌석이 남은 편으로 다시 골라 주세요.') : [
      make('p', { class: 'soft small', style: 'margin-top: 12px' }, waiting
        ? '지금은 좌석이 모자란 편입니다. 좌석이 나면 먼저 신청한 순서로 확정하고, 확정된 뒤 2시간 안에 결제하면 됩니다.'
        : `좌석을 잡은 뒤 ${left(quote.ticketingMinutes * 60)} 안에 결제하지 않으면 예약이 저절로 취소됩니다.`),
      !waiting && chosen.length === 1 && make('div', { class: 'actions' }, make('button', { type: 'button', class: 'button quiet', onclick: goBack }, '오는 편도 고르기')),
      make('h2', { style: 'margin-top: 48px' }, '탈 사람'),
      make('p', { class: 'soft small', style: 'margin: 8px 0' }, '지어낸 이름을 로마자로 적어 주세요. 진짜 이름이나 전화번호는 적지 않아도 됩니다.'),
      form]);
}

function items(quote) {
  const sums = {};
  quote.items.forEach(i => { const code = i.kind === 'FARE' ? 'FARE' : i.code; sums[code] = (sums[code] ?? 0) + i.amount; });
  return sums;
}

function goBack() {
  const { flight } = chosen[0];
  returning = true;
  Object.assign(wanted, { origin: flight.destination, destination: flight.origin, date: [dayAfter(DAYS - 1), addDays(flight.departureAt, 2)].sort()[0] });
  refresh();
  find('#search').scrollIntoView({ block: 'center' });
}

const addDays = (iso, days) => { const d = new Date(iso.slice(0, 10) + 'T00:00:00Z'); d.setUTCDate(d.getUTCDate() + days); return d.toISOString().slice(0, 10); };

/** 다른 편이나 사람 수를 골라 칸을 다시 그려도, 적어 둔 것은 남긴다. */
const typed = {};
find('#chosen').addEventListener('input', event => { typed[event.target.name] = event.target.value; });

function field(label, values) {
  return make('label', { class: 'field' }, make('span', {}, label), make('input', { ...values, value: typed[values.name] }));
}

function person([type, i]) {
  const young = type !== 'ADULT';
  return make('div', { class: 'person' }, make('b', {}, TYPE[type]),
    field('성', { name: `${type}${i}last`, required: true, pattern: '[A-Za-z]{1,40}', autocomplete: 'off', placeholder: 'HONG', title: '로마자로 적어 주세요' }),
    field('이름', { name: `${type}${i}first`, required: true, pattern: '[A-Za-z ]{1,40}', autocomplete: 'off', placeholder: 'GILDONG', title: '로마자로 적어 주세요' }),
    young && field('생일', { name: `${type}${i}birth`, type: 'date', required: true }));
}

const key = keys();

async function book(form, segments, total, waiting) {
  const data = new FormData(form);
  let adult = 0;
  const passengers = people().map(([type, i]) => ({
    type, lastName: data.get(`${type}${i}last`).trim(), firstName: data.get(`${type}${i}first`).trim(), birthDate: data.get(`${type}${i}birth`) || null,
    associatedAdult: type === 'HELD_INFANT' ? ++adult : null,   // 어른이 늘 앞에 있으므로 유아는 앞 어른부터 한 명씩 맡긴다
  }));
  try {
    const wish = { segments, passengers, contactPhone: data.get('phone'), expectedTotal: total, waitlist: waiting };
    const pnr = await api('POST', '/pnrs', wish, key(wish));
    remember(pnr.locator, passengers[0].lastName);
  } catch (error) {
    // 같은 요청을 다시 보내도 결과는 같다. 목록을 지금 좌석으로 고쳐서 다른 편이나 대기를 고르게 한다.
    // 검색은 1초까지 낡을 수 있으므로, 거절당한 까닭이 목록에도 보이도록 1초 뒤에 다시 찾는다.
    if (!CHANGED.includes(error.code)) throw error;
    await new Promise(done => setTimeout(done, 1000));
    const [{ flight }] = chosen;
    returning = false;
    Object.assign(wanted, { origin: flight.origin, destination: flight.destination, date: flight.departureAt.slice(0, 10) });
    await refresh();
    throw Object.assign(new Error(`${error.message} 위의 목록을 지금 상태로 고쳤으니 ${chosen.length > 1 ? '가는 편부터 ' : ''}다시 골라 주세요.`), { code: error.code });
  }
  location.href = '/trip.html';
}

/** 고르는 사이에 좌석이나 값이 달라졌다는 답. */
const CHANGED = ['NO_SEATS', 'SEATS_AVAILABLE', 'PRICE_CHANGED', 'SALES_CLOSED'];

find('#young').addEventListener('click', () => { young = true; sentence(); });

api('GET', '/fare-rules').then(answer => { conditions = answer; return refresh(); });
