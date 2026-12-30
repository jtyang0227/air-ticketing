// 화면들이 함께 쓰는 작은 도구. 글자는 모두 textContent로 넣으므로 서버가 준 글이 HTML로 해석되지 않는다.

export const AIRPORT = { GMP: '김포', PUS: '부산', CJU: '제주' };
export const TYPE = { ADULT: '어른', CHILD: '어린이', HELD_INFANT: '유아' };
export const STATUS = { HELD: '결제 전', TICKETING: '결제 확인 중', TICKETED: '항공권 나옴', WAITLISTED: '대기', CANCELLED: '취소됨' };
export const TICKET = { ISSUED: '쓸 수 있음', EXCHANGED: '새 항공권으로 바꿈', VOID: '무효', REFUNDED: '환불함' };
const COUPON = { OPEN: '타기 전', CKIN: '탑승 수속함', LFTD: '탑승함', FLWN: '탑승함', VOID: '무효', RFND: '환불함', EXCH: '바꿈' };
export const ITEM = { BP: '공항시설사용료', YQ: '유류할증료', OB: '예매수수료', CP: '변경 수수료', XB: '추가 수하물', ST: '사전 좌석' };

/** 직원이 맡는 일. 서버의 Duty다. */
export const DUTY = { FLIGHT: '운항과 탑승구', COUNSEL: '예약 상담', SALES: '좌석과 운임, 특가, 공지', MONEY: '정산', SYSTEM: '성능과 AIR 메모리', PRIVACY: '접속기록 점검' };

export const NEWS = { FLIGHT: '운항', FARE: '운임', SALE: '특가', GUIDE: '안내' };

export const find = (selector, root = document) => root.querySelector(selector);

/** 요소를 만든다. 이름이 on으로 시작하는 값은 이벤트, 나머지는 속성이다. */
export function make(tag, values = {}, ...children) {
  const node = document.createElement(tag);
  for (const [name, value] of Object.entries(values)) {
    if (name.startsWith('on')) node.addEventListener(name.slice(2), value);
    else if (value === true) node.setAttribute(name, '');
    else if (value !== false && value != null) node.setAttribute(name, value);
  }
  node.append(...children.flat(Infinity).filter(child => child != null && child !== false));
  return node;
}

export function fill(target, ...children) {
  target.replaceChildren(...children.flat(Infinity).filter(child => child != null && child !== false));
}

/** 다시 그려도 자판이 가리키던 곳을 잃지 않는다. data-key가 같은 새 요소로 옮겨 준다. */
export function redraw(target, ...children) {
  const key = target.contains(document.activeElement) && document.activeElement.dataset.key;
  fill(target, ...children);
  if (key) find(`[data-key="${key}"]`, target)?.focus({ preventScroll: true });
}

/** 표 칸 안에서 아래에 작게 덧붙이는 설명. */
export const sub = (...text) => make('span', { class: 'sub' }, ...text);

/** 환불과 변경 조건을 표 칸 하나에 적는다. 금액을 먼저 보이고 언제의 금액인지는 아래에 작게 붙인다. */
export const fees = lines => make('td', {}, lines.map(l => make('span', { class: 'line' }, l.allowed ? l.fee ? won(l.fee) : '무료' : '안 됨', l.when !== '언제나' && sub(l.when))));

/** 직원 주소가 쿠키로 준 표. 쓰는 요청에는 머리글로 옮겨 적어 보낸다. 다른 사이트는 이 쿠키를 읽지 못하므로, 직원의 브라우저를 시켜 몰래 보낸 요청이 여기서 걸린다. */
const token = () => /(?:^|; )XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1];

