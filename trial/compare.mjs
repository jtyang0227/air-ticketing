// 체험판이 진짜 서버와 같은 답을 하는지 견준다. 같은 요청을 둘에 함께 보내고 상태 코드, 금액, 문구, 항목 이름까지 비교한다.
// 서버를 연습 기능과 함께 켠 다음 이렇게 돌린다:  BASE=http://127.0.0.1:8080 node trial/compare.mjs
// 두 쪽의 좌석은 서로 다르게 팔려 있으므로, 남은 좌석 수와 저절로 정해지는 번호는 종류만 본다.
import { notes } from './air.js';
import { seatsOf } from './cabins.js';
import { readNotes } from './notes.mjs';
import { answer } from './server.js';

notes.push(...readNotes());

const BASE = process.env.BASE ?? 'http://127.0.0.1:8080';
const sleep = ms => new Promise(done => setTimeout(done, ms));

const cookies = new Map();   // 직원의 로그인. 화면(common.js)처럼 표를 쿠키에서 머리글로 옮겨 적는다
const real = { name: '진짜 서버', v: {}, async call(method, path, headers, body) {
  const form = body === undefined || body instanceof URLSearchParams;
  const r = await fetch(`${BASE}/api${path}`, { method, body: form ? body : JSON.stringify(body), headers: { ...headers, ...!form && { 'Content-Type': 'application/json' },
    Cookie: [...cookies].map(([name, value]) => `${name}=${value}`).join('; '), 'X-XSRF-TOKEN': cookies.get('XSRF-TOKEN') ?? '' } });
  for (const line of r.headers.getSetCookie()) {
    const [, name, value] = /^([^=]+)=([^;]*)/.exec(line);
    if (value) cookies.set(name, value); else cookies.delete(name);
  }
  const text = await r.text();
  return { status: r.status, body: text ? JSON.parse(text) : undefined };
} };
const trial = { name: '체험판', v: {}, async call(method, path, headers, body) {
  const r = answer(method, path, { headers, body: body instanceof URLSearchParams ? Object.fromEntries(body) : body && JSON.parse(JSON.stringify(body)) });
  return { status: r.status, body: r.body === undefined ? undefined : JSON.parse(JSON.stringify(r.body)) };
} };
const sides = [real, trial];

// ---------- 견주기 ----------

const COUNTS = new Set(['bookableSeats', 'waitlist', 'available', 'booked', 'checkedIn', 'ticketed', 'flightId', 'id', 'orderNo', 'sequenceNo', 'taken', 'asked', 'stayMs', 'toldAt', 'left', 'waiting', 'sold', 'saleId']);
const TIME = /^\d{4}-\d\d-\d\dT\d\d:\d\d/;
const millis = time => Date.parse(time.slice(0, 23) + 'Z');
const LOCATOR = /(?<![A-Z0-9])(?=[A-Z2-9]*[A-Z])[A-HJ-NP-Z2-9]{6}(?![A-Z0-9])/g;
/** 저절로 정해지는 번호를 가린다. 탑승권 코드에는 E 뒤에 예약번호가, 끝에 탑승 순번이 있다. */
const masked = text => text.replace(/E[A-Z0-9]{6} (.*)\d{4} 100$/, 'E예약번호 $1순번').replace(LOCATOR, '예약번호').replace(/\d{13}/g, '항공권번호').replace(/[0-9a-f]{8}-[0-9a-f-]{27}/g, '표');

function* gaps(a, b, path = '', loose = false) {
  const key = path.split('.').at(-1).replace(/\[\d+\]$/, '');
  if (COUNTS.has(key)) return;
  if (a === null || b === null || typeof a !== typeof b || Array.isArray(a) !== Array.isArray(b)) {
    if (a !== b && !(loose && (a === null || b === null))) yield `${path}: ${JSON.stringify(a)} / ${JSON.stringify(b)}`;
  } else if (Array.isArray(a)) {
    if (!loose && a.length !== b.length) yield `${path}: ${a.length}개 / ${b.length}개`;
    for (let i = 0; i < Math.min(a.length, b.length, loose ? 1 : Infinity); i++) yield* gaps(a[i], b[i], `${path}[${i}]`, loose);
  } else if (typeof a === 'object') {
    for (const k of new Set([...Object.keys(a), ...Object.keys(b)])) {
      if (!(k in a) || !(k in b)) yield `${path}.${k}: ${k in a ? '체험판에 없음' : '진짜 서버에 없음'}`;
      else yield* gaps(a[k], b[k], `${path}.${k}`, loose);
    }
  } else if (!loose) {
    const same = typeof a !== 'string' ? a === b : TIME.test(a) && TIME.test(b) ? Math.abs(millis(a) - millis(b)) < 4000 : masked(a) === masked(b);
    if (!same) yield `${path}: ${JSON.stringify(a)} / ${JSON.stringify(b)}`;
  }
}

let asked = 0, wrong = 0;
/** 같은 일을 두 쪽에 시킨다. path와 body는 그쪽에서 받은 번호(v)로 만든다. keep은 답에서 다음에 쓸 것을 챙기고, see는 답에서 견줄 것만 고른다. */
async function step(name, method, path, { headers = () => ({}), body = () => undefined, keep, see = x => x, loose, skip = [] } = {}) {
  const answers = await Promise.all(sides.map(({ v, call }) => call(method, typeof path === 'function' ? path(v) : path, headers(v), body(v))));
  sides.forEach(({ v }, i) => keep?.(v, answers[i].body));
  asked++;
  const [a, b] = answers, found = [];
  if (a.status !== b.status) found.push(`상태 ${a.status} / ${b.status}: ${JSON.stringify(a.body)?.slice(0, 200)} / ${JSON.stringify(b.body)?.slice(0, 200)}`);
  else if (a.status >= 400) found.push(...gaps({ code: a.body.code, detail: a.body.detail }, { code: b.body.code, detail: b.body.detail }));
  else if (a.body !== undefined || b.body !== undefined) found.push(...gaps(see(a.body), see(b.body), '', loose));
  const left = found.filter(gap => !skip.some(word => gap.includes(word)));
  if (left.length) wrong++;
  console.log(`${left.length ? '다름' : '같음'}  ${name} (${a.status}${a.status >= 400 ? ` ${a.body.code}` : ''})`);
  left.slice(0, 8).forEach(gap => console.log(`      ${gap}`));
  return answers.map(x => x.body);
}

// ---------- 편 고르기 ----------

const day = n => new Date(Date.now() + 9 * 3600000 + n * 86400000).toISOString().slice(0, 10);
const kst = minutes => new Date(Date.now() + 9 * 3600000 + minutes * 60000).toISOString().slice(0, 19);
const search = async (side, from, to, date) => (await side.call('GET', `/flights?origin=${from}&destination=${to}&date=${date}&seats=1`, {})).body;

