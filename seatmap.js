import { fill, make } from './common.js';

const LETTERS = 'ABCDEF';
const PLACE = { A: '창가', B: '가운데', C: '통로', D: '통로', E: '가운데', F: '창가' };

export const place = seatNo => PLACE[seatNo.at(-1)];
export const rowOf = seatNo => parseInt(seatNo, 10);

/** 자리의 모습마다 무슨 뜻인지. */
export const legend = (...kinds) => make('p', { class: 'small soft legend' }, kinds.map(([kind, name]) => make('span', {}, make('i', { class: kind }), name)));

/**
 * 좌석표. 넓은 화면에서는 비행기를 눕히고 좁은 화면에서는 세운다. 기수는 왼쪽이거나 위쪽이다.
 * look(좌석)은 그 자리의 모습(kind), 읽어 줄 말(says), 누를 수 있는지(open)를 주고, update()를 부르면 모두 다시 묻는다.
 */
export function seatMap({ capacity, exitRow }, look, pick) {
  const at = (row, line) => `--row: ${row + 1}; --wide: ${line === 8 ? 8 : 8 - line}; --tall: ${line}`;
  const line = letter => LETTERS.indexOf(letter) + (letter > 'C' ? 2 : 1);   // 4번째 줄은 통로
  const rows = Math.ceil(capacity / LETTERS.length);
  const seats = Array.from({ length: capacity }, (_, i) => `${Math.floor(i / LETTERS.length) + 1}${LETTERS[i % LETTERS.length]}`).map(no => {
    const node = make(pick ? 'button' : 'i', { type: pick && 'button', style: at(rowOf(no), line(no.at(-1))), onclick: () => pick(no) });
    return { no, node };
  });
  const label = (text, row, l) => make('span', { style: at(row, l), 'aria-hidden': 'true' }, String(text));
  const map = make('div', { class: 'seats', role: 'group', 'aria-label': '좌석표' });
  fill(map, [...LETTERS].map(letter => label(letter, 0, line(letter))), Array.from({ length: rows }, (_, i) => label(i + 1, i + 1, 4)), label('비상구', exitRow, 8), seats.map(s => s.node));
  const update = () => seats.forEach(({ no, node }) => {
    const { kind, says, open } = look(no);
    node.className = kind;
    if (pick) node.disabled = !open;
    node.title = `${no} ${place(no)}${says ? `, ${says}` : ''}`;
    node.setAttribute(pick ? 'aria-label' : 'data-seat', pick ? node.title : no);
    if (pick) node.setAttribute('aria-pressed', String(kind === 'mine'));
  });
  update();
  return { map, update };
}
