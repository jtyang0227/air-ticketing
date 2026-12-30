// 8,000명을 한꺼번에 보낸 두 번의 기록(crowd.json)을 같은 눈금에 나란히 그린다. 기록은 load/SaleDay.java가 남긴다.
import { chart, figure, ms, ticks } from './chart.js';
import { fill, make, unseen } from './common.js';

export const ABOUT = '4석짜리 특가에 8,000명을 한꺼번에 보냈습니다. 그사이 다른 편을 사는 손님 100명이 얼마나 기다리는지가 중요합니다. 맨 처음 코드와 지금 코드를 같은 컴퓨터에서 다섯 번씩 재고, 가운데 값이 나온 한 번을 그렸습니다.';

const count = n => n.toLocaleString('ko-KR');

export async function crowd(box) {
  const runs = await (await fetch('crowd.json')).json(), end = Math.ceil(Math.max(...runs.map(r => r.waiting.length)) / 10) * 1000;
  const marks = Array.from({ length: Math.floor(end / 2000) + 1 }, (_, i) => [i * 2000, i ? `${i * 2}초` : '열린 때']);
  const columns = runs.map(run => {
    const others = figure('다른 편을 산 손님 100명', make('p', { class: 'soft small' }, '선 하나가 한 명이 누른 때부터 답을 받을 때까지입니다.')), crowded = figure('답을 기다리는 특가 손님');
    const plots = [chart(others.plot, { height: 232, onPoint: point }), chart(crowded.plot, { height: 150, onPoint: point })];
    const bars = run.others.map((waited, i) => [i * 10, i * 10 + waited]);   // 0.01초마다 한 명씩 눌렀다
    plots[0].show({ from: 0, to: end, name: '다른 편을 산 손님이 기다린 시간', marks, bars });
    plots[1].show({ from: 0, to: end, name: '답을 기다리는 특가 손님의 수', marks, steps: ticks(run.people), lines: [{ points: run.waiting.map((n, i) => [i * 100, n]), kind: 'main', area: true }] });
    function point(at) {
      plots.forEach(p => p.point(at));
      others.value.textContent = at == null ? `절반이 ${ms(run.median)} 넘게 기다림` : `${(at / 1000).toFixed(1)}초에 ${bars.filter(([from, to]) => from <= at && at < to).length}명이 기다림`;
      crowded.value.textContent = at == null ? `${(run.waiting.length / 10 - 0.1).toFixed(1)}초 만에 모두 답을 받음` : `${(at / 1000).toFixed(1)}초에 ${count(run.waiting[Math.round(at / 100)] ?? 0)}명`;
    }
    point(null);
    return make('div', {}, make('h3', {}, run.line ? '줄을 세우고 길을 나눈 지금' : '모두 데이터베이스로 가던 맨 처음'), others.node, crowded.node);
  });
  const rows = [['Oracle까지 간 특가 예약 요청', r => `${count(r.calls)}건`], ['데이터베이스 연결을 기다린 요청, 가장 많을 때', r => `${count(r.most)}건`], ['다른 편 손님의 절반이 기다린 시간', r => ms(r.median)], ['다른 편 손님의 느린 쪽 5%', r => ms(r.slow)]];
  fill(box, make('div', { class: 'pair twice' }, columns), make('table', { class: 'both' }, make('thead', {}, make('tr', {}, make('th', {}, unseen('잰 것')), make('th', { class: 'right' }, '맨 처음'), make('th', { class: 'right' }, '지금'))),
    make('tbody', {}, rows.map(([name, value]) => make('tr', {}, make('td', {}, name), runs.map(r => make('td', { class: 'right' }, value(r))))))));
}
