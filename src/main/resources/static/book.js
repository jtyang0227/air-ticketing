import { AIRPORT, ITEM, TYPE, api, clock, dayAfter, dayName, fill, find, header, keys, later, left, make, press, remember, sub, won } from './common.js';

header();
addEventListener('pageshow', event => { if (event.persisted) location.reload(); });   // 뒤로 눌러 돌아오면 좌석과 값이 낡았다

const DAYS = 30;                       // 시간표는 30일 치만 연다
const OPENS = 6 * 60, CLOSES = 22 * 60;  // 시간 자의 양쪽 끝
const [first, last] = [dayAfter(0), dayAfter(DAYS - 1)];
const LEG = { out: { day: '가는 날', flight: '가는 편' }, back: { day: '오는 날', flight: '오는 편' } };
const wanted = { origin: 'GMP', destination: 'CJU', round: true, out: dayAfter(7), back: dayAfter(9), ADULT: 1, CHILD: 0, HELD_INFANT: 0 };
const chosen = {};                     // 고른 편. 가는 편은 out, 오는 편은 back에 둔다
let view, conditions;                  // 방금 읽은 값과 항공편, 운임 조건
let young = false;                     // 어린이와 유아 칸을 열었는지
let asked = 0, counted = 0;            // 늦게 온 옛 답을 버리기 위한 번호

const legs = () => wanted.round ? ['out', 'back'] : ['out'];
const ends = leg => leg === 'out' ? [wanted.origin, wanted.destination] : [wanted.destination, wanted.origin];
const route = leg => ends(leg).map(airport => AIRPORT[airport]).join('에서 ');
const seats = () => wanted.ADULT + wanted.CHILD;
/** 탈 사람마다 유형과, 그 유형에서 몇 번째인지. */
const people = () => ['ADULT', 'CHILD', 'HELD_INFANT'].flatMap(type => Array.from({ length: wanted[type] }, (_, i) => [type, i]));
const addDays = (date, days) => { const d = new Date(date + 'T00:00:00Z'); d.setUTCDate(d.getUTCDate() + days); return d.toISOString().slice(0, 10); };
const between = (from, to) => (new Date(to) - new Date(from)) / 86400000;
const after = (date, nights) => [addDays(date, nights), last].sort()[0];   // 시간표의 끝을 넘지 않는다
const calm = () => matchMedia('(prefers-reduced-motion: reduce)').matches;
const goTo = node => node?.scrollIntoView({ behavior: calm() ? 'auto' : 'smooth', block: 'start' });

/** 다시 그려도 자판이 가리키던 곳을 잃지 않는다. data-key가 같은 새 요소로 옮겨 준다. */
function redraw(target, ...children) {
  const key = target.contains(document.activeElement) && document.activeElement.dataset.key;
  fill(target, ...children);
  if (key) find(`[data-key="${key}"]`, target)?.focus({ preventScroll: true });
}

// ---------- 문장으로 된 검색 ----------

function choice(label, options, value, change) {
  const box = make('select', { 'aria-label': label, 'data-key': label, onchange: () => change(box.value) },
    options.map(([key, name]) => make('option', { value: key, selected: String(key) === String(value) }, name)));
  return box;
}

