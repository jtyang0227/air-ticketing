import { AIRPORT, api, clock, dayName, fill, later, make, press } from './common.js';
import { qrImage } from './qr.js';
import { legend, place, rowOf, seatMap } from './seatmap.js';

/** 이 구간에서 살아 있는 쿠폰. 승객 번호로 찾는다. */
export function coupons(trip, segment) {
  return Object.fromEntries(trip.tickets.filter(t => t.status === 'ISSUED').map(t => [t.passengerNo, t.coupons.find(c => c.segmentNo === segment.segmentNo)]).filter(([, c]) => c));
}

const when = iso => new Date(iso + '+09:00');
export const opened = segment => when(segment.checkInFrom) <= Date.now();
const closed = segment => when(segment.checkInUntil) < Date.now();
const name = p => `${p.lastName} ${p.firstName}`;

/** 탑승 수속을 여는 24시간 전부터 비행기가 떠날 때까지 구간마다 보여 준다. */
export function boarding(trip, owner, show) {
  if (trip.status !== 'TICKETED') return [];
  return trip.segments.filter(s => !s.cancelled && opened(s) && when(later(s.departureAt, s.delayMinutes)) > Date.now()).map(segment => {
    const box = make('section');
    draw(box, trip, owner, segment, show).catch(error => fill(box, make('p', { class: 'error' }, error.message)));
    return box;
  });
}

async function draw(box, trip, owner, segment, show) {
  const seated = Object.values(coupons(trip, segment)).some(c => c.seatNo);
  const route = trip.segments.length > 1 ? `, ${AIRPORT[segment.origin]}에서 ${AIRPORT[segment.destination]}` : '';
  if (seated) fill(box, make('h2', {}, `탑승권${route}`), await passes(box, trip, owner, segment, show));
  else if (closed(segment)) fill(box, make('h2', {}, `탑승 수속${route}`), make('p', {}, `${clock(segment.checkInUntil)}에 탑승 수속을 닫았습니다. 이 편에는 탈 수 없습니다.`));
  else fill(box, make('h2', {}, `탑승 수속${route}`), await picker(box, trip, owner, segment, show));
}

const path = (trip, segment, what) => `/pnrs/${trip.locator}/segments/${segment.segmentNo}/${what}`;
const mine = owner => `lastName=${encodeURIComponent(owner)}`;

// ---------- 자리 고르기 ----------

