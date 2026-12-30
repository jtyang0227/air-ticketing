import { fill, make, redraw, speak } from './common.js';

const LETTERS = 'ABCDEF';
const PLACE = { A: '창가', B: '가운데', C: '통로', D: '통로', E: '가운데', F: '창가' };

export const place = seatNo => PLACE[seatNo.at(-1)];
export const rowOf = seatNo => parseInt(seatNo, 10);
export const rowsIn = capacity => Math.ceil(capacity / LETTERS.length);

/** 자리의 모습마다 무슨 뜻인지. */
export const legend = (...kinds) => make('p', { class: 'small soft legend' }, kinds.map(([kind, name]) => make('span', {}, make('i', { class: kind }), name)));

/**
 * 좌석표. 넓은 화면에서는 비행기를 눕히고 좁은 화면에서는 세운다. 기수는 왼쪽이거나 위쪽이다.
 * look(좌석)은 그 자리의 모습(kind), 읽어 줄 말(says), 누를 수 있는지(open)를 주고, update()를 부르면 모두 다시 묻는다.
 * marks([첫 줄, 끝 줄, 글])는 그 줄들 옆에 적을 말이다. 주지 않으면 비상구만 적는다.
 */
export function seatMap({ capacity, exitRow }, look, pick, marks) {
  const at = (row, line) => `--row: ${row + 1}; --wide: ${8 - line}; --tall: ${line}`;
  const line = letter => LETTERS.indexOf(letter) + (letter > 'C' ? 2 : 1);   // 4번째 줄은 통로
  const seats = Array.from({ length: capacity }, (_, i) => `${Math.floor(i / LETTERS.length) + 1}${LETTERS[i % LETTERS.length]}`).map(no => {
    const node = make(pick ? 'button' : 'i', { type: pick && 'button', style: at(rowOf(no), line(no.at(-1))), onclick: () => pick(no) });
    return { no, node };
  });
  const label = (text, row, l) => make('span', { style: at(row, l), 'aria-hidden': 'true' }, String(text));
  const map = make('div', { class: marks ? 'seats priced' : 'seats', role: 'group', 'aria-label': pick ? '좌석표. 화살표 키로 옮기고 스페이스 키로 고릅니다' : '좌석표', onkeydown: pick && move });
  const mark = ([from, to, text]) => make('span', { class: 'mark', style: `--row: ${from + 1} / ${to + 2}; --wide: 8; --tall: 8`, 'aria-hidden': 'true' }, text);
  fill(map, [...LETTERS].map(letter => label(letter, 0, line(letter))), Array.from({ length: rowsIn(capacity) }, (_, i) => label(i + 1, i + 1, 4)), (marks ?? [[exitRow, exitRow, '비상구']]).map(mark), seats.map(s => s.node));
  const update = () => { seats.forEach(({ no, node }) => {
    const { kind, says, open } = look(no);
    node.className = kind;
    if (pick) node.disabled = !open;
    node.title = `${no} ${place(no)}${says ? `, ${says}` : ''}`;
    node.setAttribute(pick ? 'aria-label' : 'data-seat', pick ? node.title : no);
    if (pick) node.setAttribute('aria-pressed', String(kind === 'mine'));
  }); if (pick) stop(); };

  /** 자리가 백 개 가까이 된다. 탭 키는 좌석표에 한 번만 서고, 그 안에서는 화살표 키로 옮긴다. */
  const usable = () => seats.map(s => s.node).filter(node => !node.disabled);
  function stop(at = usable().find(node => node.className === 'mine') ?? usable()[0]) {
    seats.forEach(({ node }) => { node.tabIndex = node === at ? 0 : -1; });
  }

  /** 누운 비행기와 선 비행기에서 화살표의 뜻이 달라지지 않게, 줄 번호가 아니라 화면에 놓인 자리로 다음 좌석을 찾는다. */
  function move(event) {
    const way = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] }[event.key];
    if (!way) return;
    event.preventDefault();
    const middle = node => { const box = node.getBoundingClientRect(); return [box.left + box.width / 2, box.top + box.height / 2]; };
    const [x, y] = middle(event.target);
    const near = usable().map(node => {
      const [dx, dy] = middle(node).map((value, i) => value - [x, y][i]);
      return { node, ahead: dx * way[0] + dy * way[1], aside: Math.abs(dx * way[1]) + Math.abs(dy * way[0]) };
    }).filter(seat => seat.ahead > 1).sort((a, b) => a.ahead + 3 * a.aside - b.ahead - 3 * b.aside)[0];
    if (!near) return;
    stop(near.node);
    near.node.focus();
  }

  update();
  return { map, update };
}