function sentence() {
  const airports = Object.entries(AIRPORT);
  const count = (type, from, to) => choice(TYPE[type], Array.from({ length: to - from + 1 }, (_, i) => [from + i, `${TYPE[type]} ${from + i}명`]),
    wanted[type], value => { wanted[type] = Number(value); refresh(); });
  const airport = (name, label) => choice(label, airports, wanted[name], value => {
    const other = name === 'origin' ? 'destination' : 'origin';
    if (wanted[other] === value) wanted[other] = wanted[name];
    wanted[name] = value;
    // 제주를 오가는 노선만 있다.
    if (wanted.origin !== 'CJU' && wanted.destination !== 'CJU') wanted[other] = 'CJU';
    refresh();
  });
  const date = leg => choice(LEG[leg].day, Array.from({ length: DAYS }, (_, i) => dayAfter(i)).filter(d => leg === 'out' || d >= wanted.out).map(d => [d, dayName(d)]),
    wanted[leg], value => pickDay(leg, value));
  const part = (...words) => [make('span', { class: 'part' }, ...words), ' '];
  redraw(find('#search'),
    part(airport('origin', '출발'), '에서 ', airport('destination', '도착'), '로 ',
      choice('왕복이나 편도', [['round', '왕복'], ['one', '편도']], wanted.round ? 'round' : 'one', value => { wanted.round = value === 'round'; refresh(); }), ','),
    part(count('ADULT', 1, 9), young && ','), young && [part(count('CHILD', 0, 8), ','), part(count('HELD_INFANT', 0, 9))],
    make('br'),
    part(LEG.out.day, ' ', date('out'), wanted.round && ','), wanted.round && part(LEG.back.day, ' ', date('back')));
  find('#young').hidden = young;
}

/** 가는 날을 오는 날보다 뒤로 옮기면 오는 날도 같은 기간만큼 뒤로 옮긴다. */
function pickDay(leg, date) {
  const nights = between(wanted.out, wanted.back);
  wanted[leg] = date;
  if (wanted.back < wanted.out) wanted.back = after(date, nights);
  refresh();
}

// ---------- 값과 항공편 읽기 ----------

async function refresh() {
  const mine = ++asked;
  find('#changed').textContent = '';
  sentence();
  const read = (path, leg, rest) => { const [origin, destination] = ends(leg); return api('GET', `${path}?origin=${origin}&destination=${destination}&${rest}`); };
  const found = {};
  try {
    await Promise.all(legs().map(async leg => {
      const [days, flights] = await Promise.all([read('/fares/calendar', leg, `from=${first}&days=${DAYS}`), read('/flights', leg, `date=${wanted[leg]}&seats=${seats()}`)]);
      const lowest = new Map();
      days.forEach(d => { if (!lowest.has(d.date)) lowest.set(d.date, d.total); });   // 싼 등급부터 온다
      found[leg] = { lowest, flights };
    }));
  } catch (error) {
    if (mine === asked) fill(find('#day'), make('section', {}, make('p', { class: 'error' }, error.message)));
    return;
  }
  if (mine !== asked) return;
  view = found;
  // 날짜나 노선이 바뀌어 목록에 없는 편은 고른 것에서 뺀다. 그대로 있는 편은 남은 좌석을 새로 읽은 것으로 고친다.
  for (const leg of Object.keys(chosen)) {
    const flight = view[leg]?.flights.find(f => f.flightId === chosen[leg].flight.flightId);
    const open = flight?.classes.find(c => c.bookingClass === chosen[leg].kind.bookingClass);
    if (open) Object.assign(chosen[leg], { flight, open });
    else delete chosen[leg];
  }
  month();
  day();
  await summary();
}

// ---------- 날마다 가장 싼 값 ----------

/** 날짜 줄을 사이에 두고 가는 날의 값은 위로, 오는 날의 값은 아래로 그린다. 그래서 어느 줄을 누르는지로 두 날을 가려 고른다. */
function month() {
  const box = find('#month');
  const sum = legs().reduce((total, leg) => total + (view[leg].lowest.get(wanted[leg]) ?? NaN), 0);
  find('#month-title').textContent = Number.isNaN(sum) ? `고른 ${wanted.round ? '날들' : '날'}에는 남은 좌석이 없습니다` : `어른 한 명 ${wanted.round ? '왕복' : '편도'} ${won(sum)}부터`;
  find('#month-note').textContent = '막대는 날마다 가장 싼 편도 값입니다.';
  for (const leg of ['out', 'back']) {
    find(`#${leg}-name`).textContent = legs().includes(leg) ? `${LEG[leg].day} 고르기, ${route(leg)}` : '';
  }
  // 막대는 0원에서 시작하고 두 방향이 같은 자를 쓴다. 그러지 않으면 값 차이가 실제보다 커 보인다.
  const most = Math.max(1, ...legs().flatMap(leg => [...view[leg].lowest.values()]));
  redraw(box, legs().map(leg => bars(leg, most)));
  const day = find('[aria-pressed="true"]', box);
  const hidden = day.offsetLeft < box.scrollLeft || day.offsetLeft + day.offsetWidth > box.scrollLeft + box.clientWidth;
  if (hidden) box.scrollLeft = day.offsetLeft - day.offsetWidth;   // 좁은 화면에서는 옆으로 밀어 본다
}

