import { AIRPORT, api, clock, dayName, fill, find, header, later, make, moment, press } from './common.js';
import { legend, plane, seatMap } from './seatmap.js';

await header();

const flightId = Number(new URLSearchParams(location.search).get('flight'));
const last = find('#last');
let view, drawn, latest;   // latest는 방금 태운 자리

const leaves = () => later(view.flight.departureAt, view.flight.delayMinutes);
const passed = iso => new Date(iso + '+09:00') <= Date.now();

async function read() {
  try {
    view = await api('GET', `/gates/${flightId}`);
  } catch (error) {
    if (!view) fill(find('#head'), make('p', { class: 'error' }, error.message));
    setTimeout(read, 5000);
    return;
  }
  show();
  setTimeout(read, passed(leaves()) || view.flight.cancelled ? 10000 : 1000);
}

function show() {
  const f = view.flight;
  const here = Object.fromEntries(view.seats.map(s => [s.seatNo, s]));
  const boarded = view.seats.filter(s => s.boardedAt).length;
  const waiting = view.seats.filter(s => !s.boardedAt);
  const gone = passed(leaves());
  const opens = later(f.departureAt, -24 * 60);
  fill(find('#head'),
    make('h1', {}, `${f.flightNo} ${AIRPORT[f.origin]}에서 ${AIRPORT[f.destination]}로, ${dayName(f.departureAt)} ${clock(leaves())}`),
    f.cancelled ? make('p', { class: 'lead' }, '결항한 편입니다.')
      : !passed(opens) ? make('p', { class: 'lead' }, `${plane(f.flightNo, view.cabin)} 항공권을 가진 손님은 ${view.ticketed}명입니다. 탑승 수속은 ${moment(opens)}에 열립니다.`)
        : [make('p', { class: 'now num', style: 'margin-top: 16px' }, make('b', {}, boarded), `명 탑승`),
          make('p', { class: 'lead' }, gone ? `비행기가 떠났습니다. 항공권을 가진 ${view.ticketed}명 가운데 ${view.ticketed - boarded}명이 타지 않았습니다.`
            : `항공권을 가진 ${view.ticketed}명 가운데 수속하지 않은 손님이 ${view.ticketed - view.seats.length}명, 수속하고 아직 타지 않은 손님이 ${waiting.length}명입니다. ${passed(later(leaves(), -30)) ? '' : `수속은 ${clock(later(leaves(), -30))}에 닫고, `}탑승은 ${clock(later(leaves(), -10))}에 마감합니다.`)]);
  find('#scan').hidden = gone || f.cancelled || !passed(opens);

  if (!drawn && passed(opens)) {
    drawn = seatMap(view.cabin, ({ no, kind }) => {
      const s = drawn?.here[no] ?? here[no];
      return !s ? { kind: 'free', says: kind === 'EXIT' ? '비상구 옆, 빈자리' : '빈자리' } : { kind: s.boardedAt ? 'mine' : 'came', says: `${s.name}, ${s.boardedAt ? `${clock(s.boardedAt)} 탑승` : '아직 타지 않음'}` };
    });
    fill(find('#plane'), make('div', {}, drawn.map), legend(['free', '빈자리'], ['came', '수속함'], ['mine', '탑승함']), practice());
  }
  if (drawn) {
    drawn.here = here;
    drawn.update();
    drawn.map.querySelector(`[data-seat="${latest}"]`)?.classList.add('latest');
    find('#practice').hidden = gone || f.cancelled;
  }
  fill(find('#missing'), !gone && waiting.length > 0 && [make('h2', {}, '아직 타지 않은 손님'), make('ul', { class: 'waiting num' }, waiting.sort((a, b) => a.sequenceNo - b.sequenceNo).map(s =>
    make('li', {}, make('b', {}, s.seatNo), ` ${s.name}`, s.infants > 0 && ', 유아 1명')))]);
}

function practice() {
  const problem = make('span', { class: 'error', role: 'alert' });
  const act = (name, what) => {
    const button = make('button', { type: 'button', class: 'link', onclick: () => press(button, problem, () => api('POST', `/practice/flights/${flightId}/${what}`)) }, name);
    return button;
  };
  return make('p', { id: 'practice', class: 'small' }, act('연습용 손님 수속하기', 'check-in'), act('연습용 손님 태우기', 'board'), problem);
}

async function scan(code) {
  try {
    const seat = await api('POST', `/gates/${flightId}/scan`, { code });
    latest = seat.seatNo;
    last.className = '';
    fill(last, make('b', { class: 'num' }, seat.seatNo), ` ${seat.name}`, seat.infants > 0 && ', 유아 1명', ' 탑승');
  } catch (error) {
    last.className = 'error';
    last.textContent = error.message;
  }
}

/** 탑승권을 읽는 기계는 글자를 치고 엔터를 누르는 자판처럼 움직인다. 그래서 칸을 비우고 다음 손님을 기다린다. */
find('#scan').addEventListener('submit', event => {
  event.preventDefault();
  const box = event.target.elements.code;
  scan(box.value);
  box.value = '';
  box.focus();
});

// ---------- 카메라 ----------

const camera = find('#camera');
const video = find('#video');

/** QR 코드를 스스로 읽을 줄 아는 브라우저에서만 단추를 보여 준다. */
if ('BarcodeDetector' in window) BarcodeDetector.getSupportedFormats().then(formats => camera.hidden = !formats.includes('qr_code'));

camera.addEventListener('click', async () => {
  if (video.srcObject) return stop();
  try {
    video.srcObject = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' } });
  } catch {
    last.className = 'error';
    last.textContent = '카메라를 쓸 수 없습니다. 브라우저에서 카메라를 허락했는지 확인해 주세요.';
    return;
  }
  video.hidden = false;
  camera.textContent = '카메라 끄기';
  await video.play();
  const reader = new BarcodeDetector({ formats: ['qr_code'] });
  let before;   // 같은 탑승권을 계속 들고 있어도 한 번만 찍는다
  while (video.srcObject && !find('#scan').hidden) {
    const [found] = await reader.detect(video);
    if (found && found.rawValue !== before) await scan(before = found.rawValue);
    await new Promise(done => setTimeout(done, 200));
  }
  stop();
});

function stop() {
  video.srcObject?.getTracks().forEach(track => track.stop());
  video.srcObject = null;
  video.hidden = true;
  camera.textContent = '카메라로 읽기';
}

// 편을 고르지 않고 주소만 열면 갈 곳을 알려 준다
if (flightId) read();
else fill(find('#head'), make('h1', {}, '탑승구'),
  make('p', { class: 'lead' }, '어느 편의 탑승구인지 정해지지 않았습니다. ', make('a', { href: 'desk.html' }, '운항'), '에서 편 번호를 누르고 탑승구 열기를 누르면 열립니다.'));