async function picker(box, trip, owner, segment, show) {
  const read = () => api('GET', `${path(trip, segment, 'seats')}?${mine(owner)}`);
  let seats = await read();
  const given = coupons(trip, segment);
  const people = trip.passengers.filter(p => p.type !== 'HELD_INFANT');
  const infant = p => trip.passengers.find(i => i.associatedAdultNo === p.passengerNo);
  const old = new Set(people.map(p => given[p.passengerNo]?.seatNo).filter(Boolean));
  const chosen = new Map(people.map(p => [p.passengerNo, given[p.passengerNo]?.seatNo ?? null]));
  let who = people[0];

  const taken = no => seats.taken.includes(no) && !old.has(no);
  const owns = no => people.find(p => chosen.get(p.passengerNo) === no);
  const { map, update } = seatMap(seats, no => {
    const person = owns(no);
    if (person) return { kind: 'mine', says: name(person), open: true };
    if (taken(no)) return { kind: 'taken', says: '다른 손님' };
    if (rowOf(no) === seats.exitRow && (who.type !== 'ADULT' || infant(who))) return { kind: 'closed', says: '비상구 옆이라 이 손님은 앉을 수 없음' };
    return { kind: 'free', says: rowOf(no) === seats.exitRow ? '비상구 옆' : '', open: true };
  }, no => {
    const person = owns(no);
    if (person) {   // 다시 누르면 자리에서 일어난다
      chosen.set(person.passengerNo, null);
      who = person;
    } else {
      chosen.set(who.passengerNo, no);
      who = people.find(p => !chosen.get(p.passengerNo)) ?? who;
    }
    refresh();
  });

  const list = make('fieldset', { class: 'cards' });
  const helps = make('input', { type: 'checkbox' });
  const consent = make('label', { class: 'check' }, helps, '비상구 옆에 앉는 사람은 비상시에 승무원을 돕겠습니다. 유아를 안지 않은 15세 이상만 앉을 수 있습니다.');
  const problem = make('p', { class: 'error', role: 'alert' });
  const rest = make('p', { class: 'small soft', style: 'margin-top: 12px' });
  const button = make('button', { type: 'button', class: 'button', onclick: () => press(button, problem, async () => {
    try {
      await show(await api('POST', path(trip, segment, 'check-in'), { lastName: owner, helpsAtExit: helps.checked, seats: people.map(p => ({ passengerNo: p.passengerNo, seatNo: chosen.get(p.passengerNo) })) }));
    } catch (error) {
      if (error.code === 'SEAT_TAKEN') await look();
      throw error;
    }
  }) }, old.size ? '이 자리로 바꾸기' : '탑승권 받기');

  function refresh() {
    fill(list, make('legend', {}, people.length > 1 ? '누구의 자리를 고를까요' : '앉을 자리'), people.map(p => {
      const seat = chosen.get(p.passengerNo);
      const about = [seat ? `${seat} ${place(seat)}` : '아직 고르지 않음', infant(p) && `유아 ${name(infant(p))} 안고 탐`].filter(Boolean).join(', ');
      return make('label', {}, people.length > 1 && make('input', { type: 'radio', name: `who-${segment.segmentNo}`, checked: p === who, onchange: () => { who = p; update(); } }), make('span', {}, name(p), make('small', { class: seat ? null : 'soft' }, about)));
    }));
    consent.hidden = !people.some(p => rowOf(chosen.get(p.passengerNo) ?? '') === seats.exitRow);
    rest.textContent = people.every(p => chosen.get(p.passengerNo)) ? '' : people.length > 1 ? '고르지 않은 사람은 가까이 앉게 정해 드립니다.' : '고르지 않으면 정해 드립니다.';
    update();
  }

  /** 고르는 사이에 다른 손님이 앉은 자리를 다시 읽는다. */
  async function look() {
    seats = await read();
    people.filter(p => taken(chosen.get(p.passengerNo))).forEach(p => chosen.set(p.passengerNo, null));
    refresh();
  }
  const timer = setInterval(() => box.isConnected && map.isConnected ? look().catch(() => {}) : clearInterval(timer), 5000);

  refresh();
  return [make('p', {}, `${dayName(segment.checkInUntil)} ${clock(segment.checkInUntil)}까지 할 수 있습니다. 앉을 자리를 고르면 탑승권이 나옵니다.`),
    make('div', { class: 'seating' }, list, make('div', {}, map, legend(['free', '빈자리'], ['taken', '다른 손님'], ['mine', '고른 자리'])),
      make('div', {}, consent, rest, make('div', { class: 'actions' }, button,
        old.size > 0 && make('button', { type: 'button', class: 'link', onclick: event => press(event.currentTarget, problem, () => draw(box, trip, owner, segment, show)) }, '그대로 두기')), problem))];
}

// ---------- 탑승권 ----------

async function passes(box, trip, owner, segment, show) {
  const found = await api('GET', `${path(trip, segment, 'passes')}?${mine(owner)}`);
  const status = coupons(trip, segment);
  const leaves = later(segment.departureAt, segment.delayMinutes);
  const problem = make('p', { class: 'error', role: 'alert' });
  const undo = make('button', { type: 'button', class: 'link', onclick: () => press(undo, problem, async () => show(await api('POST', path(trip, segment, 'check-in/undo'), { lastName: owner }))) }, '수속 취소');
  const change = make('button', { type: 'button', class: 'link', onclick: () => press(change, problem, async () => fill(box, box.firstChild, await picker(box, trip, owner, segment, show))) }, '자리 바꾸기');
  const free = !closed(segment) && Object.values(status).every(c => c.status === 'CKIN');
  return [make('div', { class: 'passes' }, found.map(pass => {
    const person = trip.passengers.find(p => p.passengerNo === pass.passengerNo);
    const infant = trip.passengers.find(p => p.associatedAdultNo === pass.passengerNo);
    return make('article', { class: 'pass' }, qrImage(pass.code, `${name(person)}의 탑승권 QR 코드`), make('div', {},
      make('p', { class: 'now num' }, make('b', {}, pass.seatNo)),
      make('p', {}, make('b', {}, name(person)), infant && `, 유아 ${name(infant)}`),
      make('p', { class: 'num' }, `${segment.flightNo} ${AIRPORT[segment.origin]}에서 ${AIRPORT[segment.destination]}, ${clock(leaves)} 출발`),
      make('p', { class: 'small soft num' }, status[pass.passengerNo].status === 'CKIN' ? `수속 순번 ${pass.sequenceNo}. 탑승은 ${clock(later(leaves, -10))}에 마감합니다.` : '탑승했습니다.'),
      copy(pass.code)));
  })), free && make('div', { class: 'actions' }, change, undo, problem)];
}

/** 탑승권을 읽는 기계 없이 탑승구 화면을 연습할 때 쓴다. */
function copy(code) {
  const button = make('button', { type: 'button', class: 'link small', onclick: async () => {
    await navigator.clipboard.writeText(code);
    button.textContent = '복사했습니다';
  } }, '탑승권 글자 복사');
  return button;
}