function bars(leg, most) {
  const { lowest } = view[leg];
  // 줄의 높이는 가장 긴 막대와 그 바깥의 값 한 줄, 그리고 가는 날 쪽에만 있는 날짜 한 줄을 더한 것이다.
  const height = Math.round(Math.max(0, ...lowest.values()) / most * 104) + (leg === 'out' ? 50 : 26);
  const box = make('div', { class: `month ${leg}`, role: 'group', 'aria-label': `${LEG[leg].day}, ${route(leg)}`, style: `height: ${height}px` });
  const open = date => leg === 'out' || date >= wanted.out;
  const least = Math.min(...[...lowest].filter(([date]) => open(date)).map(([, total]) => total));
  const cheapest = [...lowest].find(([date, total]) => open(date) && total === least)?.[0];
  const tall = date => lowest.has(date) ? Math.round(lowest.get(date) / most * 104) : 0;
  // 값을 적은 글자(56px)는 막대보다 넓어 옆 막대까지 걸친다. 걸치는 막대 가운데 가장 긴 것보다 바깥에 적는다.
  const wide = Math.max(find('#month').clientWidth - 48, WIDE) / DAYS;
  const reach = Math.ceil(28 / wide - 0.5);
  const beyond = i => Math.max(...Array.from({ length: 2 * reach + 1 }, (_, n) => tall(dayAfter(i - reach + n))));
  // 가장 싼 날의 값도 적는다. 고른 날과 가까워 두 글자가 겹치면 고른 날만 적는다.
  const both = !lowest.has(wanted[leg]) || !cheapest || Math.abs(between(cheapest, wanted[leg])) * wide > 60;
  const move = (from, step) => { let to = from; do to = step < 0 ? to.previousElementSibling : to.nextElementSibling; while (to?.disabled); to?.focus(); };
  fill(box, Array.from({ length: DAYS }, (_, i) => {
    const date = dayAfter(i);
    const total = lowest.get(date);
    const [, m, d] = date.split('-').map(Number);
    const pressed = date === wanted[leg];
    const price = total && (pressed || (date === cheapest && both)) && make('em', { style: `${leg === 'out' ? 'bottom' : 'top'}: ${beyond(i) + (leg === 'out' ? 28 : 3)}px` }, won(total));
    const bar = total && make('i', { style: `height: ${tall(date)}px` });
    const within = wanted.round && date >= wanted.out && date <= wanted.back;
    const number = leg === 'out' && make('span', { class: within ? (date === wanted.back ? 'within end' : 'within') : null }, i === 0 || d === 1 ? `${m}/${d}` : d);
    return make('button', {
      type: 'button', class: new Date(date + 'T00:00:00').getDay() === 0 ? 'rest' : null, 'data-key': leg + date,
      'aria-pressed': String(pressed), tabindex: pressed ? 0 : -1, disabled: !open(date),
      'aria-label': `${LEG[leg].day} ${dayName(date)}, ${total ? `${won(total)}부터` : '남은 좌석 없음'}`, title: `${dayName(date)} ${total ? `${won(total)}부터` : '남은 좌석 없음'}`,
      onclick: () => pickDay(leg, date),
      onkeydown: event => { const step = { ArrowLeft: -1, ArrowRight: 1 }[event.key]; if (step) { event.preventDefault(); move(event.currentTarget, step); } },
    }, leg === 'out' ? [price, bar, number] : [bar, price]);
  }));
  return box;
}