/** 닿지 않거나, 서버가 바뀌는 사이에 앞의 균형기가 JSON이 아닌 글을 주면 OFFLINE이다. */
async function send(method, path, body, headers) {
  const form = body === undefined || body instanceof URLSearchParams;   // 종류를 브라우저가 스스로 적는다
  const pass = method !== 'GET' && token();
  try {
    const response = await fetch('/api' + path, {
      method,
      headers: { ...!form && { 'Content-Type': 'application/json' }, ...pass && { 'X-XSRF-TOKEN': pass }, ...headers },
      body: form ? body : JSON.stringify(body),
    });
    const text = await response.text();
    return { response, answer: text ? JSON.parse(text) : null };
  } catch {
    throw Object.assign(new Error('서버에 닿지 않습니다. 연결을 확인하고 다시 눌러 주세요.'), { code: 'OFFLINE', unsure: true });
  }
}

/** 서버가 거절하면 code와 우리말 설명이 담긴 오류를 던진다. 끊겼거나 서버가 5xx로 답했으면 끝난 일인지 알 수 없으므로 unsure를 붙인다. 두 번 보내도 괜찮은 요청(읽기, 키가 있는 요청)은 끊겨도 세 번까지 다시 보낸다. */
export async function api(method, path, body, headers = {}) {
  const safe = method === 'GET' || 'Idempotency-Key' in headers;
  for (let tries = 0; ; tries++) {
    try {
      const { response, answer } = await send(method, path, body, headers);
      if (response.ok) return answer;
      if (answer?.code === 'LOGIN' && file !== LOGIN) return login(address());
      if (answer?.code === 'NOT_MY_DUTY') return closed();
      const why = answer?.code ? answer.detail : response.status < 500 ? '요청을 처리하지 못했습니다. 적은 내용을 확인해 주세요.' : '서버에 문제가 생겨 처리하지 못했습니다. 잠시 뒤에 다시 눌러 주세요.';
      throw Object.assign(new Error(why), { code: answer?.code ?? response.status, unsure: response.status >= 500 });
    } catch (error) {
      if (error.code !== 'OFFLINE' || !safe || tries === 3) throw error;
      await new Promise(done => setTimeout(done, 1000 * 2 ** tries));
    }
  }
}

/** 항공권 번호는 앞의 세 자리가 항공사다. */
export const ticketNumber = no => make('span', { class: 'whole' }, `${no.slice(0, 3)}-${no.slice(3)}`);

/** 이 구간에 산 운임의 등급. 결항으로 옮긴 손님은 앉는 등급이 달라져도 규정은 산 운임을 따른다. */
export const bought = (pnr, s) => pnr.fare.find(i => i.segmentNo === s.segmentNo && i.kind === 'FARE')?.code[0] ?? s.bookingClass;

/** 두 번 보내도 한 번만 처리되게 하는 키. */
export const newKey = () => 'web-' + crypto.randomUUID();

/** 같은 내용을 다시 보낼 때는 같은 키를 준다. 예약은 됐는데 답만 잃고 다시 눌러도 예약이 둘이 되지 않는다. */
export function keys() {
  let last, key;
  return body => {
    const now = JSON.stringify(body);
    if (now !== last) [last, key] = [now, newKey()];
    return { 'Idempotency-Key': key };
  };
}

export const won = amount => amount.toLocaleString('ko-KR') + '원';
export const clock = iso => iso.slice(11, 16);
const date = iso => new Date(iso.slice(0, 10) + 'T00:00:00');
export const dayName = iso => date(iso).toLocaleDateString('ko-KR', { month: 'long', day: 'numeric', weekday: 'long' });
export const shortDay = iso => date(iso).toLocaleDateString('ko-KR', { month: 'long', day: 'numeric' });
export const moment = iso => `${shortDay(iso)} ${clock(iso)}`;

/** 하루 시간 자. 아침 6시부터 밤 10시까지에서 그 시각이 왼쪽에서 몇 %인지 준다. */
export const HOURS = [8, 10, 12, 14, 16, 18, 20];
export const place = minutes => Math.min(100, Math.max(0, (minutes - 360) / 960 * 100));
export const minutes = iso => Number(iso.slice(11, 13)) * 60 + Number(iso.slice(14, 16));

