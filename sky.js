// 지도 위의 노선과 지금 떠 있는 비행기. 지도는 korea.svg이고, 여기서는 그 위에 같은 자로 덧그린다.
import { AIRPORT, clock, fill, koreaNow, later, left } from './common.js';

const WIDE = 638, TALL = 560;
const SPOT = { GMP: [201.6, 105.8], PUS: [374.9, 342.8], CJU: [177.2, 509.1] };
/** 공항 이름을 점에서 얼마나 떨어뜨리는지. 편명은 비행기의 옆에 붙으므로 뭍의 공항은 이름을 점 위에 올린다. */
const NAME = { GMP: [0, -20, 'middle'], PUS: [0, -20, 'middle'], CJU: [44, 30] };
const ROUTES = [['GMP', 'CJU'], ['CJU', 'GMP'], ['PUS', 'CJU'], ['CJU', 'PUS']];
const PLANE = 'M12 2.6c1 0 1.5 1.2 1.5 2.7V9l7.2 4.2v2l-7.2-2.1v3.6l2.1 1.6v1.5L12 18.8l-3.6 1v-1.5l2.1-1.6v-3.6l-7.2 2.1v-2L10.5 9V5.3c0-1.5.5-2.7 1.5-2.7z';

function draw(tag, values, ...children) {
  const node = document.createElementNS('http://www.w3.org/2000/svg', tag);
  for (const [name, value] of Object.entries(values)) if (value != null) node.setAttribute(name, value);
  node.append(...children.filter(Boolean));
  return node;
}

/** 두 공항을 잇는 활. 가는 길과 오는 길이 겹치지 않게 가는 방향의 왼쪽으로 부푼다. */
function arc(from, to) {
  const [[ax, ay], [bx, by]] = [SPOT[from], SPOT[to]], bend = 0.17;
  const [cx, cy] = [(ax + bx) / 2 + (by - ay) * bend, (ay + by) / 2 - (bx - ax) * bend];
  return { path: `M${ax} ${ay}Q${cx.toFixed(1)} ${cy.toFixed(1)} ${bx} ${by}`,
    at: t => [[ax, cx, bx], [ay, cy, by]].map(([a, c, b]) => (1 - t) ** 2 * a + 2 * (1 - t) * t * c + t * t * b),
    heading: t => Math.atan2((1 - t) * (cy - ay) + t * (by - cy), (1 - t) * (cx - ax) + t * (bx - cx)) * 180 / Math.PI + 90 };
}

/** 편명은 활이 부푼 쪽에 적는다. 그래야 옆 노선과 겹치지 않는다. */
const outer = f => SPOT[f.destination][1] > SPOT[f.origin][1] ? 1 : -1;

const leaves = f => later(f.departureAt, f.delayMinutes), lands = f => later(f.arrivalAt, f.delayMinutes);
const seconds = (from, to) => (new Date(to) - new Date(from)) / 1000;
const flown = (f, now) => seconds(leaves(f), now) / seconds(leaves(f), lands(f));
const way = f => `${AIRPORT[f.origin]}에서 ${AIRPORT[f.destination]}로`;

/** 지금 떠 있는 편과, 다음에 뜰 편. */
function aloft(flights, now) {
  const going = flights.filter(f => f.state !== 'CANCELLED');
  return { up: going.filter(f => leaves(f) <= now && now < lands(f)), next: going.filter(f => leaves(f) > now).sort((a, b) => leaves(a) < leaves(b) ? -1 : 1)[0] };
}

/** 지도 그림. 떠 있는 편이 없으면 다음에 뜰 편을 떠날 공항에 세워 둔다. */
export function map(target, flights, now = koreaNow()) {
  const { up, next } = aloft(flights, now);
  const planes = up.length ? up.map(f => [f, flown(f, now)]) : next ? [[next, 0]] : [];
  const busy = ([from, to]) => planes.some(([f]) => f.origin === from && f.destination === to);
  fill(target, draw('svg', { viewBox: `0 0 ${WIDE} ${TALL}`, 'aria-hidden': 'true' },
    draw('image', { href: 'korea.svg', width: WIDE, height: TALL }),
    ...ROUTES.map(route => draw('path', { class: busy(route) ? 'route busy' : 'route', d: arc(...route).path })),
    ...planes.filter(([, t]) => t > 0).map(([f, t]) => draw('path', { class: 'flown', d: arc(f.origin, f.destination).path, pathLength: 1, 'stroke-dasharray': `${t.toFixed(4)} 1` })),
    ...Object.entries(SPOT).flatMap(([code, [x, y]]) => [draw('circle', { cx: x, cy: y, r: 5 }), draw('text', { x: x + NAME[code][0], y: y + NAME[code][1], 'text-anchor': NAME[code][2] }, AIRPORT[code])]),
    ...planes.map(([f, t]) => {
      const { at, heading } = arc(f.origin, f.destination), [x, y] = at(t);
      return draw('g', { transform: `translate(${x.toFixed(1)} ${y.toFixed(1)})` },
        draw('path', { class: 'plane', d: PLANE, transform: `rotate(${heading(t).toFixed(1)}) scale(1.5) translate(-12 -11.5)` }),
        draw('text', { class: 'no', x: outer(f) * 24, y: 5, 'text-anchor': outer(f) > 0 ? 'start' : 'end' }, f.flightNo));
    })));
}

/** 지도에 보이는 것을 글로 옮긴 것. */
export function caption(flights, now = koreaNow()) {
  const { up, next } = aloft(flights, now);
  if (up.length === 1) return `지금 ${up[0].flightNo}편이 ${way(up[0])} 가고 있습니다. ${left(Math.ceil(seconds(now, lands(up[0])) / 60) * 60)} 뒤에 내립니다.`;
  if (up.length) return `지금 ${up.map(f => `${f.flightNo}편이 ${way(f)}`).join(', ')} 가고 있습니다.`;
  if (!next) return '';
  const first = `${clock(leaves(next))}에 ${way(next)} 떠나는 ${next.flightNo}편입니다.`;
  return next.departureAt.slice(0, 10) === now.slice(0, 10) ? `지금은 모든 비행기가 땅에 있습니다. 다음 편은 ${first}` : `오늘 뜰 편은 모두 떴습니다. 내일 첫 편은 ${first}`;
}