const WIDE = 1020;   // 좁은 화면에서 막대 줄의 너비. style.css의 .month와 같다

// ---------- 고른 날의 항공편 ----------

const minutes = iso => Number(iso.slice(11, 13)) * 60 + Number(iso.slice(14, 16));
const place = m => Math.min(100, Math.max(0, (m - OPENS) / (CLOSES - OPENS) * 100));
/** 가는 편이 내리기 전에 뜨는 편은 오는 편으로 고를 수 없다. */
const early = (back, out) => later(back.departureAt, back.delayMinutes) <= later(out.arrivalAt, out.delayMinutes);

function day() {
  const kinds = conditions.products;
  const rule = lines => lines.every(l => !l.allowed) ? '안 됨' : lines[0].fee ? `${won(lines[0].fee)}부터` : '무료';
  const head = full => make('div', { class: 'row head' },
    make('div', { class: 'ruler' }, [8, 10, 12, 14, 16, 18, 20].map(h => make('span', { style: `left: ${place(h * 60)}%` }, h + '시'))),
    kinds.map(k => make('div', {}, make('b', {}, k.name), full && make('span', { class: 'soft small' }, `환불 ${rule(k.refund)}`, make('br'), `변경 ${rule(k.change)}`))));
  const ready = legs().filter(leg => view[leg]);   // 편도를 왕복으로 막 바꿨으면 오는 편은 아직 읽는 중이다
  redraw(find('#day'), ready.map(leg => make('section', { 'aria-labelledby': `${leg}-title` },
    make('h2', { id: `${leg}-title` }, `${LEG[leg].flight}, ${dayName(wanted[leg])}`),
    make('div', { class: 'day' }, head(leg === 'out'), view[leg].flights.length ? view[leg].flights.map(f => row(leg, f, kinds))
      : make('p', { class: 'none soft' }, '이날은 살 수 있는 편이 없습니다. 위에서 다른 날을 골라 주세요.')))));
  const [kept, back] = [conditions.surcharges.filter(s => !s.refundable), conditions.surcharges.filter(s => s.refundable)].map(list => list.map(s => s.name));
  find('#terms').textContent = `모두 세금과 수수료를 더한 어른 한 명의 편도 값입니다. 환불과 변경 조건은 운임에 대한 것이고, 타지 않은 편의 ${back.join('와 ')}는 특가라도 돌려드립니다. ${kept.join(', ')}는 돌려드리지 않습니다.`;
  // 막대의 길이는 비행시간이다. 자의 너비에 맞춰 나중에 그린다.
  ready.flatMap(leg => view[leg].flights).forEach((f, i) => {
    const flight = document.querySelectorAll('#day .flight')[i];
    find('i', flight).style.width = (place(minutes(f.arrivalAt)) - place(minutes(f.departureAt))) / 100 * flight.parentElement.clientWidth + 'px';
  });
}

function row(leg, f, kinds) {
  const [from, to] = [place(minutes(f.departureAt)), place(minutes(f.arrivalAt))];
  const late = from > 62;
  return make('div', { class: 'row' },
    make('div', { class: 'track' }, make('div', { class: 'flight num' + (late ? ' late' : ''), style: late ? `right: ${100 - to}%` : `left: ${from}%` },
      make('i'),
      make('p', {}, make('span', {}, make('b', {}, clock(f.departureAt)), ` ${clock(f.arrivalAt)} 도착`)),
      make('p', { class: 'soft small' }, make('span', {}, f.flightNo, f.delayMinutes > 0 && `, ${left(f.delayMinutes * 60)} 늦게 출발`)))),
    kinds.map(k => fare(leg, f, k, f.classes.find(c => c.bookingClass === k.bookingClass))));
}