/** 한국 날짜로 오늘에서 며칠 뒤. */
export function dayAfter(days) {
  const today = new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Seoul' });
  const moved = new Date(today + 'T00:00:00Z');
  moved.setUTCDate(moved.getUTCDate() + days);
  return moved.toISOString().slice(0, 10);
}

/** 지금의 한국 시각. 서버가 주는 시각과 같은 꼴이라 그대로 견준다. */
export const koreaNow = () => new Date().toLocaleString('sv-SE', { timeZone: 'Asia/Seoul' }).replace(' ', 'T');

/** 지연까지 셈한 시각. */
export function later(iso, minutes) {
  const moved = new Date(iso + 'Z');
  moved.setUTCMinutes(moved.getUTCMinutes() + minutes);
  return moved.toISOString().slice(0, 19);
}

/** 쿠폰 한 장의 상태. 편이 떠났는데 쿠폰이 그대로면 타지 않은 것이다. */
export function ride(coupon, segments) {
  const { departureAt, delayMinutes } = segments.find(s => s.segmentNo === coupon.segmentNo);
  return coupon.status === 'OPEN' && later(departureAt, delayMinutes) <= koreaNow() ? '타지 않음' : COUPON[coupon.status];
}

/** 남은 초를 3시간 5분, 4분 20초처럼 적는다. */
export function left(seconds) {
  const s = Math.max(0, Math.floor(seconds));
  const [big, small, n, m] = s >= 86400 ? ['일', '시간', s / 86400, s % 86400 / 3600] : s >= 3600 ? ['시간', '분', s / 3600, s % 3600 / 60] : ['분', '초', s / 60, s % 60];
  return [[n, big], [m, small]].map(([count, unit]) => [Math.floor(count), unit]).filter(([count, unit]) => count || (s < 60 && unit === '초')).map(([count, unit]) => count + unit).join(' ');
}

/** 편 하나를 뜨는 때와 내리는 때 사이의 선으로 그린다. 늦어지면 바뀐 시각을 크게, 예정 시각을 아래에 적는다. */
export function journey(f) {
  const late = f.cancelled ? 0 : f.delayMinutes;
  const end = (iso, airport) => make('div', {}, make(f.cancelled ? 's' : 'b', {}, clock(later(iso, late))), sub(AIRPORT[airport], late > 0 && make('span', { class: 'whole' }, `, 예정 ${clock(iso)}`)));
  const middle = f.cancelled ? make('span', { class: 'lost' }, '결항') : late ? make('span', { class: 'late' }, `${left(late * 60)} 늦음`) : make('span', {}, left((new Date(f.arrivalAt) - new Date(f.departureAt)) / 1000));
  return make('div', { class: 'journey' }, end(f.departureAt, f.origin), make('div', { class: 'way' }, middle, make('i'), make('span', {}, [f.flightNo, f.aircraft].filter(Boolean).join(', '))), end(f.arrivalAt, f.destination));
}

/** 고른 편이나 산 편 한 줄. 왼쪽에 언제 무엇을 샀는지, 가운데에 시각, 오른쪽에 할 수 있는 일을 둔다. */
export const flightLine = (about, flight, act, ...under) => make('div', { class: 'leg' }, make('div', {}, about), journey(flight), make('div', { class: 'right' }, act), under);

/** 버튼이 일하는 동안 두 번 눌리지 않게 하고, 실패하면 까닭을 옆에 적는다. land는 일이 끝나 단추가 사라졌을 때 자판을 옮길 곳이다. */
export async function press(button, message, work, land) {
  const seen = button.matches(':focus-visible');
  button.disabled = true;
  message.textContent = '';
  try {
    await work();
  } catch (error) {
    message.textContent = error.message;
    if (!error.code) console.error(error);
  } finally {
    button.disabled = false;
  }
  if (!button.checkVisibility()) { if (land) arrive(land(), seen); }
  else if (document.activeElement === document.body) button.focus({ preventScroll: true });   // 누를 수 없던 동안 자판이 떠났다
}

