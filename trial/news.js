// 홈페이지 공지. 진짜 서버의 news 패키지다.
import { conflict, invalid, notFound } from './refusal.js';
import { next, now, s, today } from './state.js';
import { addDays, plus } from './time.js';

const MOST = 100;
const later = (a, b) => a.startsAt < b.startsAt ? 1 : a.startsAt > b.startsAt ? -1 : b.id - a.id;
const toSecond = time => time?.length === 16 ? `${time}:00` : time ?? null;

/** 손님에게 지금 보이는 공지. 위에 붙인 것부터, 그다음은 새것부터. */
export const shown = () => s.news.filter(n => n.startsAt <= now() && (!n.endsAt || now() < n.endsAt)).sort((a, b) => b.pinned - a.pinned || later(a, b))
  .map(({ id, kind, title, body, startsAt, pinned }) => ({ id, kind, title, body, startsAt, pinned }));

export const all = () => s.news.toSorted(later).slice(0, MOST);

export function write({ kind, title, body, startsAt, endsAt, pinned }, id = null) {
  const n = { id: id ?? next(), kind, title: title.trim(), body: body.trim(), startsAt: toSecond(startsAt), endsAt: toSecond(endsAt), pinned, version: 1 };
  if (n.endsAt && n.endsAt <= n.startsAt) throw invalid('NEWS_PERIOD', '내리는 때는 올리는 때보다 뒤여야 합니다.');
  return n;
}

export function add(request) {
  const n = write(request);
  s.news.push(n);
  return { id: n.id };
}

function existing(id) {
  const found = s.news.find(n => n.id === id);
  if (!found) throw notFound('NEWS_NOT_FOUND', '공지를 찾을 수 없습니다.');
  return found;
}

/** version은 직원이 화면에서 본 것이다. 그사이 다른 직원이 고쳤으면 덮어쓰지 않고 멈춘다. */
export function change(id, { version, ...request }) {
  const n = existing(id), wanted = write(request, id);
  if (n.version !== version) throw conflict('NEWS_CHANGED', '그사이 다른 직원이 이 공지를 고쳤습니다. 지금 글을 다시 보고 고쳐 주세요.');
  Object.assign(n, wanted, { version: version + 1 });
}

/** 보이던 공지는 지금 내리고, 아직 보이지 않은 공지는 지운다. */
export function close(id) {
  const n = existing(id);
  if (n.endsAt && n.endsAt <= now()) throw conflict('NEWS_CLOSED', '이미 내린 공지입니다.');
  if (now() < n.startsAt) s.news = s.news.filter(x => x !== n);
  else Object.assign(n, { endsAt: [now(), plus(n.startsAt, 1 / 60)].sort().at(-1), version: n.version + 1 });
}

/** 처음 올려 두는 공지. 진짜 서버의 SampleNews와 글자까지 같다. */
export function start() {
  const day = back => addDays(today(), -back), month = Number(addDays(`${day(9).slice(0, 7)}-28`, 4).slice(5, 7));
  const tell = (kind, back, time, title, body) => add({ kind, title, body, startsAt: `${day(back)}T${time}:00`, endsAt: null, pinned: false });
  tell('GUIDE', 12, '10:00', '탑승 수속은 집에서 마치고 오세요', `출발 24시간 전부터 30분 전까지 내 예약에서 자리를 고르고 탑승권을 받을 수 있습니다. 부칠 짐이 없으면 공항에서 바로 보안 검색대로 가시면 됩니다.

비상구 옆자리에는 비상 때 승무원을 도울 수 있는 만 15세 이상 손님만 앉습니다.`);
  tell('FARE', 9, '09:00', `${month}월 유류할증료는 편도 7,700원입니다`, `${month}월에 사는 항공권에는 유류할증료가 한 사람 편도 7,700원 붙습니다. 어른과 어린이가 같고, 어른이 안고 타는 유아에게는 붙지 않습니다.

유류할증료는 타는 날이 아니라 항공권을 산 날의 금액으로 받습니다. 타지 않은 편의 유류할증료는 특가 항공권이라도 모두 돌려드립니다.`);
  tell('FLIGHT', 4, '14:00', '바람과 눈으로 제주 편이 늦거나 결항될 수 있습니다', `제주공항은 바람과 눈, 안개 때문에 비행기가 뜨고 내리지 못하는 때가 있습니다. 공항으로 떠나기 전에 운항 조회에서 타실 편을 확인해 주세요.

결항하거나 30분 이상 늦어지면 예약에 적은 번호로 문자를 보냅니다. 결항한 편은 자리가 있는 다른 편으로 바꾸어 드리고, 타지 않으시면 수수료 없이 모두 돌려드립니다.`);
}