/** 두 쪽 모두에 좌석이 넉넉한 편을 찾아 name으로 적어 둔다. whole이면 앞서 결항시킨 편이 없는 날에서만 고른다. */
async function choose(name, from, to, days, bookingClass, seats, fits = () => true, whole = false) {
  for (const n of days) {
    const [a, b] = await Promise.all(sides.map(side => search(side, from, to, day(n))));
    const both = a.filter(f => fits(f) && [f, b.find(x => x.flightNo === f.flightNo)].every(x => x && !x.delayMinutes && x.classes.find(c => c.bookingClass === bookingClass && !c.sale)?.bookableSeats >= seats));
    if (!both.length || whole && a.length !== b.length) continue;
    real.v[name] = both[0].flightId;
    trial.v[name] = b.find(x => x.flightNo === both[0].flightNo).flightId;
    return { day: day(n), ...both[0] };
  }
  throw new Error(`${name}: 두 쪽 모두에 좌석이 있는 편이 없습니다.`);
}

// ---------- 요청 ----------

const adult = (lastName, firstName, more) => ({ type: 'ADULT', lastName, firstName, birthDate: null, associatedAdult: null, ...more });
const FAMILY = [adult('KIM', 'ONE'), adult('KIM', 'TWO'), { type: 'CHILD', lastName: 'KIM', firstName: 'THREE', birthDate: `${Number(day(0).slice(0, 4)) - 7}-01-15`, associatedAdult: null },
  { type: 'HELD_INFANT', lastName: 'KIM', firstName: 'FOUR', birthDate: `${Number(day(0).slice(0, 4)) - 1}-12-01`, associatedAdult: 1 }];
const ME = [adult('KIM', 'ONE')], WE = [adult('KIM', 'ONE'), adult('KIM', 'TWO')];
const seg = (flightId, bookingClass) => ({ flightId, bookingClass });
const order = (segments, passengers = ME, more = {}) => ({ segments, passengers, contactPhone: '010-0000-0000', ...more });
const key = () => ({ 'Idempotency-Key': `compare-${crypto.randomUUID()}` });
const book = (name, id, segments, passengers, more) => step(name, 'POST', '/pnrs', { headers: () => key(), body: v => order(segments(v), passengers, more), keep: (v, r) => { v[id] = r?.locator; v[`${id}Total`] = r?.total; } });
const refuse = (name, segments, passengers, more) => step(name, 'POST', '/pnrs', { headers: () => key(), body: v => order(segments(v), passengers, more) });
const read = (name, id, more) => step(name, 'GET', v => `/pnrs/${v[id]}?lastName=KIM`, more);
const act = (name, id, path, body = () => ({}), more = {}) => step(name, 'POST', v => `/pnrs/${v[id]}${path}`, { body: v => ({ lastName: 'KIM', ...body(v) }), ...more });
const ask = (name, id, path, more) => step(name, 'GET', v => `/pnrs/${v[id]}${typeof path === 'function' ? path(v) : `${path}?lastName=KIM`}`, more);
/** 같은 초에 여러 일이 생기면 두 쪽의 초가 갈릴 수 있으므로, 이력은 순서를 빼고 견준다. 순서는 LookupTest가 본다. */
const staff = (name, id) => step(name, 'GET', v => `/desk/pnrs/${v[id]}`, { see: r => ({ ...r, history: r.history.map(x => x.text).sort() }) });
const pay = (name, id, card = '0001', more = {}) => act(name, id, '/payment', v => ({ total: v[`${id}Total`], cardToken: `practice-card-${card}` }), { headers: () => key(), ...more });

/** 같은 편에 다른 예약도 있으므로 여기서 만든 예약만 고른다. */
const mine = (p, ...ids) => sides.some(({ v }) => ids.some(id => v[id] === p.locator));

async function finding() {
  await step('운임 규정', 'GET', '/fare-rules');
  await step('이용 안내의 숫자', 'GET', '/guide');
  await step('비행기마다의 좌석 배치', 'GET', '/planes');
  await step('운항 조회', 'GET', v => `/flights/status?date=${v.far}`);
  await step('지난 날의 운항 조회', 'GET', `/flights/status?date=${day(-1)}`);
  await step('오늘의 운항 조회', 'GET', `/flights/status?date=${day(0)}`, { loose: true });
  await step('하루 편 찾기', 'GET', v => `/flights?origin=GMP&destination=CJU&date=${v.far}&seats=1`);
  for (const seats of [0, 10]) await step(`${seats}석 찾기`, 'GET', v => `/flights?origin=GMP&destination=CJU&date=${v.far}&seats=${seats}`);
  await step('없는 노선', 'GET', v => `/flights?origin=GMP&destination=PUS&date=${v.far}&seats=1`);
  await step('날짜별 가장 싼 값', 'GET', `/fares/calendar?origin=GMP&destination=CJU&from=${day(1)}&days=20`, { loose: true });
  await step('가족의 왕복 값', 'POST', '/quotes', { body: v => ({ segments: [seg(v.out, 'Y'), seg(v.back, 'M')], passengers: FAMILY.map(p => p.type) }) });
  await step('없는 등급의 값', 'POST', '/quotes', { body: v => ({ segments: [seg(v.out, 'Z')], passengers: ['ADULT'] }) });
  await step('없는 편의 값', 'POST', '/quotes', { body: () => ({ segments: [seg(999999999, 'Y')], passengers: ['ADULT'] }) });
}

/** 직원의 로그인과 맡은 일. 직원마다 열리는 주소가 같은지 하나씩 두드려 본다. */
async function enter(loginId) {
  await step('들어온 직원 묻기', 'GET', '/staff/me');   // 로그인에 쓸 표가 쿠키로 온다
  await step(`${loginId}로 들어가기`, 'POST', '/staff/login', { body: () => new URLSearchParams({ loginId, password: real.v.password }) });
  await step(`${loginId}가 맡은 일`, 'GET', '/staff/me');
}
const DOORS = [['GET', v => `/desk/pnrs?q=zz&date=${v.far}`], ['GET', '/desk/pnrs/AAAAAA'], ['GET', '/work'], ['GET', v => `/operations/${v.far}`], ['POST', '/operations/flights/999999999/cancel', { reason: 'WEATHER' }],
  ['GET', '/desk/flights/999999999'], ['GET', '/desk/flights/999999999/passengers'], ['GET', '/gates/999999999'], ['GET', '/desk/sales'], ['GET', '/desk/news'], ['GET', `/settlements/${day(-1)}`],
  ['GET', '/desk/watch'], ['GET', '/agent/memory'], ['POST', '/agent/memory/gaps/999999999/reject'], ['GET', `/staff/privacy?date=${day(-1)}`]];
const doors = async name => { for (const [method, path, body] of DOORS) await step(`${name}: ${method} ${typeof path === 'function' ? path(real.v) : path}`, method, path, { body: () => body, loose: true }); };

