import { CODE, api, fill, find, header, make, sub } from './common.js';
import { chart, figure, keys, ms, ticks } from './chart.js';
import { ABOUT, crowd } from './crowd.js';

await header();

const KIND = { SEARCH: '항공편과 값 찾기', LINE: '특가 줄 서기', BOOK: '예약', PAY: '결제와 환불', BOARD: '탑승 수속과 탑승', DESK: '직원의 일', AIR: 'AIR' };
const count = n => n.toLocaleString('ko-KR');
const most = values => Math.max(0, ...values.filter(v => v != null));
const time = at => new Date(at * 1000).toISOString().slice(11, 19);
const seconds = iso => Math.floor(Date.parse(iso + 'Z') / 1000);   // 서버가 준 한국 시각을 그대로 셈에 쓴다

// ---------- 그림 넷. 하나를 가리키면 넷이 같은 1초를 보여 준다 ----------

let seen, from;
const point = at => { const i = at == null ? null : Math.min(299, Math.floor(at - from)); for (const p of plots) { p.chart.point(at == null ? null : from + i + 0.5); p.read(i); } };

function plot(title, names, spec, words) {
  const { node, plot, value } = figure(title, names && keys(names));
  const drawn = chart(plot, { onPoint: point });
  return { node, chart: drawn, show: () => drawn.show({ from, to: from + 300, name: title, marks: minutes(), ...spec(seen.seconds) }), read: i => { value.textContent = i == null ? words(seen.seconds) : `${time(from + i)} ${words(seen.seconds, i)}`; } };
}
const minutes = () => Array.from({ length: 5 }, (_, i) => (Math.ceil(from / 60) + i) * 60).filter(at => at <= from + 300).map(at => [at, time(at).slice(0, 5)]);
const points = values => values.map((value, i) => [from + i + 0.5, value]);

const plots = [
  plot('1초에 받은 요청', null, s => ({ steps: ticks(most(s.requests)), lines: [{ points: points(s.requests), kind: 'main', area: true }, { points: points(s.failed.map(n => n || null)), kind: 'bad' }] }),
    (s, i) => i == null ? `가장 많을 때 ${count(most(s.requests))}건` : `${count(s.requests[i])}건${s.failed[i] ? `, 실패 ${count(s.failed[i])}건` : ''}`),
  plot('우리 서버가 답하는 데 쓴 시간', [['main', '절반'], ['pale', '100건 가운데 95건']], s => ({ steps: ticks(most(s.slow)), lines: [{ points: points(s.slow), kind: 'pale' }, { points: points(s.median), kind: 'main' }] }),
    (s, i) => i == null ? `가장 느릴 때 ${ms(most(s.median))}, ${ms(most(s.slow))}` : s.requests[i] ? `${ms(s.median[i])}, ${ms(s.slow[i])}` : '요청 없음'),
  plot('데이터베이스 연결', [['main', '쓰는 연결'], ['bad', '연결을 기다리는 요청']], s => ({ steps: ticks(Math.max(connections, most(s.pending))), limit: [connections, `연결 ${connections}개`], lines: [{ points: points(s.active), kind: 'main', area: true }, { points: points(s.pending.map(n => n || null)), kind: 'bad' }] }),
    (s, i) => i == null ? `가장 많을 때 ${most(s.active)}개, ${most(s.pending) ? `기다린 요청 ${count(most(s.pending))}건` : '기다린 요청 없음'}` : `${s.active[i]}개, 기다리는 요청 ${count(s.pending[i])}건`),
  plot('특가 줄에서 기다리는 손님', null, s => ({ steps: ticks(most(s.waiting)), lines: [{ points: points(s.waiting), kind: 'main', area: true }] }),
    (s, i) => i == null ? most(s.waiting) ? `가장 많을 때 ${count(most(s.waiting))}명` : '줄 선 손님 없음' : `${count(s.waiting[i])}명`),
];
fill(find('#charts'), plots.map(p => p.node));

// ---------- 글과 표 ----------

let connections = 20;
const table = (names, rows) => make('table', {}, make('thead', {}, make('tr', {}, names.map((n, i) => make('th', { class: i ? 'right' : null }, n)))), make('tbody', {}, rows.map(cells => make('tr', {}, cells.map((c, i) => make('td', { class: i ? 'right' : null }, c))))));

const numbers = find('#numbers');
function list() {
  if (!numbers.open) return;
  const s = seen.seconds, sum = values => values.reduce((a, b) => a + b, 0);
  fill(find('.scroll', numbers), table(['때', '요청', '실패', '절반', '100건 중 95건', '쓰는 연결', '기다린 요청', '특가 줄'], Array.from({ length: 30 }, (_, i) => {
    const cut = values => values.slice(i * 10, i * 10 + 10), time10 = values => cut(values).some(v => v != null) ? ms(most(cut(values))) : '없음';
    return [time(from + i * 10), count(sum(cut(s.requests))), count(sum(cut(s.failed))), time10(s.median), time10(s.slow), `${most(cut(s.active))}`, count(most(cut(s.pending))), count(most(cut(s.waiting)))];
  })));
}
numbers.addEventListener('toggle', list);

function show(screen) {
  connections = screen.connections;
  seen = screen.report;
  from = seconds(seen.until) - 300;
  const { all, kinds, outside, statements } = seen;
  find('#said').textContent = all.requests ? `${time(from).slice(0, 5)}부터 5분 동안 요청 ${count(all.requests)}건에 답했습니다. 절반은 ${ms(all.median)}, 100건 가운데 95건은 ${ms(all.slow)} 안에 답했고 ${all.failed ? `${count(all.failed)}건은 실패했습니다` : '실패한 요청은 없습니다'}.`
    : '지난 5분 동안 온 요청이 없습니다. 다른 창에서 항공편을 찾아 보면 여기에 보입니다.';
  for (const p of plots) { p.show(); p.read(null); }
  list();
  fill(find('#kinds'), table(['갈래', '요청', '절반', '100건 중 95건', '실패'], kinds.map(k => [KIND[k.kind], `${count(k.requests)}건`, ms(k.median), ms(k.slow), k.failed ? `${count(k.failed)}건` : '없음'])));
  find('#companies').hidden = !outside.length;
  fill(find('#companies .scroll'), table(['회사', '부른 횟수', '절반', '100건 중 95건', '답을 못 받음'], outside.map(c => [c.name, `${count(c.calls)}번`, ms(c.median), ms(c.slow), c.lost ? `${count(c.lost)}번` : '없음'])));
  fill(find('#sql'), table(['SQL', '횟수', '한 번에', '가장 오래'], statements.map(s => [make('a', { href: `${CODE}/blob/main/src/main/${s.file}` }, s.name), `${count(s.count)}번`, ms(s.mean), ms(s.max)])));
}

let pointing = false;   // 가리키고 있는 동안에는 그림이 옆으로 흐르지 않게 멈춘다
find('#charts').addEventListener('pointerenter', () => { pointing = true; });
find('#charts').addEventListener('pointerleave', () => { pointing = false; });

async function refresh() {
  if (!document.hidden && !pointing) {
    try { show(await api('GET', '/desk/watch')); } catch (error) { fill(find('#said'), make('span', { class: 'error' }, error.message)); }
  }
  setTimeout(refresh, 1000);
}

find('#slow').href = `${CODE}/blob/main/docs/${encodeURIComponent('느린-쿼리.md')}`;
find('#about').textContent = ABOUT;
crowd(find('#crowd'));
refresh();
