import { AIRPORT, STATUS, TYPE, api, clock, dayName, fill, find, header, later, left, make, press, sub } from './common.js';

const staff = await header();
const flies = staff.on('FLIGHT'), sells = staff.on('SALES'), counsels = staff.on('COUNSEL');

const flightId = Number(new URLSearchParams(location.search).get('flight'));
const sum = (list, of) => list.reduce((total, x) => total + of(x), 0);
let sheet;

const plan = c => ({ bookingClass: c.bookingClass, capacity: c.capacity, amount: c.amount });
const gone = f => new Date(later(f.departureAt, f.delayMinutes) + '+09:00') <= Date.now();

function head() {
  const f = sheet.flight;
  const booked = sum(sheet.classes, c => c.booked);
  const late = !f.cancelled && f.delayMinutes > 0 && `${left(f.delayMinutes * 60)} 늦게 ${clock(later(f.departureAt, f.delayMinutes))}에 떠납니다. `;
  document.title = `${f.flightNo} 좌석과 승객 - ZX항공 직원`;
  fill(find('#head'), make('h1', { class: 'num' }, `${dayName(f.departureAt)} ${clock(f.departureAt)} ${f.flightNo}`),
    make('p', { class: 'lead' }, `${AIRPORT[f.origin]}에서 ${AIRPORT[f.destination]}로 가는 편입니다. `, late, `비행기는 ${sheet.aircraft}, ${sheet.seats}석입니다. `, f.cancelled ? '결항됐습니다. ' : `${booked}석이 나갔습니다. `,
      flies && make('a', { href: `gate.html?flight=${flightId}` }, '탑승구 열기')));
}

/** 등급마다 몇 석을 얼마에 팔지. 모두 더해 비행기 좌석보다 많으면 누를 수 없다. */
function classes(said = '') {
  const f = sheet.flight;
  const fixed = !sells || f.cancelled || gone(f);
  const before = sheet.classes.map(plan);
  const problem = make('p', { class: 'error', role: 'alert' });
  const note = make('p', { class: 'soft', role: 'status', style: 'margin-top: 12px' }, said);
  const button = make('button', { class: 'button' }, '이대로 바꾸기');
  const box = (name, c, value, more) => make('input', { type: 'number', name: name + c.bookingClass, value, required: true, 'aria-label': `${c.brand} ${name === 'amount' ? '운임' : '좌석'}`, ...more });
  const left = Object.fromEntries(sheet.classes.map(c => [c.bookingClass, make('td', { class: 'right' }, `${c.left}석`)]));
  const total = make('td', { class: 'right' }, `${sum(sheet.classes, c => c.capacity)}석`);
  const line = c => make('tr', {}, make('td', {}, c.brand, sub(c.bookingClass)),
    make('td', { class: 'right' }, fixed ? `${c.capacity}석` : box('capacity', c, c.capacity, { min: c.booked, max: sheet.seats })),
    make('td', { class: 'right' }, `${c.booked}석`, c.waiting > 0 && sub(`대기 ${c.waiting}석`)), left[c.bookingClass],
    make('td', { class: 'right' }, fixed ? `${c.amount.toLocaleString('ko-KR')}원` : box('amount', c, c.amount, { min: 1000, max: 1000000, step: 100 })));
  const form = make('form', { onsubmit: event => {
    event.preventDefault();
    press(button, problem, async () => {
      let said = '바꿨습니다. 다음 손님부터 이 좌석과 운임으로 팝니다. 이미 산 항공권의 값은 그대로입니다.';
      try {
        sheet = await api('POST', `/desk/flights/${flightId}/classes`, { before, after: wanted() });
      } catch (error) {
        if (error.code !== 'SHEET_CHANGED') throw error;
        sheet = await api('GET', `/desk/flights/${flightId}`);
        said = error.message;   // 다른 직원이 먼저 바꾼 값을 보여 주고 다시 고르게 한다
      }
      head();
      classes(said);
      await people();   // 대기하던 손님이 자리를 받았을 수 있다
    });
  } });
  const wanted = () => sheet.classes.map(c => ({ bookingClass: c.bookingClass, capacity: Number(form.elements['capacity' + c.bookingClass].value), amount: Number(form.elements['amount' + c.bookingClass].value) }));
  const count = () => {
    const now = wanted(), seats = sum(now, c => c.capacity);
    now.forEach((c, i) => { left[c.bookingClass].textContent = `${Math.max(0, c.capacity - sheet.classes[i].booked)}석`; });
    total.textContent = `${seats}석`;
    button.disabled = seats > sheet.seats;
    note.textContent = seats === sheet.seats ? '' : `비행기 좌석은 ${sheet.seats}석입니다. ${seats > sheet.seats ? `${seats - sheet.seats}석을 줄여 주세요.` : `${sheet.seats - seats}석은 팔지 않습니다.`}`;
  };
  form.addEventListener('input', count);
  form.append(make('div', { class: 'scroll' }, make('table', { class: 'plan' },
    make('thead', {}, make('tr', {}, ['등급', '팔 좌석', '나감', '남음', '어른 운임'].map((t, i) => make('th', { class: i ? 'right' : null }, t)))),
    make('tbody', {}, sheet.classes.map(line)),
    make('tfoot', {}, make('tr', {}, make('td', {}, '모두'), total, make('td', { class: 'right' }, `${sum(sheet.classes, c => c.booked)}석`), make('td'), make('td'))))),
  note, fixed ? '' : make('div', { class: 'actions', style: 'margin-top: 16px' }, button, problem));
  fill(find('#classes'), make('h2', {}, '좌석과 운임'), form);
}

