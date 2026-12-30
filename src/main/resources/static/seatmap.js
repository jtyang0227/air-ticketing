import { fill, make, redraw, speak } from './common.js';

const PLACE = { A: '창가', B: '가운데', C: '통로', D: '통로', E: '가운데', F: '창가' };
export const KIND = { WIDE: '넓은 자리', NEAR_DOOR: '문 가까이', EXIT: '비상구 옆' };

export const place = seatNo => PLACE[seatNo.at(-1)];
/** 무슨 비행기인지. */
export const plane = (flightNo, { aircraft, capacity }) => `${flightNo} 비행기는 ${aircraft}, ${capacity}석입니다.`;

/** 자리의 모습마다 무슨 뜻인지. */
export const legend = (...kinds) => make('p', { class: 'small soft legend' }, kinds.map(([kind, name]) => make('span', {}, make('i', { class: kind }), name)));

// ---------- 비행기 그리기 ----------

/** 그림만 보고는 알 수 없는 것. 옆에 적고 읽어 준다. */
const about = ({ seats, fixed, noWindow }, letter) => [noWindow.includes(letter) && '창문이 없음', fixed.includes(letter) && '등받이가 젖혀지지 않음',
  { B: 'A', E: 'F' }[letter] && seats.includes('.') && !seats.includes({ B: 'A', E: 'F' }[letter]) && '옆에 창가 자리가 없음'].filter(Boolean).join(', ');

/**
 * 서버가 준 좌석 배치를 앞에서부터 차례로 놓는다. 넓은 자리는 줄 사이가 멀고, 비상구가 있는 곳은 줄 사이가 벌어진다.
 * tracks는 칸마다의 길이이고 한 줄을 1로 친다. 자리와 글자는 몇 번째 칸인지(at)로 놓는다.
 */
function lay({ rows }) {
  const tracks = [1.7], seats = [], numbers = [], letters = [], exits = [], groups = [];
  let shape;
  for (const r of rows) for (let row = r.first; row <= r.last; row++) {
    if (r.seats.length !== shape) {   // 두 자리씩 앉다가 세 자리씩 앉으면 자리 글자가 달라진다
      shape = r.seats.length;
      letters.push({ at: tracks.push(0.8), seats: shape === 5 ? 'AC DF' : 'ABC DEF' });
    } else if (r.kind === 'EXIT') exits.push(tracks.push(0.45));
    const at = tracks.push(r.kind === 'WIDE' ? 1.35 : 1);
    numbers.push({ at, row });
    if (groups.at(-1)?.kind === r.kind) groups.at(-1).to = at;
    else groups.push({ kind: r.kind, from: at, to: at });
    [...r.seats].forEach((letter, i) => /[A-F]/.test(letter) && seats.push({ no: row + letter, kind: r.kind, about: about(r, letter), at, i, of: shape }));
  }
  tracks.push(0.8, 1.2);   // 뒷문과 꼬리
  return { tracks, seats, numbers, letters, exits, groups };
}

/**
 * 좌석표. 넓은 화면에서는 비행기를 눕히고 좁은 화면에서는 세운다. 기수는 왼쪽이거나 위쪽이다.
 * look(자리)은 그 자리의 모습(kind), 읽어 줄 말(says), 누를 수 있는지(open)를 주고, update()를 부르면 모두 다시 묻는다.
 * marks(자리의 종류)는 그 종류의 줄들 옆에 적을 말이다.
 */