async function staffOnly() {
  await step('연습용 직원', 'GET', '/practice/staff', { see: r => r.staff, keep: (v, r) => { v.password = r.password; } });
  await doors('들어오지 않음');
  await step('없는 직원으로 들어가기', 'POST', '/staff/login', { body: () => new URLSearchParams({ loginId: 'nobody', password: 'nothing' }) });
  for (const loginId of ['flight', 'counsel', 'sales', 'money', 'system', 'privacy', 'night']) {
    await enter(loginId);
    await doors(loginId);
    if (loginId !== 'night') await step('나가기', 'POST', '/staff/logout');
  }
}

/** 두 쪽의 시각과 손님 수가 다르므로, 이 비교에서 만든 예약을 연 줄만 견준다. */
async function watched() {
  await step('나가기', 'POST', '/staff/logout');
  await enter('privacy');
  await step('접속기록', 'GET', `/staff/privacy?date=${day(0)}`, { loose: true, skip: ['ip'] });
  await step('예약을 연 기록', 'GET', `/staff/privacy?date=${day(0)}`, { see: r => r.rows.filter(x => x.work === 'OPEN' && sides.some(({ v }) => v.a === x.target)).map(({ staff, work, people }) => ({ staff, work, people })) });
}

/** 켜자마자 채워 두는 특가와 공지, 그리고 직원이 쓰는 공지. */
async function home() {
  await step('첫 화면의 공지', 'GET', '/news');
  await step('열릴 특가', 'GET', '/sales', { see: list => list.filter(s => s.name === '제주 특가'), keep: (v, r) => { v.seeded = r.find(s => s.name === '제주 특가').id; } });
  await step('열릴 특가의 화면', 'GET', v => `/sales/${v.seeded}`);
  await step('특가에 걸린 편이 있는 날 찾기', 'GET', `/flights?origin=GMP&destination=CJU&date=${day(15)}&seats=1`);
  await step('특가에 걸린 편이 있는 날의 가장 싼 값', 'GET', `/fares/calendar?origin=GMP&destination=CJU&from=${day(15)}&days=3`, { loose: true });

  const post = { kind: 'GUIDE', title: ' 견주기 공지 ', body: ' 첫 문단\n\n둘째 문단 ', startsAt: kst(-60).slice(0, 16), endsAt: null, pinned: false };
  const written = { see: list => list.filter(n => n.title.startsWith('견주기')).slice(0, 1) };
  const change = (name, more, id = v => v.news) => step(name, 'PUT', v => `/desk/news/${id(v)}`, { body: () => ({ ...post, ...more }) });
  await step('성능 화면의 모양', 'GET', '/desk/watch', { loose: true });
  await step('직원의 공지 목록', 'GET', '/desk/news', { see: list => list.filter(n => !n.title.startsWith('견주기')) });
  await step('내리는 때가 앞선 공지', 'POST', '/desk/news', { body: () => ({ ...post, endsAt: post.startsAt }) });
  await step('공지 쓰기', 'POST', '/desk/news', { body: () => post, keep: (v, r) => { v.news = r.id; } });
  await change('공지 고치기', { title: '견주기 공지 2', endsAt: kst(60).slice(0, 16), pinned: true, version: 1 });
  await change('남이 먼저 고친 공지', { version: 1 });
  await change('없는 공지 고치기', { version: 1 }, () => 999999999);
  await step('고친 공지', 'GET', '/desk/news', written);
  await step('공지 내리기', 'POST', v => `/desk/news/${v.news}/close`);
  await step('이미 내린 공지를 다시', 'POST', v => `/desk/news/${v.news}/close`);
  await step('내린 공지', 'GET', '/desk/news', written);
}

async function booking() {
  const out = v => [seg(v.out, 'Y')], [, , child, infant] = FAMILY;
  await refuse('10석 예약', out, Array(10).fill(ME[0]));
  await refuse('어린이만 예약', out, [child]);
  await refuse('안을 어른을 적지 않은 유아', out, [ME[0], { ...infant, associatedAdult: null }]);
  await refuse('한 어른에게 유아 둘', out, [ME[0], infant, infant]);
  await refuse('어른에게 안는 어른', out, [{ ...ME[0], associatedAdult: 1 }]);
  await refuse('도착하기 전에 떠나는 다음 구간', v => [seg(v.back, 'Y'), seg(v.out, 'Y')], ME);
  await refuse('생일이 없는 어린이', out, [ME[0], { ...child, birthDate: null }]);
  await refuse('나이가 맞지 않는 어린이', out, [ME[0], { ...child, birthDate: '1990-01-01' }]);
  await refuse('본 값과 다른 값', out, ME, { expectedTotal: 1000 });
  await refuse('두 구간을 대기', v => [seg(v.out, 'Y'), seg(v.back, 'Y')], ME, { waitlist: true });
  await refuse('좌석이 있는데 대기', out, ME, { waitlist: true });
  await refuse('없는 편', () => [seg(999999999, 'Y')], ME);

  const same = { headers: v => ({ 'Idempotency-Key': v.key }), body: v => order([seg(v.out, 'Y'), seg(v.back, 'M')], FAMILY) };
  sides.forEach(({ v }) => { v.key = key()['Idempotency-Key']; });
  await step('가족 왕복 예약', 'POST', '/pnrs', { ...same, keep: (v, r) => { v.a = r.locator; v.aTotal = r.total; } });
  const [first, second] = await step('같은 키로 다시 예약', 'POST', '/pnrs', same);
  if (first.locator !== real.v.a || second.locator !== trial.v.a) { wrong++; console.log('      같은 키로 예약이 둘 생겼습니다.'); }
  await step('같은 키로 다른 예약', 'POST', '/pnrs', { ...same, body: v => ({ ...same.body(v), contactPhone: '010-0000-0001' }) });
  await read('예약 열기', 'a');
  await step('성이 다른 예약 열기', 'GET', v => `/pnrs/${v.a}?lastName=LEE`);
  await step('없는 예약 열기', 'GET', '/pnrs/AAAAAA?lastName=KIM');

  await act('같은 편으로 바꾸기', 'a', '/segments/1', v => seg(v.out, 'Y'));
  await act('다른 노선으로 바꾸기', 'a', '/segments/1', v => seg(v.back, 'Y'));
  await act('특가로 바꾸기', 'a', '/segments/1', v => seg(v.out, 'K'));
  await act('없는 구간 바꾸기', 'a', '/segments/5', v => seg(v.out, 'M'));
  await act('오는 편보다 늦은 편으로 바꾸기', 'a', '/segments/1', v => seg(v.late, 'Y'));
  await act('결제 전에 한 구간 바꾸기', 'a', '/segments/1', v => seg(v.out, 'M'), { keep: (v, r) => { v.aTotal = r.total; } });
}

