// 이 브라우저에만 남는 기록과, 시간이 되면 할 일. 진짜 서버에서는 Oracle과 정해진 때마다 도는 작업(@Scheduled)이 하는 일이다.
import { store } from './storage.js';
import { daysBetween, dayOf, iso, ms } from './time.js';

const NAME = 'zx-trial-6';     // 기록의 모양이 달라지면 숫자를 올린다. 그러면 옛 기록을 읽다가 멈추지 않는다
const KEEP_DAYS = 3;   // 이보다 오래 지났으면 처음부터 다시 시작한다. 시간표가 그만큼 흘러가 빈 비행기만 남기 때문이다

/** 시간표와 이미 타고 있던 손님은 날짜에서 바로 계산하므로 여기에는 그 뒤로 달라진 것만 있다. */
const fresh = born => ({
  born, last: 0,              // 처음 연 때, 번호표
  jobs: [],                   // 시간이 되면 할 일. 이른 것부터
  pnrs: {}, keys: {},         // 예약번호와 예약, 예약 키와 예약번호
  flights: {}, extra: {},     // 결항과 지연, 연습 특가의 임시편
  taken: {}, adopted: {},     // 그 뒤로 나간 좌석 수, 타고 있던 손님을 예약으로 옮겨 적은 편
  payments: [], entries: [], closings: {},
  disruptions: [], sales: {}, work: [], gaps: [], notes: [],
  seeded: false, news: [],    // 처음 올려 두는 특가와 공지를 만들었는지, 홈페이지 공지
  staff: null, privacy: [],   // 들어와 있는 직원, 직원이 손님의 개인정보를 본 기록
});

export let s;
let text = null;   // 마지막으로 읽거나 쓴 글

/** 다른 탭에서 바뀐 것까지 보려고 요청마다 다시 읽는다. */
export function load(time) {
  const saved = store.getItem(NAME) ?? text, now = iso(time);
  if (saved !== text || !s) {
    s = JSON.parse(saved);
    text = saved;
  }
  if (!s || s.born > now || daysBetween(dayOf(s.born), dayOf(now)) > KEEP_DAYS) s = fresh(now);
}

export function save() {
  const now = JSON.stringify(s);
  if (now === text) return;
  text = now;
  try { store.setItem(NAME, now); } catch { /* 자리가 모자라면 이 화면을 닫을 때까지만 기억한다 */ }
}

/** 거절한 요청이 도중까지 바꾼 것을 되돌린다. 데이터베이스의 롤백이다. */
export function rollback() {
  s = JSON.parse(text);
}

export function startOver() {
  store.removeItem(NAME);
  s = text = null;
}

export const next = () => ++s.last;

// ---------- 시간이 되면 할 일 ----------

let clock = 0;   // 밀린 일을 할 때는 그 일을 했어야 하는 시각이 지금이다
export const nowMs = () => clock;
export const now = () => iso(clock);
export const today = () => dayOf(now());

const works = {};
export const when = (name, work) => { works[name] = work; };

export function schedule(at, name, data = {}) {
  const place = s.jobs.findLastIndex(job => job.at <= at) + 1;
  s.jobs.splice(place, 0, { at, name, ...data });
}
export const scheduleAt = (time, name, data) => schedule(ms(time), name, data);

/** 화면을 닫아 둔 사이에 밀린 일을 시간 순서대로 한다. */
export function catchUp(time) {
  while (s.jobs.length && s.jobs[0].at <= time) {
    const { at, name, ...data } = s.jobs.shift();
    clock = at;
    works[name](data);
  }
  clock = time;
}