// ---------- 자판과 화면 읽기 프로그램 ----------

/** 자판이 갈 곳을 정해 준다. 마우스로 누른 사람의 화면은 밀지 않는다. */
export function arrive(spot, scroll = true) {
  if (!spot) return;
  if (spot.tabIndex < 0) spot.tabIndex = -1;
  spot.focus({ preventScroll: !scroll });
}

/**
 * 화면을 다시 그려 자판이 있던 단추가 사라지면 가장 가까운 제목으로 옮긴다. 그냥 두면 자판과 화면 읽기 프로그램은 화면 맨 처음으로 돌아간다.
 * 그리는 일이 모두 끝난 다음에 불리므로, 화면이 스스로 알맞은 곳으로 옮겼으면 하는 일이 없다.
 */
let held, around, keyboard;
addEventListener('focusin', ({ target }) => {
  held = target;
  keyboard = target.matches(':focus-visible');
  around = [];
  for (let node = target.parentElement; node; node = node.parentElement) around.push(node);
});
new MutationObserver(() => {
  if (document.activeElement !== document.body || !held || held.checkVisibility()) return;
  arrive(around.flatMap(node => [...node.querySelectorAll('h1, h2, h3')]).find(heading => heading.checkVisibility()), keyboard);
}).observe(document.body, { subtree: true, childList: true, attributeFilter: ['hidden', 'open'] });

/** 화면이 스스로 바뀐 것을 화면 읽기 프로그램에 알린다. 바뀐 곳을 통째로 읽게 두면 표 한 장을 처음부터 다시 읽는다. */
export const speak = text => { find('#voice').textContent = text; };

/** 눈으로 보면 알 수 있어 화면에는 적지 않는 말. 비워 둔 표의 제목 칸에 넣는다. */
export const unseen = text => make('span', { class: 'unseen' }, text);

// 주소는 모두 상대 주소로 적는다. 서버가 아니라 정적 파일로 올린 체험판(trial/)에서도 같은 화면을 쓴다.
// 손님 메뉴의 세 번째 값은 휴대전화 아래쪽 메뉴에 붙는 그림이다.
const GUEST = [['book.html', '예약', 'M4 8.5h16M8 3.5v4m8-4v4M5.5 5.5h13A1.5 1.5 0 0 1 20 7v11.5a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 18.5V7a1.5 1.5 0 0 1 1.5-1.5z'],
  ['sale.html', '특가', 'M4 4.5h7.5l8.5 8.5-7 7L4.5 11.5zM8.3 8.3v.1'],
  ['trip.html', '내 예약', 'M4 7h16v3a2 2 0 0 0 0 4v3H4v-3a2 2 0 0 0 0-4zM14.5 7v1.5m0 2.5v2m0 2.5V17'],
  ['status.html', '운항 조회', 'M12 3c1 0 1.5 1 1.5 2.5V9l7 4v2l-7-2v3.5l2 1.5v1.5L12 18.5 8.5 19.5V18l2-1.5V13l-7 2v-2l7-4V5.5C10.5 4 11 3 12 3z'],
  ['air.html', 'AIR에게 묻기', 'M5.5 5h13A1.5 1.5 0 0 1 20 6.5v8a1.5 1.5 0 0 1-1.5 1.5H12l-4.5 3.5V16h-2A1.5 1.5 0 0 1 4 14.5v-8A1.5 1.5 0 0 1 5.5 5z']];
// 직원 메뉴에서 이름 뒤에 적은 것은 그 화면을 여는 일이다. 하나라도 맡은 직원에게만 보인다.
const STAFF = [['desk.html', '운항', 'FLIGHT', 'SALES'], ['desk-find.html', '예약 찾기', 'COUNSEL'], ['desk-sale.html', '특가', 'SALES'], ['desk-news.html', '공지', 'SALES'],
  ['desk-money.html', '정산', 'MONEY'], ['desk-watch.html', '성능', 'SYSTEM'], ['desk-air.html', 'AIR 메모리', 'SYSTEM'], ['desk-privacy.html', '접속기록', 'PRIVACY']];