async function ticketing() {
  await act('금액이 다른 결제', 'a', '/payment', () => ({ total: 1, cardToken: 'practice-card-0001' }), { headers: () => key() });
  await pay('카드사가 거절한 결제', 'a', '0002');
  await read('거절된 뒤의 예약', 'a');
  sides.forEach(({ v }) => { v.payKey = key()['Idempotency-Key']; });
  const same = { headers: v => ({ 'Idempotency-Key': v.payKey }) };
  await pay('결제', 'a', '0001', same);
  await pay('같은 키로 다시 결제', 'a', '0001', same);
  await ask('손님이 보는 결제 내역', 'a', '/payments');
  await staff('결제한 예약을 직원이 열기', 'a');
  await act('같은 키로 다른 금액', 'a', '/payment', () => ({ total: 1, cardToken: 'practice-card-0001' }), same);
  await pay('이미 발권한 예약 결제', 'a');
  await act('발권한 예약 취소', 'a', '/cancel');
  await act('발권한 예약의 결제 전 변경', 'a', '/segments/1', v => seg(v.out, 'Y'));
  await ask('무효로 돌려받을 돈', 'a', '/void');
  await ask('환불로 돌려받을 돈', 'a', '/refund');

  const quote = (name, no, to, keep) => ask(name, 'a', v => `/segments/${no}/reissue?lastName=KIM&flightId=${to(v)[0]}&bookingClass=${to(v)[1]}`, { keep });
  await quote('더 비싼 등급으로 바꿀 때 낼 돈', 1, v => [v.out2, 'Y'], (v, r) => { v.up = r.charge; });
  await quote('특가로 바꿀 때 낼 돈', 1, v => [v.out2, 'K']);
  await quote('같은 편으로 바꿀 때 낼 돈', 1, v => [v.out, 'M']);
  await quote('노선이 다른 편으로 바꿀 때 낼 돈', 1, v => [v.back, 'M']);
  const change = (name, no, to, body, more) => act(name, 'a', `/segments/${no}/reissue`, v => ({ ...seg(...to(v)), ...body(v) }), { headers: () => key(), ...more });
  const up = v => [v.out2, 'Y'];
  await change('금액이 다른 재발행', 1, up, () => ({ expectedCharge: 1, cardToken: 'practice-card-0001' }));
  await change('카드 없는 재발행', 1, up, v => ({ expectedCharge: v.up }));
  await change('재발행 결제를 거절', 1, up, v => ({ expectedCharge: v.up, cardToken: 'practice-card-0002' }));
  await read('재발행이 거절된 뒤의 예약', 'a');
  await change('돈을 더 내는 재발행', 1, up, v => ({ expectedCharge: v.up, cardToken: 'practice-card-0001' }));
  await ask('재발행한 항공권을 무효로', 'a', '/void');
  await quote('더 싼 등급으로 바꿀 때 돌려받을 돈', 1, v => [v.out, 'M'], (v, r) => { v.down = r.charge; });
  await change('돈을 돌려받는 재발행', 1, v => [v.out, 'M'], v => ({ expectedCharge: v.down }));
  await ask('재발행한 뒤 환불로 돌려받을 돈', 'a', '/refund', { keep: (v, r) => { v.refund = r.total; } });
  await act('금액이 다른 환불', 'a', '/refund', () => ({ expectedRefund: 1 }));
  await act('환불', 'a', '/refund', v => ({ expectedRefund: v.refund }));
  await act('환불을 다시 누르기', 'a', '/refund', v => ({ expectedRefund: v.refund }));
  await ask('바꾸고 환불한 예약의 결제 내역', 'a', '/payments');
  await staff('바꾸고 환불한 예약에 있었던 일', 'a');
  await ask('환불한 예약의 환불 금액', 'a', '/refund');
  await act('환불한 예약 취소', 'a', '/cancel');

  await book('한 명 예약', 'b', v => [seg(v.out, 'Y')], ME);
  await ask('결제 전에 무효 금액 묻기', 'b', '/void');
  await pay('한 명 결제', 'b');
  await act('무효', 'b', '/void');
  await act('무효를 다시 누르기', 'b', '/void');
  await staff('무효로 한 예약에 있었던 일', 'b');
  await book('특가 예약', 'c', v => [seg(v.cheap, 'K')], ME);
  await pay('특가 결제', 'c');
  await ask('특가의 환불 금액', 'c', '/refund');
  await ask('특가를 바꿀 때 낼 돈', 'c', v => `/segments/1/reissue?lastName=KIM&flightId=${v.out2}&bookingClass=Y`);
  await act('특가 무효', 'c', '/void');
  await book('취소할 예약', 'd', v => [seg(v.out, 'M')], ME);
  await act('취소', 'd', '/cancel');
  await act('취소를 다시 누르기', 'd', '/cancel');
  await staff('취소한 예약에 있었던 일', 'd');
  await pay('취소한 예약 결제', 'd');
  await book('단체 예약', 'e', v => [seg(v.out, 'Y')], Array(8).fill(ME[0]));
  await act('단체 예약 취소', 'e', '/cancel');
}

/** 따로 사는 수하물과 자리. 줄마다 승객, 구간, 무게, 자리다. */
const wish = ([passengerNo, segmentNo, bagKg = null, seatNo = null]) => ({ passengerNo, segmentNo, bagKg, seatNo });
const buy = (name, id, wishes, expectedTotal, { card = '0001', helpsAtExit = false, ...more } = {}) =>
  act(name, id, '/extras', () => ({ items: wishes.map(wish), helpsAtExit, expectedTotal, cardToken: `practice-card-${card}` }), { headers: () => key(), ...more });