export function seatMap(cabin, look, pick, marks = () => null) {
  const { tracks, seats, numbers, letters, exits, groups } = lay(cabin);
  const side = cabin.rows.some(r => r.seats.length === 7) ? 6 : 4;   // 통로 한쪽의 너비. 보통 자리 하나가 2다
  const last = 2 * side + 5;   // 옆으로는 문 이름, 벽, 왼쪽 자리들, 통로, 오른쪽 자리들, 벽, 줄 이름의 차례다
  const put = (from, to, across, wide = 1) => `--along: ${from} / ${to + 1}; --up: ${across} / span ${wide}; --down: ${last + 2 - across - wide} / span ${wide}`;
  const seat = (i, of) => {   // 자리 글자가 몇 번째인지로 옆으로 놓을 곳을 정한다
    const each = (of - 1) / 2, wide = side / each;
    return [i < each ? 3 + i * wide : 4 + side + (i - each - 1) * wide, wide];
  };
  const word = (text, kind, ...at) => make('span', { class: kind, style: put(...at), 'aria-hidden': 'true' }, String(text));
  const door = at => make('i', { class: 'door', style: put(at, at, 2, last - 2) });
  const end = tracks.length;

  for (const s of seats) s.node = make(pick ? 'button' : 'i', { type: pick && 'button', style: put(s.at, s.at, ...seat(s.i, s.of)), onclick: () => pick(s) });
  const map = make('div', { class: 'seats', role: 'group', 'aria-label': `${cabin.aircraft} 좌석표${pick ? '. 화살표 키로 옮기고 스페이스 키로 고릅니다' : ''}`, onkeydown: pick && move,
    style: `--side: ${side}; --length: ${tracks.reduce((sum, t) => sum + t).toFixed(2)}; --tracks: ${tracks.map(t => `minmax(0, ${t}fr)`).join(' ')}` });
  fill(map, make('i', { class: 'hull', style: put(1, end, 2, last - 2) }),
    [[cabin.front, 2, 1, 1], [cabin.rear, end - 1, end - 1, end]].map(([text, at, from, to]) => {   // 앞문과 뒷문은 비상구로도 쓴다. 그 가운데 한 곳으로 탄다
      const inside = text.split(', '), way = inside.indexOf('타는 문');
      return [door(at), way >= 0 ? word(inside.splice(way, 1), 'gate', at, at, 1) : groups[0].from - 1 === at && groups[0].kind === 'EXIT' && word('비상구', 'gate', at, at, 1), word(inside.join('\n'), 'cap', from, to, 3, 2 * side + 1)];
    }),
    exits.map(door), exits.filter(at => !exits.includes(at - 2)).map(at => word('비상구', 'gate', at, exits.includes(at + 2) ? at + 2 : at, 1)),
    letters.map(l => [...l.seats].flatMap((letter, i) => letter === ' ' ? [] : [word(letter, null, l.at, l.at, ...seat(i, l.seats.length))])),
    numbers.map(n => word(n.row, null, n.at, n.at, 3 + side)),
    groups.map(g => [marks(g.kind), g]).filter(([text]) => text).map(([text, g]) => make('span', { class: 'mark', style: put(g.from, g.to, last), 'aria-hidden': 'true' }, make('span', {}, text))),
    seats.map(s => s.node));
  const update = () => { seats.forEach(s => {
    const { kind, says, open } = look(s);
    s.node.className = kind;
    if (pick) s.node.disabled = !open;
    s.node.title = [`${s.no} ${place(s.no)}`, says].filter(Boolean).join(', ');
    s.node.setAttribute(pick ? 'aria-label' : 'data-seat', pick ? s.node.title : s.no);
    if (pick) s.node.setAttribute('aria-pressed', String(kind === 'mine'));
  }); if (pick) stop(); };

  /** 자리가 이백 개 가까이 된다. 탭 키는 좌석표에 한 번만 서고, 그 안에서는 화살표 키로 옮긴다. */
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
  return { map, update, seats };
}

/** 자리에 앉는 사람들. 안고 타는 유아는 안은 어른에 붙인다. */
export const sitting = pnr => pnr.passengers.filter(p => p.type !== 'HELD_INFANT').map(p => {
  const name = who => who && `${who.lastName} ${who.firstName}`;
  return { no: p.passengerNo, name: name(p), grown: p.type === 'ADULT', infant: name(pnr.passengers.find(i => i.associatedAdultNo === p.passengerNo)) };
});

/**
 * 일행의 자리를 좌석표에서 고르는 판. 탑승 수속과 미리 사는 자리가 함께 쓴다.
 * chosen은 사람마다 고른 자리이고, fixed에 든 사람은 이미 산 자리라 여기서 바꾸지 않는다. ours는 지금 앉은 자리라 남의 자리로 치지 않는다.
 * wide는 넓은 자리도 고를 수 있는지, marks는 seatMap과 같고, says(자리)는 자리마다 덧붙일 말이다. hint(자리를 못 정한 사람 수)는 고르지 않은 사람이 있을 때의 안내이고, changed()는 고를 때마다 부른다.
 */