/** 자리에 앉는 사람들. 안고 타는 유아는 안은 어른에 붙인다. */
export const sitting = pnr => pnr.passengers.filter(p => p.type !== 'HELD_INFANT').map(p => {
  const name = who => who && `${who.lastName} ${who.firstName}`;
  return { no: p.passengerNo, name: name(p), grown: p.type === 'ADULT', infant: name(pnr.passengers.find(i => i.associatedAdultNo === p.passengerNo)) };
});

/**
 * 일행의 자리를 좌석표에서 고르는 판. 탑승 수속과 미리 사는 자리가 함께 쓴다.
 * chosen은 사람마다 고른 자리이고, fixed에 든 사람은 이미 산 자리라 여기서 바꾸지 않는다. ours는 지금 앉은 자리라 남의 자리로 치지 않는다.
 * says(좌석, 비상구 옆인지)는 자리마다 덧붙일 말이고, changed()는 고를 때마다 부른다.
 */
export async function chooser({ name, read, people, chosen, fixed = new Set(), ours = [], marks, says = () => '', changed = () => {} }) {
  let seats = await read();
  const own = new Set([...ours, ...people.filter(p => fixed.has(p.no)).map(p => chosen.get(p.no))]);
  const free = people.filter(p => !fixed.has(p.no));
  let who = free[0];

  const exit = no => rowOf(no) === seats.exitRow;
  const taken = no => seats.taken.includes(no) && !own.has(no);
  const owns = no => people.find(p => chosen.get(p.no) === no);
  const { map, update } = seatMap(seats, no => {
    const person = owns(no);
    if (person) return { kind: 'mine', says: person.name, open: !fixed.has(person.no) };
    if (taken(no)) return { kind: 'taken', says: '다른 손님' };
    if (who && exit(no) && (!who.grown || who.infant)) return { kind: 'closed', says: '비상구 옆이라 이 손님은 앉을 수 없음' };
    return { kind: 'free', says: [exit(no) && '비상구 옆', says(no, exit(no))].filter(Boolean).join(', '), open: Boolean(who) };
  }, no => {
    const person = owns(no);
    if (person) {   // 다시 누르면 자리에서 일어난다
      chosen.set(person.no, null);
      who = person;
      speak(`${person.name}, ${no}에서 일어남`);
    } else {
      chosen.set(who.no, no);
      const next = free.find(p => !chosen.get(p.no));
      speak(`${who.name}, ${no} ${place(no)}${next ? `. 다음은 ${next.name}의 자리` : ''}`);
      who = next ?? who;
    }
    refresh();
  }, marks?.(seats));

  const list = make('fieldset', { class: 'cards' });
  const helps = make('input', { type: 'checkbox' });
  const consent = make('label', { class: 'check' }, helps, '비상구 옆에 앉는 사람은 비상시에 승무원을 돕겠습니다. 유아를 안지 않은 15세 이상만 앉을 수 있습니다.');

  function refresh() {
    redraw(list, make('legend', {}, people.length > 1 ? '누구의 자리를 고를까요' : '앉을 자리'), people.map(p => {
      const seat = chosen.get(p.no);
      const about = [seat ? `${seat} ${place(seat)}` : '아직 고르지 않음', seat && (fixed.has(p.no) ? '미리 산 자리' : says(seat, exit(seat))), p.infant && `유아 ${p.infant} 안고 탐`].filter(Boolean).join(', ');
      return make('label', {}, people.length > 1 && make('input', { type: 'radio', name, 'data-key': `who${p.no}`, checked: p === who, disabled: fixed.has(p.no), onchange: () => { who = p; update(); } }), make('span', {}, p.name, make('small', { class: seat ? null : 'soft' }, about)));
    }));
    consent.hidden = !free.some(p => chosen.get(p.no) && exit(chosen.get(p.no)));
    update();
    changed();
  }

  /** 고르는 사이에 다른 손님이 앉은 자리를 다시 읽는다. */
  async function look() {
    const now = await read();
    if (String(now.taken) === String(seats.taken)) return;
    seats = now;
    free.filter(p => chosen.get(p.no) && taken(chosen.get(p.no))).forEach(p => chosen.set(p.no, null));
    refresh();
  }
  const timer = setInterval(() => map.isConnected ? look().catch(() => {}) : clearInterval(timer), 5000);

  refresh();
  return { list, map, consent, exit, look, asks: () => !consent.hidden, helps: () => !consent.hidden && helps.checked };
}