async function extras() {
  await book('수하물과 자리를 더할 왕복', 'u', v => [seg(v.bagOut, 'Y'), seg(v.bagBack, 'M')], FAMILY);
  await buy('결제 전에 수하물 사기', 'u', [[1, 1, 5]], 8000);
  await pay('왕복 결제', 'u');
  await buy('없는 구간의 수하물', 'u', [[1, 3, 5]], 8000);
  await buy('안고 타는 유아의 수하물', 'u', [[4, 1, 5]], 8000);
  await buy('한 승객의 같은 구간을 두 번', 'u', [[1, 1, 5], [1, 1, null, '12A']], 11000);
  await buy('아무것도 고르지 않기', 'u', [[1, 1]], 0);
  await buy('5kg씩이 아닌 수하물', 'u', [[1, 1, 7]], 8000);
  await buy('한 번에 25kg', 'u', [[1, 1, 25]], 40000);
  await buy('없는 줄의 자리', 'u', [[1, 1, null, '40A']], 3000);
  await buy('다른 비행기에만 있는 자리', 'u', [[1, 1, null, '11A']], 10000);
  await buy('어린이를 비상구 옆에', 'u', [[3, 1, null, '11D']], 10000, { helpsAtExit: true });
  await buy('유아를 안고 비상구 옆에', 'u', [[1, 1, null, '11D']], 10000, { helpsAtExit: true });
  await buy('돕겠다고 하지 않고 비상구 옆에', 'u', [[2, 1, null, '11D']], 10000);
  await buy('두 사람이 같은 자리를', 'u', [[1, 1, null, '5A'], [2, 1, null, '5A']], 14000);
  await buy('본 값과 다른 값', 'u', [[1, 1, 5]], 7000);
  const chosen = [[3, 2, 5, '12C'], [1, 1, 10, '5A'], [2, 1, null, '11D']], all = 11000 + 23000 + 10000;   // 저녁 편은 A321neo다
  await buy('카드사가 거절', 'u', chosen, all, { card: '0002', helpsAtExit: true });
  await read('거절된 뒤에도 그대로인 예약', 'u');
  sides.forEach(({ v }) => { v.buyKey = key()['Idempotency-Key']; });
  const same = { headers: v => ({ 'Idempotency-Key': v.buyKey }), helpsAtExit: true };
  await buy('수하물과 자리 사기', 'u', chosen, all, { ...same, keep: (v, r) => { [v.bag, v.front] = ['BAG', 'SEAT'].map(kind => r.extras.find(e => e.kind === kind).docNo); } });
  await buy('같은 키로 다시 사기', 'u', chosen, all, same);
  await buy('같은 키로 다른 금액', 'u', chosen, 1, same);
  await ask('산 자리가 보이는 좌석표', 'u', '/segments/1/seats', { see: r => ({ ...r, taken: r.taken.filter(no => ['5A', '11D'].includes(no)).sort() }) });
  await buy('자리를 산 사람이 또 자리를', 'u', [[1, 1, null, '6A']], 7000);
  await buy('모두 더해 20kg을 넘기기', 'u', [[1, 1, 15]], 24000);
  await book('같은 편의 다른 예약', 'w', v => [seg(v.bagOut, 'M')], ME);
  await pay('다른 예약 결제', 'w');
  await buy('남이 산 자리', 'w', [[1, 1, null, '5A']], 7000);
  await ask('수하물과 자리까지 무효로 돌려받을 돈', 'u', '/void');
  await ask('수하물과 자리까지 환불로 돌려받을 돈', 'u', '/refund');
  await step('산 것이 보이는 승객 명단', 'GET', v => `/desk/flights/${v.bagOut}/passengers`, { see: list => list.filter(p => mine(p, 'u', 'w')) });
  const give = (name, id, docNo) => step(name, 'POST', v => `/pnrs/${v[id]}/extras/${docNo(v)}/cancel`, { body: () => ({ lastName: 'KIM' }) });
  await give('산 자리만 취소하기', 'u', v => v.front);
  await give('이미 취소한 것을 다시', 'u', v => v.front);
  await give('다른 예약의 번호로 취소하기', 'w', v => v.bag);
  await buy('취소한 자리를 다른 손님이', 'w', [[1, 1, null, '5A']], 7000);
  await act('부가서비스까지 무효', 'w', '/void');
  await staff('무효로 한 예약의 부가서비스', 'w');
  await buy('취소한 뒤 넓은 자리', 'u', [[1, 1, null, '1A']], 30000);
  const to = v => ({ flightId: v.out2, bookingClass: 'Y' });
  await ask('자리를 산 구간을 바꿀 때 낼 돈', 'u', v => `/segments/1/reissue?lastName=KIM&flightId=${v.out2}&bookingClass=Y`, { keep: (v, r) => { v.uCharge = r.charge; } });
  await act('자리를 산 구간 바꾸기', 'u', '/segments/1/reissue', v => ({ ...to(v), expectedCharge: v.uCharge, cardToken: 'practice-card-0001' }), { headers: () => key() });
  await ask('바꾼 뒤 환불로 돌려받을 돈', 'u', '/refund', { keep: (v, r) => { v.uRefund = r.total; } });
  await sleep(1100);   // 같은 초에 되돌린 것은 이력에서 한 줄로 묶인다
  await act('부가서비스까지 환불', 'u', '/refund', v => ({ expectedRefund: v.uRefund }));
  await ask('부가서비스까지 오간 돈', 'u', '/payments');
  await staff('사고 바꾸고 환불한 예약에 있었던 일', 'u');
}

/** 답이 오지 않은 결제. 30초가 지나면 결제 회사에 다시 물어 끝낸다. */
async function unanswered() {
  for (const [id, card] of [['paid3', '0003'], ['paid4', '0004']]) {
    await book(`답이 없을 결제(${card})의 예약`, id, v => [seg(v.out, 'Y')], ME);
    await pay(`답이 없는 결제(${card})`, id, card);
    await act(`답을 기다리는 예약 취소(${card})`, id, '/cancel');
    await ask(`답을 기다리는 예약 무효(${card})`, id, '/void');
    await book(`수하물 결제에 답이 없을(${card}) 예약`, `more${card}`, v => [seg(v.bagOut, 'M')], ME);
    await pay('그 예약 결제', `more${card}`);
    await buy(`답이 없는 수하물 결제(${card})`, `more${card}`, [[1, 1, 5, card === '0003' ? '14A' : '14B']], 11000, { card });
    await buy(`답을 기다리는 사이에 또 사기(${card})`, `more${card}`, [[1, 1, 5]], 8000);
  }
  for (const id of ['paid3', 'paid4', 'more0003', 'more0004']) {
    for (let tries = 0; tries < 90; tries++) {
      const now = await Promise.all(sides.map(({ v, call }) => call('GET', `/pnrs/${v[id]}?lastName=KIM`, {})));
      if (now.every(r => r.body.status !== 'TICKETING')) break;
      await sleep(1000);
    }
    await read(`답이 없던 결제가 끝난 뒤(${id.endsWith('3') ? '승인' : '승인 안 됨'})`, id, { skip: ['issuedAt'] });
  }
  await ask('승인되지 않아 다시 나온 자리', 'more0004', '/segments/1/seats', { see: r => r.taken.filter(no => no.startsWith('14')) });
  await act('승인된 예약을 부가서비스까지 무효', 'more0003', '/void');
}

async function waiting() {
  await book('남은 특가 4석을 모두 예약', 'f', v => [seg(v.cheap2, 'K')], Array(4).fill(ME[0]));
  await refuse('매진된 등급 예약', v => [seg(v.cheap2, 'K')], ME);
  await step('매진된 등급의 표시', 'GET', v => `/flights?origin=GMP&destination=CJU&date=${v.cheap2Day}&seats=1`);
  await book('대기 예약', 'g', v => [seg(v.cheap2, 'K')], WE, { waitlist: true });
  await act('확정되지 않은 예약 결제', 'g', '/payment', () => ({ total: 1, cardToken: 'practice-card-0001' }), { headers: () => key() });
  await act('좌석을 돌려주는 취소', 'f', '/cancel');
  await sleep(1500);
  await read('대기에서 확정된 예약', 'g');
  await step('직원이 볼 일', 'GET', '/work', { loose: true });
  await act('확정된 예약 취소', 'g', '/cancel');
}

