// 직원의 로그인과 맡은 일, 접속기록. 진짜 서버의 staff 패키지다.
// 체험판은 비밀번호를 묻지 않고, 로그인 화면의 연습용 직원 가운데 한 명을 고르게 한다. 진짜 비밀번호를 적는 사람이 없게 하려는 것이다.
import { Refusal } from './refusal.js';
import { now, s } from './state.js';
import { dayOf, plus } from './time.js';

export const STAFF = [
  ['night', '당직 책임자', ['COUNSEL', 'FLIGHT', 'SALES', 'MONEY', 'SYSTEM']], ['flight', '운항 직원', ['FLIGHT']], ['counsel', '상담 직원', ['COUNSEL']], ['sales', '영업 직원', ['SALES']],
  ['money', '정산 직원', ['MONEY']], ['system', '시스템 직원', ['SYSTEM']], ['privacy', '개인정보 책임자', ['PRIVACY']],
].map(([loginId, name, duties]) => ({ loginId, name, duties }));

const who = () => STAFF.find(x => x.loginId === s.staff);
export const on = duty => who().duties.includes(duty);

export function enter(loginId) {
  if (!STAFF.some(x => x.loginId === loginId)) throw new Refusal(401, 'LOGIN_FAILED', '아이디나 비밀번호가 맞지 않습니다. 이어서 다섯 번 틀린 아이디는 10분 동안 들어올 수 없습니다.');
  s.staff = loginId;
}
export const leave = () => { s.staff = null; };
export const me = () => who();

// ---------- 맡은 일 ----------

/** 서버의 StaffSecurity와 같은 순서로 적는다. 먼저 맞는 줄이 정한다. */
const OPEN = [
  [/^\/staff\/me$/, null],
  [/^\/desk\/pnrs|^\/work/, ['COUNSEL']],
  [/^GET (\/operations|\/desk\/flights)\/[^/]+$/, ['FLIGHT', 'SALES']],
  [/^\/operations|^\/desk\/flights\/[^/]+\/passengers$|^\/gates/, ['FLIGHT']],
  [/^\/desk\/(flights|sales|news)/, ['SALES']],
  [/^\/settlements/, ['MONEY']],
  [/^\/desk\/watch$|^\/agent\/memory/, ['SYSTEM']],
  [/^\/staff\/privacy$/, ['PRIVACY']],
];

/** 직원 주소면 들어온 직원이 맡은 일인지 본다. 손님 주소는 그냥 지나간다. */
export function guard(method, path) {
  const [, duties] = OPEN.find(([form]) => form.test(path) || form.test(`${method} ${path}`)) ?? [];
  if (duties === undefined) return;
  if (!who()) throw new Refusal(401, 'LOGIN', '직원 로그인이 필요합니다.');
  if (duties && !duties.some(on)) throw new Refusal(403, 'NOT_MY_DUTY', '맡은 일이 아니어서 열 수 없습니다.');
}

// ---------- 가리기와 접속기록 ----------

/** HONG GILDONG은 HONG G******이 된다. */
export function maskName(name) {
  const [last, ...first] = name.split(' ');
  return [last, ...first.map((word, i) => i || word.length === 1 ? '*'.repeat(word.length) : word[0] + '*'.repeat(word.length - 1))].join(' ');
}

/** 010-1234-5678은 010-****-5678이 된다. */
export function maskPhone(phone) {
  const digits = phone.replace(/\D/g, '').length;
  let no = 0;
  return phone.replace(/\d/g, digit => ++no > 3 && no <= digits - 4 ? '*' : digit);
}

export function saw(work, target, people) {
  const again = work === 'GATE' && s.privacy.some(r => r.work === work && r.staff === who().name && r.target === target && r.at > plus(now(), -10));
  if (people && !again) s.privacy.push({ at: now(), staff: who().name, ip: '이 브라우저', work, target, people });
}

const MOST = 300;
export function privacy(date) {
  const rows = s.privacy.filter(r => dayOf(r.at) === date);
  const viewers = [...new Set(rows.map(r => r.staff))].map(staff => {
    const own = rows.filter(r => r.staff === staff), opened = s.privacy.filter(r => r.staff === staff && r.work === 'OPEN');
    return { staff, views: own.length, people: own.reduce((sum, r) => sum + r.people, 0), busiest: Math.max(...own.map(r => opened.filter(x => x.at <= r.at && x.at >= plus(r.at, -60)).length)) };
  });
  return { viewers: viewers.sort((a, b) => b.busiest - a.busiest || b.views - a.views || (a.staff < b.staff ? -1 : 1)), rows: rows.toReversed().slice(0, MOST), more: rows.length > MOST };
}
