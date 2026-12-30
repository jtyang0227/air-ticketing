// 시간에 따라 변하는 값을 그리는 그림. 넓이에 맞춰 다시 그리고, 가리킨 때를 여러 그림이 함께 본다.
import { fill, make } from './common.js';

const draw = (name, values = {}, ...children) => {
  const node = document.createElementNS('http://www.w3.org/2000/svg', name);
  for (const [key, value] of Object.entries(values)) if (value != null) node.setAttribute(key, value);
  node.append(...children);
  return node;
};

/** 0에서 시작해 1, 2, 5의 열 배씩으로 떨어지는 눈금. 가장 큰 값이 맨 위 눈금을 넘지 않는다. */
export function ticks(most, whole = true) {
  const rough = Math.max(most, whole ? 1 : 0.1) / 3, unit = 10 ** Math.floor(Math.log10(rough));
  const step = Math.max(whole ? 1 : 0, [1, 2, 5, 10].map(n => n * unit).find(n => n >= rough * 0.999));
  return Array.from({ length: Math.ceil(Math.max(most, step) / step - 0.001) + 1 }, (_, i) => i * step);
}

/** 이어진 값끼리만 잇는다. 요청이 없던 때(null)에서는 선이 끊긴다. */
function paths(points, [x, y], base) {
  const runs = [];
  points.forEach(([at, value], i) => {
    if (value == null) return;
    if (!i || points[i - 1][1] == null) runs.push([]);
    runs.at(-1).push([x(at), y(value)]);
  });
  return runs.map(run => {
    const line = run.map(([a, b]) => `${a.toFixed(1)} ${b.toFixed(1)}`).join('L');
    return base == null ? `M${line}${run.length === 1 ? 'h.1' : ''}` : `M${run[0][0].toFixed(1)} ${base}L${line}L${run.at(-1)[0].toFixed(1)} ${base}Z`;
  }).join('');
}

/**
 * box 안에 그림 하나를 만든다. 돌려주는 show(spec)로 그리고, point(때)로 세로줄을 옮긴다.
 * spec: { from, to, marks: [[때, 글자]], steps, name, lines: [{ points, kind, area }], bars: [[시작, 끝]], limit: [값, 글자] }
 */
export function chart(box, { height = 168, onPoint } = {}) {
  const LEFT = 0, TOP = 18, BOTTOM = 26;
  let spec, scale, pointed = null;
  const svg = draw('svg', { height, role: 'img', class: 'plot' });
  fill(box, svg);

  function show(next = spec) {
    if (!next) return;
    spec = next;
    const width = Math.max(200, box.clientWidth), floor = height - BOTTOM, top = spec.steps?.at(-1) ?? 1;
    const x = at => LEFT + (at - spec.from) / (spec.to - spec.from) * (width - LEFT), y = value => floor - value / top * (floor - TOP);
    scale = { x, width, floor };
    svg.setAttribute('viewBox', `0 0 ${width} ${height}`);
    svg.setAttribute('width', width);
    svg.setAttribute('aria-label', spec.name);
    const grid = (spec.steps ?? []).map(value => draw('line', { x1: 0, x2: width, y1: y(value), y2: y(value), class: value ? 'grid' : 'grid floor' }));
    const values = (spec.steps ?? []).filter(Boolean).map(value => draw('text', { x: 0, y: y(value) - 5 }, value.toLocaleString('ko-KR')));
    const marks = spec.marks.map(([at, text]) => draw('text', { x: x(at), y: height - 6, 'text-anchor': x(at) < 24 ? 'start' : x(at) > width - 24 ? 'end' : 'middle' }, text));
    const areas = (spec.lines ?? []).filter(l => l.area).map(l => draw('path', { d: paths(l.points, [x, y], floor), class: `area ${l.kind}` }));
    const lines = (spec.lines ?? []).map(l => draw('path', { d: paths(l.points, [x, y]), class: `line ${l.kind}` }));
    const rows = spec.bars ?? [], each = (floor - TOP + 12) / Math.max(1, rows.length);
    const bars = rows.map(([from, to], i) => draw('line', { x1: x(from), x2: Math.max(x(from) + 1, x(to)), y1: 6 + (i + 0.5) * each, y2: 6 + (i + 0.5) * each, 'stroke-width': Math.max(1, each - 1), class: 'wait' }));
    const limit = spec.limit && spec.limit[0] <= top ? [draw('line', { x1: 0, x2: width, y1: y(spec.limit[0]), y2: y(spec.limit[0]), class: 'limit' }), draw('text', { x: width, y: y(spec.limit[0]) - 5, 'text-anchor': 'end' }, spec.limit[1])] : [];
    if (rows.length) grid.push(draw('line', { x1: 0, x2: width, y1: floor, y2: floor, class: 'grid floor' }));
    svg.replaceChildren(...grid, ...areas, ...limit, ...lines, ...bars, ...values, ...marks, draw('line', { y1: 0, y2: floor, class: 'cross', visibility: 'hidden' }));
    point(pointed);
  }

  function point(at) {
    pointed = at;
    const cross = svg.lastChild;
    if (!cross) return;
    cross.setAttribute('visibility', at == null ? 'hidden' : 'visible');
    if (at != null) for (const side of ['x1', 'x2']) cross.setAttribute(side, scale.x(at));
  }

  if (onPoint) {
    const at = event => spec && onPoint(spec.from + Math.min(1, Math.max(0, (event.clientX - svg.getBoundingClientRect().left) / scale.width)) * (spec.to - spec.from));
    svg.addEventListener('pointermove', at);
    svg.addEventListener('pointerdown', at);
    svg.addEventListener('pointerleave', () => onPoint(null));
  }
  new ResizeObserver(() => show()).observe(box);
  return { show, point };
}

/** 그림 위의 제목과 값. lines가 둘이면 선마다 이름을 붙인다. */
export function figure(title, ...more) {
  const value = make('span', { class: 'num' }), plot = make('div');
  return { value, plot, node: make('figure', { class: 'chart' }, make('figcaption', {}, make('b', {}, title), value), ...more, plot) };
}

export const ms = n => `${(n >= 10 ? Math.round(n) : n).toLocaleString('ko-KR')}ms`;
export const keys = names => make('p', { class: 'keys' }, names.map(([kind, name]) => make('span', {}, make('i', { class: kind }), name)));