async function boarding() {
  await book('곧 떠나는 편 예약', 'h', v => [seg(v.soon, 'Y')], [...WE, { ...FAMILY[3], associatedAdult: 2 }]);
  const seats = (...wishes) => () => ({ seats: wishes.map(([passengerNo, seatNo]) => ({ passengerNo, seatNo })) });
  const sit = (name, id, body, more) => act(name, id, '/segments/1/check-in', body, more);
  await sit('결제 전에 수속', 'h', seats([1, null]));
  await pay('곧 떠나는 편 결제', 'h');
  await buy('수속이 열린 뒤에 자리 사기', 'h', [[1, 1, 5]], 8000);
  await ask('좌석표', 'h', '/segments/1/seats', { keep: (v, r) => { v.map = r; } });
  await ask('없는 구간의 좌석표', 'h', '/segments/7/seats');
  const open = kind => seatsOf(real.v.map.cabin).filter(s => s.kind === kind).map(s => s.no).filter(no => sides.every(({ v }) => !v.map.taken.includes(no)));
  const free = open('PLAIN'), exit = open('EXIT'), wide = open('WIDE');
  await sit('없는 자리', 'h', seats([1, '99A']));
  await sit('없는 승객', 'h', seats([9, null]));
  await sit('유아에게 자리', 'h', seats([3, null]));
  await sit('한 승객에게 두 자리', 'h', seats([1, free[0]], [1, free[1]]));
  if (exit.length) {
    await sit('돕겠다고 하지 않고 비상구 옆자리', 'h', seats([1, exit[0]]));
    await sit('유아를 안고 비상구 옆자리', 'h', () => ({ ...seats([2, exit[0]])(), helpsAtExit: true }));
  }
  if (wide.length) await sit('사지 않은 넓은 자리', 'h', seats([1, wide[0]]));
  await sit('자리를 골라 수속', 'h', seats([1, free[0]], [2, free[1]]));
  await ask('탑승권', 'h', '/segments/1/passes', { keep: (v, r) => { v.old = r[0].code; } });
  await ask('수속한 뒤 환불', 'h', '/refund');
  await sit('자리 바꾸기', 'h', seats([1, free[2]]));
  await ask('자리를 바꾼 탑승권', 'h', '/segments/1/passes', { keep: (v, r) => { v.pass = r[0].code; } });
  await book('같은 편의 다른 손님', 'i', v => [seg(v.soon, 'Y')], ME);
  await pay('다른 손님 결제', 'i');
  await sit('남이 앉은 자리', 'i', seats([1, free[2]]));
  await step('탑승구 화면', 'GET', v => `/gates/${v.soon}`, { loose: true });
  await step('없는 편의 탑승구', 'GET', '/gates/999999999');
  const scan = (name, code, flight = v => v.soon) => step(name, 'POST', v => `/gates/${flight(v)}/scan`, { body: v => ({ code: code(v) }) });
  await scan('탑승권이 아닌 코드', () => 'HELLO');
  await scan('바꾸기 전 자리의 탑승권', v => v.old);
  await scan('다른 비행기의 탑승구', v => v.pass, v => v.out);
  await scan('탑승', v => v.pass);
  await scan('같은 탑승권을 다시', v => v.pass);
  await staff('탄 예약에 있었던 일', 'h');
  await step('승객 명단', 'GET', v => `/desk/flights/${v.soon}/passengers`, { see: list => list.filter(p => mine(p, 'h') && p.seatNo) });
  await sit('탄 뒤에 자리 바꾸기', 'h', seats([1, free[3]]));
  await act('탄 뒤에 수속 취소', 'h', '/segments/1/check-in/undo');
  await sit('앞자리부터 맡기기', 'i', seats([1, null]), { skip: ['seatNo'] });
  await act('수속 취소', 'i', '/segments/1/check-in/undo');
  await act('수속을 취소한 뒤 무효', 'i', '/void');
  await book('먼 날의 예약', 'j', v => [seg(v.out, 'Y')], ME);
  await pay('먼 날의 결제', 'j');
  await sit('아직 열리지 않은 수속', 'j', seats([1, null]));
}

async function disruption() {
  const tell = (name, what, body, flight = v => v.lost) => step(name, 'POST', v => `/operations/flights/${flight(v)}/${what}`, { body: () => ({ reason: 'WEATHER', ...body }) });
  const settled = async () => { for (let i = 0; i < 60; i++) { await sleep(500); if ((await Promise.all(sides.map(({ v, call }) => call('GET', `/operations/${v.lostDay}`, {})))).every(r => r.body.flights.every(f => !f.remaining))) return; } };
  await book('결항할 편에 이어지는 왕복', 'k', v => [seg(v.lost, 'Y'), seg(v.lostBack, 'Y')], WE);
  await pay('왕복 결제', 'k');
  await buy('결항할 편과 오는 편의 수하물과 자리', 'k', [[1, 1, 5, '6A'], [2, 2, null, '12B']], 18000);
  await book('결항할 편의 결제 전 예약', 'l', v => [seg(v.lost, 'M')], ME);
  await tell('20분 지연', 'delay', { minutes: 20 });
  await tell('같은 지연을 다시', 'delay', { minutes: 20 });
  await read('20분 늦어진 예약', 'k');
  await tell('90분 지연', 'delay', { minutes: 90 });
  await settled();
  await read('90분 늦어진 예약', 'k');
  await read('90분 늦어진 결제 전 예약', 'l');
  await tell('결항', 'cancel', { reason: 'MAINTENANCE' });
  await tell('결항을 다시', 'cancel');
  await tell('결항한 편을 지연', 'delay', { minutes: 30 });
  await refuse('결항한 편 예약', v => [seg(v.lost, 'Y')], ME);
  await settled();
  await read('다른 편으로 옮겨진 예약', 'k');
  await read('결항으로 닫힌 예약', 'l');
  await pay('결항으로 닫힌 예약 결제', 'l');
  await step('그날의 운항', 'GET', v => `/operations/${v.lostDay}`, { loose: true });
  await ask('결항을 겪은 예약의 환불 금액', 'k', '/refund', { keep: (v, r) => { v.kRefund = r.total; } });
  await ask('결항을 겪은 예약을 바꿀 때 낼 돈', 'k', v => `/segments/2/reissue?lastName=KIM&flightId=${v.lostBack2}&bookingClass=Y`);
  await act('결항을 겪은 예약 환불', 'k', '/refund', v => ({ expectedRefund: v.kRefund }));
}

