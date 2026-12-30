// 화면들이 함께 쓰는 작은 도구. 글자는 모두 textContent로 넣으므로 서버가 준 글이 HTML로 해석되지 않는다.

export const AIRPORT = { GMP: '김포', PUS: '부산', CJU: '제주' };
export const TYPE = { ADULT: '어른', CHILD: '어린이', HELD_INFANT: '유아' };
export const ITEM = { BP: '공항시설사용료', YQ: '유류할증료', OB: '예매수수료', CP: '변경 수수료' };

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

/** 표 칸 안에서 아래에 작게 덧붙이는 설명. */
export const sub = (...text) => make('span', { class: 'sub' }, ...text);

/** 닿지 않거나, 서버가 바뀌는 사이에 앞의 균형기가 JSON이 아닌 글을 주면 OFFLINE이다. */
async function send(method, path, body, headers) {
  try {
    const response = await fetch('/api' + path, {
      method,
      headers: body === undefined ? headers : { 'Content-Type': 'application/json', ...headers },
      body: body === undefined ? undefined : JSON.stringify(body),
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
      const why = answer?.code ? answer.detail : response.status < 500 ? '요청을 처리하지 못했습니다. 적은 내용을 확인해 주세요.' : '서버에 문제가 생겨 처리하지 못했습니다. 잠시 뒤에 다시 눌러 주세요.';
      throw Object.assign(new Error(why), { code: answer?.code ?? response.status, unsure: response.status >= 500 });
    } catch (error) {
      if (error.code !== 'OFFLINE' || !safe || tries === 3) throw error;
      await new Promise(done => setTimeout(done, 1000 * 2 ** tries));
    }
  }
}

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

/** 한국 날짜로 오늘에서 며칠 뒤. */
export function dayAfter(days) {
  const today = new Date().toLocaleDateString('sv-SE', { timeZone: 'Asia/Seoul' });
  const moved = new Date(today + 'T00:00:00Z');
  moved.setUTCDate(moved.getUTCDate() + days);
  return moved.toISOString().slice(0, 10);
}

/** 지연까지 셈한 시각. */
export function later(iso, minutes) {
  const moved = new Date(iso + 'Z');
  moved.setUTCMinutes(moved.getUTCMinutes() + minutes);
  return moved.toISOString().slice(0, 19);
}

/** 남은 초를 3시간 5분, 4분 20초처럼 적는다. */
export function left(seconds) {
  const s = Math.max(0, Math.floor(seconds));
  const [big, small, n, m] = s >= 86400 ? ['일', '시간', s / 86400, s % 86400 / 3600] : s >= 3600 ? ['시간', '분', s / 3600, s % 3600 / 60] : ['분', '초', s / 60, s % 60];
  return [[n, big], [m, small]].map(([count, unit]) => [Math.floor(count), unit]).filter(([count, unit]) => count || (s < 60 && unit === '초')).map(([count, unit]) => count + unit).join(' ');
}

/** 버튼이 일하는 동안 두 번 눌리지 않게 하고, 실패하면 까닭을 옆에 적는다. */
export async function press(button, message, work) {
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
}

// 주소는 모두 상대 주소로 적는다. 서버가 아니라 정적 파일로 올린 체험판(trial/)에서도 같은 화면을 쓴다.
const PAGES = [['index.html', '예약'], ['sale.html', '특가'], ['trip.html', '내 예약'], ['air.html', 'AIR에게 묻기'], ['desk.html', '직원']];
const here = location.pathname.split('/').pop() || 'index.html';

/** 모든 화면의 위쪽. */
export function header() {
  document.body.prepend(
    make('p', { class: 'notice' }, make('span', { class: 'wrap', style: 'display:block' }, '공부하려고 만든 연습용 사이트입니다. 실제 항공권은 발권되지 않습니다.')),
    make('header', { class: 'wrap top' },
      make('a', { class: 'name', href: 'index.html' }, 'ZX항공'),
      make('nav', { 'aria-label': '화면' }, PAGES.map(([path, name]) =>
        make('a', { href: path, 'aria-current': path === here ? 'page' : null }, name)))));
}

/** 방금 만든 예약을 다음 화면에서 바로 열 수 있게 이 탭에만 적어 둔다. */
export const remember = (locator, lastName) => sessionStorage.setItem('booking', JSON.stringify({ locator, lastName }));
export const remembered = () => JSON.parse(sessionStorage.getItem('booking') ?? 'null');