function fare(leg, flight, kind, open) {
  if (!open) return make('div', { class: 'fare soft', style: 'cursor: default' }, make('span', { class: 'kind small' }, kind.name), '없음');
  const picked = chosen[leg]?.flight.flightId === flight.flightId && chosen[leg].kind.bookingClass === kind.bookingClass;
  const missed = leg === 'back' && chosen.out && early(flight, chosen.out.flight);
  return make('button', { type: 'button', class: 'fare', 'data-key': `${leg}${flight.flightId}${kind.bookingClass}`, 'aria-pressed': String(picked), disabled: missed, title: missed ? '가는 편이 내리기 전에 떠나는 편입니다' : null, onclick: () => choose(leg, flight, kind, open) },
    make('span', { class: 'kind small' }, kind.name),
    make('b', {}, open.total.toLocaleString('ko-KR')),
    make('span', { class: 'soft small' }, missed ? '시간이 안 맞음' : open.waitlist ? `${open.bookableSeats ? open.bookableSeats + '석뿐' : '매진'}, 대기 가능` : open.bookableSeats < 9 ? `${open.bookableSeats}석 남음` : '여유 있음'));
}

// ---------- 고른 편과 탈 사람 ----------

/** 두 편을 어느 쪽부터 골라도 된다. 하나가 남았으면 그 목록으로, 다 골랐으면 합계로 데려간다. */
function choose(leg, flight, kind, open) {
  find('#changed').textContent = '';
  chosen[leg] = { flight, kind, open };
  if (leg === 'out' && chosen.back && early(chosen.back.flight, flight)) delete chosen.back;
  day();
  summary();
  const next = legs().find(l => !chosen[l]);
  goTo(find(next ? `#${next}-title` : '#chosen'));
}

async function summary() {
  const mine = ++counted;
  const box = find('#chosen');
  const picked = legs().filter(leg => chosen[leg]);
  box.hidden = !picked.length;
  if (!picked.length) return;
  const missing = legs().find(leg => !chosen[leg]);
  const waiting = picked.find(leg => chosen[leg].open.waitlist);
  const segments = picked.map(leg => ({ flightId: chosen[leg].flight.flightId, bookingClass: chosen[leg].kind.bookingClass }));
  let quote;
  try {
    quote = await api('POST', '/quotes', { segments, passengers: people().map(([type]) => type) });
  } catch (error) {
    if (mine === counted) fill(box, make('p', { class: 'error' }, error.message));
    return;
  }
  if (mine !== counted) return;
  fill(box,
    make('h2', {}, '고른 편'),
    make('table', { class: 'picked' },
      make('tbody', {}, picked.map(leg => {
        const { flight, kind } = chosen[leg];
        return make('tr', {},
          make('td', { class: 'num' }, wanted.round && sub(LEG[leg].flight), `${dayName(flight.departureAt)} ${clock(flight.departureAt)}`),
          make('td', {}, wanted.round && sub(route(leg)), `${wanted.round ? '' : `${route(leg)}, `}${flight.flightNo} ${kind.name}`),
          make('td', { class: 'right' }, make('button', { type: 'button', class: 'link', onclick: () => { delete chosen[leg]; day(); summary(); } }, '빼기')));
      }),
      Object.entries(items(quote)).map(([code, sum]) => make('tr', {}, make('td', {}, ITEM[code] ?? '운임'), make('td'), make('td', { class: 'right' }, won(sum))))),
      make('tfoot', {}, make('tr', {}, make('td', {}, missing ? `${LEG[picked[0]].flight}만` : wanted.round ? '왕복 모두' : '모두'), make('td'), make('td', { class: 'right' }, won(quote.total))))),
    waiting && wanted.round ? alone(waiting) : missing ? half(missing) : travellers(segments, quote, Boolean(waiting)));
}

