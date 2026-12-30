import { api, fill, find, header, make, won } from './common.js';
import { KIND, seatMap } from './seatmap.js';

header();

/** 비행기들을 같은 비율로 그려 길이와 너비, 자리가 놓인 모양을 견주어 볼 수 있게 한다. */
async function load() {
  const [planes, { seat }] = await Promise.all([api('GET', '/planes'), api('GET', '/guide')]);
  const drawn = planes.map(({ cabin, flightNos }) => {
    const { map, seats } = seatMap(cabin, ({ kind, about }) => ({ kind: kind.toLowerCase(), says: [KIND[kind], about, won(seat[kind])].filter(Boolean).join(', ') }), null, kind => [KIND[kind], won(seat[kind])].filter(Boolean).join('\n'));
    const count = Object.entries(KIND).map(([kind, name]) => [name, seats.filter(s => s.kind === kind).length]).filter(([, n]) => n).map(([name, n]) => `${name} ${n}석`);
    return make('section', { class: 'plane' }, make('h2', {}, cabin.aircraft, ' ', make('span', {}, `${cabin.capacity}석`)), make('p', { class: 'num' }, flightNos.join(', ')), make('p', { class: 'small soft num' }, count.join(', '), cabin.rear.includes('타는 문') && '. 뒷문으로 타고 내립니다.'), map);
  });
  const longest = Math.max(...drawn.map(section => Number(find('.seats', section).style.getPropertyValue('--length'))));
  fill(find('#lead'), `지금 다니는 비행기는 ${planes.length}가지입니다. 같은 `, make('span', { class: 'whole' }, '737-800이라도'), ' 앞쪽에 넓은 자리를 둔 비행기가 따로 있어 좌석 수가 다릅니다. 굵은 선은 문과 비상구입니다. 탑승 수속을 할 때는 넓은 자리만 빼고 무료로 고르고, 그 전에 정해 두려면 ',
    `${Object.entries(KIND).map(([kind, name]) => `${name} ${won(seat[kind])}`).join(', ')}, 나머지 ${won(seat.PLAIN)}에 삽니다.`);
  fill(find('#fleet'), make('div', { class: 'fleet', style: `--longest: ${longest}` }, drawn));
}

load().catch(error => fill(find('#fleet'), make('p', { class: 'error' }, error.message)));