async function sale() {
  const skip = ['departureAt', 'arrivalAt', 'checkIn'];   // 먼저 연 연습 특가가 있으면 그 뒤의 시각에 뜬다
  await step('특가 열기', 'POST', '/practice/sales', { skip, body: () => ({ flights: 2, seats: 2, opensInSeconds: 3, minutes: 5, admitLimit: 1 }), keep: (v, r) => { v.sale = r.sale.id; v.special = r.items[0].flightId; } });
  await step('특가 목록', 'GET', '/sales', { loose: true });
  await step('특가 화면', 'GET', v => `/sales/${v.sale}`, { skip });
  await step('없는 특가', 'GET', '/sales/999999');
  await step('열리기 전에 줄서기', 'POST', v => `/sales/${v.sale}/line`, { skip: ['열립니다'] });
  await step('열리기 전에 예약', 'POST', '/pnrs', { headers: () => key(), body: v => order([seg(v.special, 'K')], ME), skip: ['열립니다'] });
  await sleep(4000);
  await refuse('줄을 서지 않고 예약', v => [seg(v.special, 'K')], ME);
  await step('첫 손님이 줄서기', 'POST', v => `/sales/${v.sale}/line`, { keep: (v, r) => { v.first = r.token; } });
  await step('둘째 손님이 줄서기', 'POST', v => `/sales/${v.sale}/line`, { keep: (v, r) => { v.second = r.token; } });
  await step('첫 손님의 차례', 'GET', v => `/sales/${v.sale}/line/${v.first}`);
  const buy = (name, id, token, party) => step(name, 'POST', '/pnrs', { headers: v => ({ ...key(), 'X-Line-Token': v[token] }), body: v => order([seg(v.special, 'K')], party), keep: (v, r) => { v[id] = r.locator; }, skip });
  await buy('기다리는 손님이 예약', 'x', 'second', ME);
  await buy('첫 손님이 예약', 'm', 'first', WE);
  await step('예약을 마친 표', 'GET', v => `/sales/${v.sale}/line/${v.first}`);
  await step('둘째 손님의 차례', 'GET', v => `/sales/${v.sale}/line/${v.second}`);
  await step('모르는 표', 'GET', v => `/sales/${v.sale}/line/${crypto.randomUUID()}`);
  await act('특가 예약 취소', 'm', '/cancel', undefined, { skip });
}

/** 모두 끝난 뒤의 오늘 정산. 두 쪽의 금액은 다르지만, 판 기록의 종류와 결제 기록과 맞는지는 같아야 한다. */
async function closing() {
  const today = `/settlements/${day(0)}`, same = r => r.sold.reduce((sum, x) => sum + x.amount, 0) === r.paid.approved - r.paid.cancelled;
  // 결항한 편에서 옮긴 손님의 자리 값은 적어 두었다가 잠시 뒤에 돌려보낸다.
  for (let tries = 0; tries < 60 && !(await Promise.all(sides.map(({ call }) => call('GET', today, {})))).every(r => same(r.body)); tries++) await sleep(1000);
  await step('판 기록과 결제 기록 맞추기', 'GET', today, { see: r => ({ kinds: r.sold.map(x => `${x.kind} ${Math.sign(x.amount)}`), same: same(r), differences: r.differences.length }) });
}

async function office() {
  await step('어제 정산', 'GET', `/settlements/${day(-1)}`, { loose: true });
  await step('오늘 정산', 'GET', `/settlements/${day(0)}`, { loose: true });
  await step('끝나지 않은 날 닫기', 'POST', `/settlements/${day(0)}/close`);
}

async function desk() {
  const find = (name, q, more) => step(name, 'GET', v => `/desk/pnrs?q=${encodeURIComponent(q(v))}&date=${v.far}`, more);
  await step('직원이 찾을 예약', 'POST', '/pnrs', { headers: () => key(), body: v => order([seg(v.out, 'Y'), seg(v.back, 'M')], [adult('Zu', 'Lookup'), adult('ZU', 'SECOND')], { contactPhone: `010-${v.phone}-4321` }), keep: (v, r) => { v.z = r.locator; v.zTotal = r.total; } });
  await step('찾을 예약 결제', 'POST', v => `/pnrs/${v.z}/payment`, { headers: () => key(), body: v => ({ lastName: 'zu', total: v.zTotal, cardToken: 'practice-card-0001' }), keep: (v, r) => { v.ticket = r.tickets?.[0].ticketNo; } });
  await find('예약번호로 찾기', v => v.z.toLowerCase());
  await find('항공권 번호로 찾기', v => `${v.ticket.slice(0, 3)}-${v.ticket.slice(3)}`);
  await find('연락처로 찾기', v => `010${v.phone}4321`);
  await find('연락처 끝 네 자리로 찾기', () => '4321', { loose: true });
  await find('이름으로 찾기', () => ' zu  lookup ', { loose: true });
  await find('없는 이름', () => 'NOBODY AT ALL');
  await find('알아볼 수 없는 말', () => '홍길동');
  await step('없는 예약을 직원이 열기', 'GET', '/desk/pnrs/AAAAAA');

  const plan = v => v.sheet.classes.map(({ bookingClass, capacity, amount }) => ({ bookingClass, capacity, amount }));
  const sheet = (name, flight) => step(name, 'GET', v => `/desk/flights/${flight(v)}`, { keep: (v, r) => { v.sheet = r.classes ? r : v.sheet; } });
  const change = (name, after, more = {}) => step(name, 'POST', v => `/desk/flights/${v.desk1}/classes`, { body: v => ({ before: more.before?.(v) ?? plan(v), after: after(plan(v)) }), keep: (v, r) => { v.sheet = r.classes ? r : v.sheet; }, skip: ['석이 나가서'] });
  const with_ = (list, c, more) => list.map(x => x.bookingClass === c ? { ...x, ...more(x) } : x);
  await sheet('없는 편의 좌석', () => 999999999);
  await sheet('편 하나의 좌석과 운임', v => v.desk1);
  const first = sides.map(({ v }) => plan(v));
  await change('비행기보다 많은 좌석', list => with_(list, 'Y', x => ({ capacity: x.capacity + 1 })));
  await change('등급 하나를 빠뜨리기', list => list.slice(1));
  await change('100원 단위가 아닌 운임', list => with_(list, 'M', () => ({ amount: 50050 })));
  await change('좌석과 운임 바꾸기', list => with_(with_(list, 'Y', x => ({ capacity: x.capacity - 3 })), 'M', x => ({ capacity: x.capacity + 3, amount: 50000 })));
  await change('남이 먼저 고친 편', list => list, { before: v => with_(plan(v), 'M', () => ({ amount: 1000 })) });
  await step('바뀐 운임으로 값 매기기', 'POST', '/quotes', { body: v => ({ segments: [seg(v.desk1, 'M')], passengers: ['ADULT', 'CHILD'] }) });
  await Promise.all(sides.map(({ v, call }, i) => call('POST', `/desk/flights/${v.desk1}/classes`, {}, { before: plan(v), after: first[i] })));

  await step('특가를 걸 편 찾기', 'GET', v => `/desk/flights?origin=GMP&destination=CJU&from=${v.far}&to=${v.far}`, { skip: ['onSale'] });
  const open = (name, more, keep) => step(name, 'POST', '/desk/sales', { body: v => ({ name: ' 견주기 특가 ', opensAt: v.opens, closesAt: v.closes, admitLimit: 5, seats: 6, amount: 19900, flightIds: [v.desk2], ...more(v) }), keep });
  const [opens, closes] = [kst(5).slice(0, 16), kst(60).slice(0, 16)];
  sides.forEach(({ v }) => Object.assign(v, { opens, closes }));
  await open('이미 지난 때에 여는 특가', () => ({ opensAt: kst(-5).slice(0, 16) }));
  await open('열기 전에 닫는 특가', () => ({ closesAt: opens }));
  await open('너무 싼 특가', () => ({ amount: 500 }));
  await open('떠난 뒤까지 여는 특가', v => ({ closesAt: `${v.deskDay}T23:00` }));
  await open('없는 편의 특가', () => ({ flightIds: [999999999] }));
  await open('좌석이 모자란 특가', () => ({ seats: 200 }));
  await open('직원이 특가 만들기', () => ({}), (v, r) => { v.made = r.id; });
  await open('같은 편에 특가 하나 더', () => ({}));
  await step('만든 특가의 화면', 'GET', v => `/sales/${v.made}`);
  await step('특가에 옮긴 뒤의 좌석', 'GET', v => `/desk/flights/${v.desk2}`, { see: r => r.classes.find(c => c.bookingClass === 'K') });
  await step('직원의 특가 목록', 'GET', '/desk/sales', { see: list => list.filter(x => x.name === '견주기 특가').slice(0, 1) });
  await step('열기 전에 취소하기', 'POST', v => `/desk/sales/${v.made}/close`);
  await sleep(1100);   // 진짜 서버는 특가 화면을 1초 동안 같은 답으로 돌려쓴다
  await step('취소한 특가의 화면', 'GET', v => `/sales/${v.made}`);
  await step('취소한 특가를 다시 닫기', 'POST', v => `/desk/sales/${v.made}/close`);
}