/** 왕복인데 아직 한 편만 골랐을 때. */
function half(missing) {
  const picked = missing === 'out' ? 'back' : 'out';
  return make('div', { class: 'actions' },
    make('button', { type: 'button', class: 'button', onclick: () => goTo(find(`#${missing}-title`)) }, `${LEG[missing].flight} 고르기`),
    make('button', { type: 'button', class: 'link', onclick: () => oneWay(picked) }, `${LEG[picked].flight}만 편도로 예약하기`));
}

/** 왕복에서 좌석이 모자란 편을 골랐을 때. 대기는 한 편씩 받는다. */
function alone(leg) {
  return [make('p', { style: 'margin-top: 16px' }, `${LEG[leg].flight}은 지금 좌석이 모자랍니다. 대기는 한 편씩 신청할 수 있으니, 좌석이 남은 편으로 다시 고르거나 이 편만 따로 신청해 주세요.`),
    make('div', { class: 'actions' }, make('button', { type: 'button', class: 'button quiet', onclick: () => oneWay(leg) }, `${LEG[leg].flight}만 대기하기`))];
}

/** 고른 두 편 가운데 하나만 편도로 남긴다. 오는 편을 남기면 출발과 도착이 바뀐다. */
function oneWay(leg) {
  if (leg === 'back') Object.assign(wanted, { origin: wanted.destination, destination: wanted.origin, out: wanted.back, back: after(wanted.back, between(wanted.out, wanted.back)) });
  chosen.out = chosen[leg];
  delete chosen.back;
  wanted.round = false;
  refresh();
}

function travellers(segments, quote, waiting) {
  const message = make('p', { class: 'error', role: 'alert' });
  const button = make('button', { class: 'button' }, waiting ? '대기 신청하기' : `${won(quote.total)}에 좌석 잡기`);
  const form = make('form', { onsubmit: event => { event.preventDefault(); press(button, message, () => book(form, segments, quote.total, waiting)); } },
    people().map(person),
    make('div', { class: 'fields', style: 'max-width: 340px; margin-top: 20px' }, field('연락처', { name: 'phone', required: true, pattern: '[0-9+\\-]{8,20}', autocomplete: 'off', placeholder: '010-0000-0000' })),
    make('div', { class: 'actions' }, button, message));
  return [
    make('p', { class: 'soft small', style: 'margin-top: 12px' }, waiting
      ? '지금은 좌석이 모자란 편입니다. 좌석이 나면 먼저 신청한 순서로 확정하고, 확정된 뒤 2시간 안에 결제하면 됩니다.'
      : `좌석을 잡은 뒤 ${left(quote.ticketingMinutes * 60)} 안에 결제하지 않으면 예약이 저절로 취소됩니다.`),
    !waiting && !wanted.round && make('div', { class: 'actions' }, make('button', { type: 'button', class: 'button quiet', onclick: () => { wanted.round = true; pickDay('out', wanted.out); } }, '오는 편도 고르기')),
    make('h2', { style: 'margin-top: 48px' }, '탈 사람'),
    make('p', { class: 'soft small', style: 'margin: 8px 0' }, '지어낸 이름을 로마자로 적어 주세요. 진짜 이름이나 전화번호는 적지 않아도 됩니다.'),
    form];
}

function items(quote) {
  const sums = {};
  quote.items.forEach(i => { const code = i.kind === 'FARE' ? 'FARE' : i.code; sums[code] = (sums[code] ?? 0) + i.amount; });
  return sums;
}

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
    await refresh();
    find('#changed').textContent = `${error.message} 아래 목록을 지금 상태로 고쳤으니 다시 골라 주세요.`;
    goTo(find('#changed'));
    return;
  }
  location.href = '/trip.html';
}

/** 고르는 사이에 좌석이나 값이 달라졌다는 답. */
const CHANGED = ['NO_SEATS', 'SEATS_AVAILABLE', 'PRICE_CHANGED', 'SALES_CLOSED'];

find('#young').addEventListener('click', () => { young = true; sentence(); });

api('GET', '/fare-rules').then(answer => { conditions = answer; return refresh(); });