export async function chooser({ name, read, people, chosen, fixed = new Set(), ours = [], wide = false, marks, says = () => '', hint = () => '', changed = () => {} }) {
  let { cabin, taken } = await read();
  const own = new Set([...ours, ...people.filter(p => fixed.has(p.no)).map(p => chosen.get(p.no))]);
  const free = people.filter(p => !fixed.has(p.no));
  let who = free[0];

  const gone = no => taken.includes(no) && !own.has(no);
  const { map, update, seats } = seatMap(cabin, seat => {
    const person = people.find(p => chosen.get(p.no) === seat.no);
    if (person) return { kind: 'mine', says: person.name, open: !fixed.has(person.no) };
    if (gone(seat.no)) return { kind: 'taken', says: '다른 손님' };
    if (seat.kind === 'WIDE' && !wide && !own.has(seat.no)) return { kind: 'closed', says: '넓은 자리라 미리 산 손님만 앉음' };
    if (who && seat.kind === 'EXIT' && (!who.grown || who.infant)) return { kind: 'closed', says: '비상구 옆이라 이 손님은 앉을 수 없음' };
    return { kind: 'free', says: [KIND[seat.kind], seat.about, says(seat)].filter(Boolean).join(', '), open: Boolean(who) };
  }, seat => {
    const person = people.find(p => chosen.get(p.no) === seat.no);
    if (person) {   // 다시 누르면 자리에서 일어난다
      chosen.set(person.no, null);
      who = person;
      tell(`${person.name}, ${seat.no}에서 일어남`);
    } else {
      chosen.set(who.no, seat.no);
      const next = free.find(p => !chosen.get(p.no));
      tell(`${who.name}, ${words(seat)}`, next && `다음은 ${next.name}의 자리`);
      who = next ?? who;
    }
    refresh();
  }, marks);
  const at = no => seats.find(s => s.no === no);
  const exit = no => at(no).kind === 'EXIT';
  const words = seat => [`${seat.no} ${place(seat.no)}`, seat.about, says(seat)].filter(Boolean).join(', ');

  const list = make('fieldset', { class: 'cards' });
  const helps = make('input', { type: 'checkbox' });
  const consent = make('label', { class: 'check' }, helps, '비상구 옆에 앉는 사람은 비상시에 승무원을 돕겠습니다. 유아를 안지 않은 15세 이상만 앉을 수 있습니다.');
  const rest = make('p', { class: 'small soft' });
  /** 좁은 화면에서는 좌석표가 길어 사람 목록이 보이지 않는다. 방금 고른 자리를 아래에 붙여 둔다. */
  const picked = make('p', { class: 'picked', 'aria-hidden': 'true' });
  const tell = (done, next) => {
    fill(picked, make('b', {}, done), next && make('span', { class: 'sub' }, next));
    speak([done, next].filter(Boolean).join('. '));
  };
  if (who) fill(picked, make('b', {}, people.length > 1 ? `${who.name}의 자리를 고르세요` : '자리를 고르세요'));

  function refresh() {
    redraw(list, make('legend', {}, people.length > 1 ? '누구의 자리를 고를까요' : '앉을 자리'), people.map(p => {
      const seat = chosen.get(p.no);
      const about = [seat ? words(at(seat)) : '아직 고르지 않음', seat && fixed.has(p.no) && '미리 산 자리', p.infant && `유아 ${p.infant} 안고 탐`].filter(Boolean).join(', ');
      return make('label', {}, people.length > 1 && make('input', { type: 'radio', name, 'data-key': `who${p.no}`, checked: p === who, disabled: fixed.has(p.no), onchange: () => { who = p; update(); } }), make('span', {}, p.name, make('small', { class: seat ? null : 'soft' }, about)));
    }));
    const left = people.filter(p => !chosen.get(p.no)).length;
    rest.textContent = left ? hint(left) : '';
    consent.hidden = !free.some(p => chosen.get(p.no) && exit(chosen.get(p.no)));
    update();
    changed();
  }

  /** 고르는 사이에 다른 손님이 앉은 자리를 다시 읽는다. */
  async function look() {
    const now = await read();
    if (String(now.taken) === String(taken)) return;
    taken = now.taken;
    free.filter(p => chosen.get(p.no) && gone(chosen.get(p.no))).forEach(p => chosen.set(p.no, null));
    refresh();
  }
  const timer = setInterval(() => map.isConnected ? look().catch(() => {}) : clearInterval(timer), 5000);

  refresh();
  /** 사람 목록, 비행기, 고른 뒤에 할 일을 놓는다. act는 마지막 칸에 넣을 단추들이다. */
  const panel = (...act) => {
    const box = make('div', { class: 'seating' }, list, make('div', {}, map, legend(['free', '빈자리'], ['taken', '다른 손님'], ['mine', '고른 자리'])), make('div', { class: 'act' }, consent, rest, picked, act));
    new ResizeObserver(() => box.style.setProperty('--list', `${list.offsetHeight + 20}px`)).observe(list);   // 옆에 붙어 다닐 때 단추가 사람 목록 바로 아래에 오게 한다
    return box;
  };
  return { cabin, panel, kind: no => at(no).kind, look, asks: () => !consent.hidden, helps: () => !consent.hidden && helps.checked };
}