const LOGIN = 'desk-login.html';
/** 메뉴에 없는 화면은 여기 적은 화면에서 들어온다. */
const FROM = { 'receipt.html': 'trip.html', 'extra.html': 'trip.html', 'desk-flight.html': 'desk.html', 'gate.html': 'desk.html' };
const file = location.pathname.split('/').pop() || 'index.html';
const here = FROM[file] ?? file;
const address = () => file + location.search;
export const CODE = 'https://github.com/jtyang0227/air-ticketing';

/** 선 하나로 그린 24칸짜리 그림. 이름은 옆의 글자가 말하므로 읽어 주는 기계에는 숨긴다. */
export function icon(line) {
  const [svg, path] = ['svg', 'path'].map(name => document.createElementNS('http://www.w3.org/2000/svg', name));
  for (const [name, value] of Object.entries({ viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', 'stroke-width': 1.7, 'stroke-linecap': 'round', 'stroke-linejoin': 'round', 'aria-hidden': 'true' })) svg.setAttribute(name, value);
  path.setAttribute('d', line);
  svg.append(path);
  return svg;
}

const link = ([path, name, line]) => make('a', { href: path, 'aria-current': path === here ? 'page' : null }, line && icon(line), name);

/** 모든 화면의 위와 아래. 직원 화면의 파일 이름은 desk나 gate로 시작하고, 메뉴는 누구인지 안 다음에 그린다. 휴대전화에서 손님 메뉴는 화면 아래에 붙는다. */
export function header() {
  const staff = /^(desk|gate)/.test(file);
  const [guide, other] = [['guide.html', '이용 안내'], staff ? ['index.html', '손님 화면'] : ['desk.html', '직원 화면']];
  document.body.classList.toggle('desk', staff);
  const main = find('main');
  main.id = 'main';
  main.tabIndex = -1;
  document.body.prepend(
    make('a', { class: 'skip', href: '#main' }, '본문으로 건너뛰기'),
    make('header', { class: 'top' }, make('div', { class: 'wrap' },
      make('a', { class: 'name', href: staff ? 'desk.html' : 'index.html' }, staff ? 'ZX항공 직원' : 'ZX항공'),
      file !== LOGIN && make('nav', { 'aria-label': '화면' }, !staff && GUEST.map(link)),
      make('div', { class: 'side' }, (staff ? [other] : [guide, other]).map(link)))),
    make('aside', { class: 'wrap notice', 'aria-label': '연습용 사이트' }, make('p', {}, '공부하려고 만든 연습용 사이트입니다. 실제 항공권은 발권되지 않습니다. ', file !== 'tour.html' && make('a', { href: 'tour.html' }, '2분 둘러보기'))));
  document.body.append(make('p', { id: 'voice', class: 'unseen', role: 'status' }));
  if (sessionStorage.getItem('tour') && file !== 'tour.html') import('./steps.js').then(({ steps }) => find('.notice').after(steps(file)));
  document.body.append(make('footer', {}, make('div', { class: 'wrap' },
    make('p', {}, 'ZX항공은 예약 시스템을 공부하려고 지어낸 항공사입니다. 실제 항공사나 여행사와 관계가 없고, 카드 결제와 문자도 실제로 나가지 않습니다.'),
    make('nav', { 'aria-label': '더 보기' }, [guide, ['planes.html', '비행기와 좌석'], ['news.html', '공지사항'], ['tour.html', '2분 둘러보기'], other, [CODE, '코드 보기']].map(([path, name]) => make('a', { href: path }, name))))));
  return staff && file !== LOGIN ? enter() : undefined;
}

// ---------- 들어온 직원 ----------

const never = new Promise(() => {});   // 다른 화면으로 옮겨 가는 동안에는 답을 주지 않는다. 그러면 떠나는 화면에 오류가 비치지 않는다
let staff, pages;   // 들어온 직원과 그 직원에게 열린 화면

function login(next) {
  location.replace(LOGIN + (next ? `?next=${encodeURIComponent(next)}` : ''));
  return never;
}

export async function leave(next) {
  await api('POST', '/staff/logout');
  return login(next);
}

/** 직원 화면은 자료를 읽기 전에 누구인지부터 묻는다. 메뉴를 가리는 것은 편하라고 하는 일이고, 막는 일은 서버(StaffSecurity)가 한다. */
async function enter() {
  staff = await api('GET', '/staff/me');
  pages = STAFF.filter(([, , ...duties]) => duties.some(duty => staff.duties.includes(duty)));
  if (!pages.some(([path]) => path === here)) {
    if (file !== 'desk.html' || !pages.length) return closed();
    location.replace(pages[0][0]);   // 손님 화면의 ‘직원 화면’은 누구에게나 desk.html이라, 맡은 일의 첫 화면으로 보낸다
    return never;
  }
  const menu = find('.top nav');
  fill(menu, pages.map(([path, name]) => link([path, name])));
  // 휴대전화에서는 메뉴가 옆으로 밀리는 한 줄이라, 지금 화면의 이름이 가운데에 오게 밀어 둔다.
  const now = menu.querySelector('[aria-current]');
  menu.scrollLeft += now.getBoundingClientRect().left + (now.offsetWidth - menu.clientWidth) / 2;
  find('.top .side').append(make('span', {}, staff.name), make('button', { type: 'button', class: 'link', onclick: () => leave() }, '나가기'));
  untouched();
  return { ...staff, on: duty => staff.duties.includes(duty) };
}

function closed() {
  const [path, name] = pages[0] ?? ['index.html', '손님'];
  fill(find('main'), make('h1', {}, '맡은 일이 아닙니다'),
    make('p', { class: 'lead' }, `${staff.name}에게는 열리지 않는 화면입니다. ${pages.length ? `지금 맡은 일은 ${staff.duties.map(duty => DUTY[duty]).join(', ')}입니다.` : '아직 맡은 일이 없습니다.'}`),
    make('p', { class: 'actions' }, make('a', { class: 'button', href: path }, `${name} 화면으로 가기`), make('button', { type: 'button', class: 'link', onclick: () => leave(address()) }, '다른 직원으로 들어가기')));
  return never;
}

/** 1초마다 다시 읽는 화면은 서버가 보기에 늘 쓰는 중이라 30분이 지나도 닫히지 않는다. 그래서 사람의 손이 닿은 때를 여기서 센다. 다른 탭에서 일하고 있으면 그것도 센다. */
function untouched() {
  const touch = () => localStorage.setItem('touched', Date.now());
  touch();
  ['pointerdown', 'keydown', 'wheel'].forEach(what => addEventListener(what, touch, { passive: true }));
  const soon = make('div', { class: 'soon', role: 'alert' });   // 읽기만 하던 사람도 나가기 1분 전에 알고 이어서 일할 수 있다
  document.body.append(soon);
  setInterval(() => {
    const idle = Date.now() - localStorage.getItem('touched');
    if (idle > 30 * 60000) leave(address());
    else if (idle < 29 * 60000) fill(soon);
    else if (!soon.firstChild) fill(soon, make('p', {}, '30분 동안 손을 대지 않아 1분 뒤에 나갑니다.'), make('button', { type: 'button', class: 'button', onclick: () => { fill(soon); api('GET', '/staff/me').catch(() => {}); } }, '계속 일하기'));
  }, 5000);
}

/** 방금 만든 예약을 다음 화면에서 바로 열 수 있게 이 탭에만 적어 둔다. first는 가장 먼저 탈 편이다. */
export const remember = (locator, lastName, first) => sessionStorage.setItem('booking', JSON.stringify({ locator, lastName, flightNo: first?.flightNo, day: first?.departureAt.slice(0, 10) }));
export const remembered = () => JSON.parse(sessionStorage.getItem('booking') ?? 'null');