async function people() {
  if (!flies) return;
  const list = await api('GET', `/desk/flights/${flightId}/passengers`);
  const going = list.filter(p => p.status !== 'WAITLISTED');
  const types = Object.entries(TYPE).map(([type, name]) => [name, going.filter(p => p.type === type).length]).filter(([, n]) => n).map(([name, n]) => `${name} ${n}명`).join(', ');
  const seated = going.filter(p => p.seatNo).length, boarded = going.filter(p => p.seatNo && p.boarded).length;
  const state = p => p.boarded ? '탑승함' : p.seatNo ? '탑승 수속함' : STATUS[p.status];
  fill(find('#people'), make('h2', {}, '승객 명단'), list.length ? [
    make('p', { class: 'soft' }, going.length ? `${types}입니다. ${seated ? `${seated}명이 탑승 수속을 했고 ${boarded}명이 탔습니다.` : '아직 탑승 수속을 한 손님은 없습니다.'}` : '대기하는 손님만 있습니다.'),
    make('div', { class: 'scroll' }, make('table', { style: 'margin-top: 12px' },
      make('thead', {}, make('tr', {}, ['이름', '예약번호', '등급', '자리', '수하물', '상태'].map(t => make('th', {}, t)))),
      make('tbody', {}, list.map(p => make('tr', {}, make('td', {}, p.name, p.type !== 'ADULT' && sub(TYPE[p.type])), make('td', { class: 'num' }, counsels ? make('a', { href: `desk-find.html?q=${p.locator}` }, p.locator) : p.locator, sub(make('span', { class: 'whole' }, p.phone))),
        make('td', {}, p.bookingClass), make('td', { class: 'num' }, p.seatNo ?? p.boughtSeat ?? '', !p.seatNo && p.boughtSeat && sub('미리 삼')), make('td', { class: 'num' }, p.bagKg > 0 && `${p.bagKg}kg`), make('td', {}, state(p)))))))]
    : make('p', { class: 'soft' }, '아직 손님이 없습니다.'));
}

async function load() {
  sheet = await api('GET', `/desk/flights/${flightId}`);
  head();
  classes();
  await people();
}

// 편을 고르지 않고 주소만 열면 갈 곳을 알려 준다
if (flightId) load().catch(error => fill(find('#head'), make('p', { class: 'error' }, error.message)));
else fill(find('#head'), make('h1', {}, '좌석과 승객'), make('p', { class: 'lead' }, '어느 편인지 정해지지 않았습니다. ', make('a', { href: 'desk.html' }, '운항'), '에서 편 번호를 누르면 열립니다.'));