/** AIR의 말은 견주지 않는다. 진짜는 제미나이가 쓰기 때문이다. 예약을 보여 주고 제안을 누르는 규칙과 메모리만 견준다. */
async function agent() {
  const talk = path => v => `/agent/conversations/${v.talk}${path}`, card = { cardToken: 'practice-card-0001' };
  await step('AIR와 대화 시작', 'POST', '/agent/conversations', { keep: (v, r) => { v.talk = r.id; } });
  await book('AIR에게 보여 줄 예약', 'n', v => [seg(v.out, 'Y')], ME);
  await step('성이 다른 예약을 보여 주기', 'POST', talk('/bookings'), { body: v => ({ locator: v.n, lastName: 'LEE' }) });
  await step('예약을 보여 주기', 'POST', talk('/bookings'), { body: v => ({ locator: v.n, lastName: 'KIM' }) });
  await step('탈 사람 정하기', 'PUT', talk('/travellers'), { body: () => ({ passengers: ME, contactPhone: '010-0000-0000' }) });
  await step('카드 없이 없는 제안을 누르기', 'POST', talk('/confirm'), { body: () => ({ token: crypto.randomUUID() }) });
  await step('없는 제안을 누르기', 'POST', talk('/confirm'), { body: () => ({ token: crypto.randomUUID(), ...card }) });
  await step('없는 대화', 'POST', `/agent/conversations/${crypto.randomUUID()}/bookings`, { body: v => ({ locator: v.n, lastName: 'KIM' }) });
  await step('규칙 메모리', 'GET', '/agent/memory', { see: r => r.notes.filter(note => note.kind === 'SPEC') });
  await step('없는 질문에 답하기', 'POST', '/agent/memory/gaps/999999999/answer', { body: () => ({ title: '제목', body: '내용' }) });
  await step('없는 질문 지우기', 'POST', '/agent/memory/gaps/999999999/reject');
}

const FAR = [22, 23, 24, 25, 26, 27, 21, 20], hour = f => Number(f.departureAt.slice(11, 13));
const out = await choose('out', 'GMP', 'CJU', FAR, 'Y', 9, f => hour(f) < 9, true);
const n = (Date.parse(out.day) - Date.parse(day(0))) / 86400000;
real.v.far = trial.v.far = out.day;
await choose('out2', 'GMP', 'CJU', [n], 'Y', 9, f => hour(f) === 12);
await choose('back', 'CJU', 'GMP', [n + 1], 'M', 4, f => hour(f) === 14);
await choose('bagOut', 'GMP', 'CJU', [n], 'Y', 9, f => hour(f) === 18);
await choose('bagBack', 'CJU', 'GMP', [n + 1], 'M', 9, f => hour(f) === 20);
await choose('late', 'GMP', 'CJU', [n + 1, n + 2], 'Y', 4, f => f.departureAt > `${day(n + 1)}T15`);
const cheap = await choose('cheap2', 'GMP', 'CJU', [...FAR, 19, 18, 17, 16, 28], 'K', 4, undefined, true);
await choose('cheap', 'GMP', 'CJU', FAR, 'K', 1, f => f.flightId !== real.v.cheap2);
real.v.cheap2Day = trial.v.cheap2Day = cheap.day;
await choose('soon', 'GMP', 'CJU', [0, 1], 'Y', 4, f => f.departureAt > kst(70) && f.departureAt < kst(23 * 60));
const lost = await choose('lost', 'GMP', 'CJU', FAR.map(d => d + 1).filter(d => d !== n && day(d) !== cheap.day), 'Y', 9, f => hour(f) === 12);
real.v.lostDay = trial.v.lostDay = lost.day;
const l = (Date.parse(lost.day) - Date.parse(day(0))) / 86400000;
await choose('next', 'GMP', 'CJU', [l], 'Y', 9, f => hour(f) === 18);
await choose('lostBack', 'CJU', 'GMP', [l + 1], 'Y', 4, f => hour(f) === 14);
await choose('desk1', 'PUS', 'CJU', FAR, 'Y', 9);
await choose('desk2', 'CJU', 'PUS', FAR, 'Y', 9);
real.v.deskDay = trial.v.deskDay = day(FAR[0] + 8);
real.v.phone = trial.v.phone = String(Date.now()).slice(-8, -4);
await choose('lostBack2', 'CJU', 'GMP', [l + 1], 'Y', 4, f => hour(f) === 20);

const start = Date.now();
await staffOnly();
await finding();
await home();
await Promise.all([booking().then(ticketing), unanswered(), waiting(), boarding(), disruption(), sale(), office(), desk(), agent(), extras()]);   // 서로 다른 예약을 쓰므로 함께 돌린다
await closing();
await watched();
console.log(`\n요청 ${asked}개를 ${Math.round((Date.now() - start) / 1000)}초 동안 두 쪽에 보냈고, 답이 다른 것은 ${wrong}개입니다.`);
process.exit(wrong ? 1 : 0);
