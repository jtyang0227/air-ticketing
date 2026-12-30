import { AIRPORT, api, clock, dayName, fill, find, later, make, press } from './common.js';
import { qrImage } from './qr.js';
import { chooser, legend, sitting } from './seatmap.js';

/** 이 구간에서 살아 있는 쿠폰. 승객 번호로 찾는다. */
export function coupons(trip, segment) {
  return Object.fromEntries(trip.tickets.filter(t => t.status === 'ISSUED').map(t => [t.passengerNo, t.coupons.find(c => c.segmentNo === segment.segmentNo)]).filter(([, c]) => c));
}

const when = iso => new Date(iso + '+09:00');
export const opened = segment => when(segment.checkInFrom) <= Date.now();
const closed = segment => when(segment.checkInUntil) < Date.now();
const name = p => `${p.lastName} ${p.firstName}`;

/** 탑승 수속을 여는 24시간 전부터 비행기가 떠날 때까지 구간마다 보여 준다. */
export async function boarding(trip, owner, show) {
  if (trip.status !== 'TICKETED') return [];
  return Promise.all(trip.segments.filter(s => !s.cancelled && opened(s) && when(later(s.departureAt, s.delayMinutes)) > Date.now()).map(async segment => {
    const box = make('section', { id: `boarding${segment.segmentNo}` });
    await draw(box, trip, owner, segment, show).catch(error => fill(box, make('p', { class: 'error' }, error.message)));
    return box;
  }));
}

/** 수속을 하거나 물린 뒤에 자판이 갈 제목. */
const title = segment => () => find(`#boarding${segment.segmentNo} h2`);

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

/** 이 구간에 미리 산 자리. 승객 번호로 찾는다. */
const boughtSeats = (trip, segment) => new Map(trip.extras.filter(e => e.kind === 'SEAT' && e.segmentNo === segment.segmentNo).map(e => [e.passengerNo, e.seatNo]));

async function picker(box, trip, owner, segment, show) {
  const given = coupons(trip, segment), bought = boughtSeats(trip, segment);
  const people = sitting(trip);
  const old = people.map(p => given[p.no]?.seatNo).filter(Boolean);
  const chosen = new Map(people.map(p => [p.no, bought.get(p.no) ?? given[p.no]?.seatNo ?? null]));
  const rest = make('p', { class: 'small soft', style: 'margin-top: 12px' });
  const board = await chooser({
    name: `who-${segment.segmentNo}`, read: () => api('GET', `${path(trip, segment, 'seats')}?${mine(owner)}`), people, chosen, fixed: new Set(bought.keys()), ours: old,
    changed: () => { rest.textContent = people.every(p => chosen.get(p.no)) ? '' : people.length > 1 ? '고르지 않은 사람은 가까이 앉게 정해 드립니다.' : '고르지 않으면 정해 드립니다.'; },
  });
  const problem = make('p', { class: 'error', role: 'alert' });
  const button = make('button', { type: 'button', class: 'button', onclick: () => press(button, problem, async () => {
    try {
      await show(await api('POST', path(trip, segment, 'check-in'), { lastName: owner, helpsAtExit: board.helps(), seats: people.map(p => ({ passengerNo: p.no, seatNo: chosen.get(p.no) })) }));
    } catch (error) {
      if (error.code === 'SEAT_TAKEN') await board.look();
      throw error;
    }
  }, title(segment)) }, old.length ? '이 자리로 바꾸기' : '탑승권 받기');
  return [make('p', {}, `${dayName(segment.checkInUntil)} ${clock(segment.checkInUntil)}까지 할 수 있습니다. ${bought.size === people.length ? '미리 산 자리로 탑승권이 나옵니다.' : '앉을 자리를 고르면 탑승권이 나옵니다.'}`),
    make('div', { class: 'seating' }, board.list, make('div', {}, board.map, legend(['free', '빈자리'], ['taken', '다른 손님'], ['mine', '고른 자리'])),
      make('div', {}, board.consent, rest, make('div', { class: 'actions' }, button,
        old.length > 0 && make('button', { type: 'button', class: 'link', onclick: event => press(event.currentTarget, problem, () => draw(box, trip, owner, segment, show)) }, '그대로 두기')), problem))];
}

// ---------- 탑승권 ----------

async function passes(box, trip, owner, segment, show) {
  const found = await api('GET', `${path(trip, segment, 'passes')}?${mine(owner)}`);
  const status = coupons(trip, segment);
  const leaves = later(segment.departureAt, segment.delayMinutes);
  const problem = make('p', { class: 'error', role: 'alert' });
  const undo = make('button', { type: 'button', class: 'link', onclick: () => press(undo, problem, async () => show(await api('POST', path(trip, segment, 'check-in/undo'), { lastName: owner })), title(segment)) }, '수속 취소');
  const change = make('button', { type: 'button', class: 'link', onclick: () => press(change, problem, async () => fill(box, box.firstChild, await picker(box, trip, owner, segment, show))) }, '자리 바꾸기');
  const movable = boughtSeats(trip, segment).size < sitting(trip).length;   // 미리 산 자리는 바꾸지 않는다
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
  })), free && make('div', { class: 'actions' }, movable && change, undo, problem)];
}

/** 탑승권을 읽는 기계 없이 탑승구 화면을 연습할 때 쓴다. */
function copy(code) {
  const button = make('button', { type: 'button', class: 'link small', onclick: async () => {
    await navigator.clipboard.writeText(code);
    button.textContent = '복사했습니다';
  } }, '탑승권 글자 복사');
  return button;
}
