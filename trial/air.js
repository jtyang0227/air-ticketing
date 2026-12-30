// AIR 에이전트. 진짜 서버에서는 제미나이가 규칙 메모리와 도구를 보고 답을 쓰고, 코드가 금액과 근거를 확인한다.
// 누구나 여는 체험판에는 AI를 부르는 열쇠를 숨길 곳이 없어서 AI를 쓰지 않는다. 규칙은 진짜 AIR가 한 답을 받아 둔 것(answers.js)으로,
// 값이나 환불처럼 예약에 달린 일은 이 체험판의 셈으로 답한다. 돈이 움직이는 일은 진짜와 똑같이 제안만 하고, 손님이 단추를 눌러야 한다.
import { ANSWERS } from './answers.js';
import { calendar, cancel, find, flightOf, requireHeld, search, view } from './bookings.js';
import { conditions, quote, seated } from './fares.js';
import { DAYS } from './flights.js';
import { Refusal, conflict, invalid, notFound } from './refusal.js';
import { bookInLine } from './sales.js';
import { next, now, nowMs, rollback, s, today } from './state.js';
import { pay, refundQuote, refundTickets, reissue, reissueQuote, voidQuote, voidTickets } from './tickets.js';
import { addDays, comma, dayOf, iso, words } from './time.js';

const talks = {};      // 대화는 이 화면을 닫을 때까지만 기억한다
const LIFE = 5 * 60000;

/** 규칙 노트. 화면에서는 start.js가, 견주는 도구에서는 compare.mjs가 채운다. */
export const notes = [];
const allNotes = () => [...notes, ...s.notes];

// ---------- 대화 ----------

export function start() {
  const id = crypto.randomUUID();
  talks[id] = { bookings: {}, proposals: {}, travellers: null, seen: null };
  return { id };
}

function talkOf(id) {
  if (!talks[id]) throw notFound('CONVERSATION_NOT_FOUND', '대화한 지 오래되어 닫혔습니다. 새로 시작해 주세요.');
  return talks[id];
}

export function openBooking(id, { locator, lastName }) {
  const talk = talkOf(id), p = find(locator, lastName);
  talk.bookings[p.locator] = lastName;
  return view(p);
}

export function setTravellers(id, travellers) {
  talkOf(id).travellers = travellers;
}

export function ask(id, text) {
  const talk = talkOf(id), said = answerTo(text, talk);
  const cited = [...new Set(said.text.match(/[A-Z]{3,5}-\d{2,}/g) ?? [])];
  const sources = allNotes().filter(n => cited.includes(n.id)).map(({ id, title, body, source }) => ({ id, title, body, from: source }));
  return { text: said.text, sources, proposal: said.proposal ?? null, looked: said.looked ?? [], bookings: Object.keys(talk.bookings) };
}

/** 받아 둔 질문과 거의 같으면 그 답을, 아니면 예약과 값에 관한 말인지 보고, 그것도 아니면 가장 비슷한 질문의 답을 준다. */
function answerTo(text, talk) {
  if (/^(안녕|반가|고마|감사)/.test(text)) return { text: '안녕하세요. 규칙이나 값을 물어보셔도 되고, 예약을 함께 보면서 결제와 변경, 환불을 맡기셔도 됩니다.' };
  const known = nearest(text), mine = aboutShown(text, talk);
  return known.score > 0.7 && !mine ? recall(known, text) : allowed(() => work(text, talk)) ?? (known.score > 0.35 ? recall(known, text) : vague(text) ?? unknown(text));
}

/** 규칙이 막는 일이면 그 까닭이 답이다. */
function allowed(work) {
  try {
    return work();
  } catch (error) {
    if (!(error instanceof Refusal)) throw error;
    rollback();
    return { text: error.detail };
  }
}

// ---------- 규칙을 묻는 말 ----------

const letters = text => text.toLowerCase().replace(/[^\p{L}\p{N}]/gu, '');
const pairs = text => { const t = letters(text); return [...new Set(Array.from({ length: Math.max(0, t.length - 1) }, (_, i) => t.slice(i, i + 2)))]; };

/** 두 글자씩 끊어 견준다. '있나요'처럼 여러 질문에 나오는 글자는 가볍게, 한 질문에만 나오는 글자는 무겁게 센다. */
const common = {};
ANSWERS.forEach(({ asks }) => new Set(asks.flatMap(pairs)).forEach(pair => { common[pair] = (common[pair] ?? 0) + 1; }));
const weight = list => list.reduce((sum, pair) => sum + 1 / (common[pair] ?? 1), 0);

/** 물은 말이 받아 둔 질문과 얼마나 겹치는지. 1이면 같은 문장이다. 물은 말의 글자가 빠짐없이 있는지를 더 무겁게 본다. */
function likeness(asked, kept) {
  const [x, y] = [pairs(asked), pairs(kept)], both = weight(x.filter(pair => y.includes(pair)));
  return both && 0.7 * both / weight(x) + 0.3 * both / weight(y);
}

function nearest(text) {
  const score = asks => Math.max(...asks.map(kept => likeness(text, kept)));
  const same = question => ANSWERS.find(kept => kept.unknown && kept.asks.some(q => letters(q) === letters(question)))?.asks ?? [question];
  const learned = s.notes.map(n => ({ score: score([n.title, ...same(n.question)]) + 0.01, asks: [n.question], text: `${n.body} [${n.id}]` }));   // 직원이 알려 준 답이 먼저다
  return [...learned, ...ANSWERS.map(kept => ({ ...kept, score: score(kept.asks) }))].sort((a, b) => b.score - a.score)[0];
}

/** 똑같은 질문이 아니면 어느 질문의 답인지 밝힌다. 엉뚱한 답이면 손님이 바로 알아볼 수 있다. */
function recall({ asks, text: reply, looked, unknown: gap }, text) {
  if (gap) addGap(text);
  return { looked, text: asks.some(kept => letters(kept) === letters(text)) ? reply : `"${asks[0]}"라는 질문에 했던 답입니다.\n${reply}` };
}

function unknown(text) {
  addGap(text);
  return { text: '이 질문에는 받아 둔 답이 없습니다. 체험판은 AI를 부르지 않고, 진짜 AIR가 했던 답만 보여 드립니다.\n직원 화면의 "AIR가 답하지 못한 질문"에 적어 두었습니다. 거기에 답을 적어 넣고 다시 물으시면 그 답을 씁니다.' };
}

function addGap(question) {
  const before = s.gaps.find(g => letters(g.question) === letters(question));
  if (before) Object.assign(before, { asked: before.asked + 1, askedAt: now() });
  else s.gaps.unshift({ id: next(), question, asked: 1, askedAt: now() });
}

// ---------- 예약과 값에 관한 말 ----------

const JOBS = [[moneyBack, /환불|무효|취소(?!표)|물러|물려|물리|돌려받/, 'refund'], [change, /바꾸|바꿔|바꿀|변경/, 'change'], [checkout, /결제/]];
const ABOUT_RULE = /규정|규칙|조건|(?<!예매)수수료|위약금|출발(한|하고)|떠난/;
/** 보여 준 표를 두고 한 말인지. 운임의 이름을 대지 않고 수수료를 물으면 그 표의 수수료로 듣는다. */
const aboutShown = (text, talk) => booking(text, talk) && (/(이|제|내) ?(표|예약|항공권)/.test(text)
  || ABOUT_RULE.test(text) && !/일반|할인|특가|오늘|당일/.test(text) && JOBS.some(([, words, kind]) => kind && words.test(text)));
const needBooking = { text: '어느 예약인지 알아야 합니다. 예약번호와 성을 화면의 "예약을 함께 보기" 칸에 적어 주시면 그 예약을 보고 도와드리겠습니다.' };

function work(text, talk) {
  const p = booking(text, talk), about = trip(text, talk), told = about.day || about.places.length, asked = /주세요|줘|주십시오|게요|래요|부탁|싶/.test(text);
  const [job, , kind] = JOBS.find(([, words]) => words.test(text)) ?? [];
  if (job && p) return (kind && !asked && ABOUT_RULE.test(text) && !/오늘|당일|지금/.test(text) && ticketRule(p, kind)) || job(p, talk, about, asked);
  if (asked && /예약|잡아/.test(text) && (!job || told)) return hold(talk, about);
  if (job) return asked ? needBooking : null;
  if (/언제.*(싸|싼|저렴)|(싼|저렴한) 날/.test(text) && about.from && about.to) return cheapestDays(about);
  const travels = about.day && about.places.length || (told ? /편|표|비행기|항공|얼마|값|가는|오는|싼|싸|저렴|있/ : /싼|싸|저렴|얼마|아침|오전|오후|낮|저녁|밤|일반|할인|특가/).test(text) && (told || talk.seen);
  if (!travels) return null;
  return about.date && about.from && about.to ? flights(about, talk) : where;
}

const where = { text: '어느 날 어디에서 어디로 가시는지 함께 말씀해 주세요. 김포, 부산, 제주를 다닙니다.' };
const vague = text => /(편|표|비행기|항공권).*(얼마|있|싼|싸)/.test(text) ? where : null;

/** 말에 나온 예약번호, 없으면 이 대화에서 마지막으로 연 예약. */
function booking(text, talk) {
  const locators = Object.keys(talk.bookings), locator = locators.find(l => text.toUpperCase().includes(l)) ?? locators.at(-1);
  return locator && find(locator, talk.bookings[locator]);
}

const CITY = { 김포: 'GMP', 서울: 'GMP', 부산: 'PUS', 김해: 'PUS', 제주: 'CJU' }, NAME = { GMP: '김포', PUS: '부산', CJU: '제주' };
const COUNT = { 한: 1, 하나: 1, 두: 2, 둘: 2, 세: 3, 셋: 3, 네: 4, 넷: 4, 다섯: 5, 여섯: 6 }, CLASS = { 일반: 'Y', 할인: 'M', 특가: 'K' }, BRAND = { Y: '일반', M: '할인', K: '특가' };
const shortDay = day => `${Number(day.slice(5, 7))}월 ${Number(day.slice(8))}일`;

/** 말에서 날짜, 가는 곳, 시간대, 사람 수, 등급을 읽는다. 날짜와 가는 곳을 적지 않았으면 앞에서 말한 것을 이어 쓴다. */
function trip(text, talk) {
  const [, month, date] = /(\d{1,2})월\s*(\d{1,2})일/.exec(text) ?? [], near = ['오늘', '내일', '모레'].findIndex(word => text.includes(word));
  const [thisYear, nextYear] = month ? [0, 1].map(more => `${Number(today().slice(0, 4)) + more}-${month.padStart(2, '0')}-${date.padStart(2, '0')}`) : [];
  const day = month ? (thisYear < today() ? nextYear : thisYear) : near < 0 ? null : addDays(today(), near);
  const places = [...text.matchAll(/김포|서울|부산|김해|제주/g)].map(m => CITY[m[0]]), start = CITY[/(김포|서울|부산|김해|제주)\S{0,2}(에서|발)/.exec(text)?.[1]];
  const from = start ?? (places.length > 1 ? places[0] : null), to = places.find(city => city !== from), before = talk.seen;
  const number = pattern => { const said = pattern.exec(text)?.groups.n; return said ? COUNT[said] ?? Number(said) : 0; };
  const children = number(/(아이|어린이)[는은가이도]? ?(?<n>\d+|하나|한|둘|두|셋|세|넷|네)/), adults = number(/(어른|성인)[은이]? ?(?<n>\d+|하나|한|둘|두|셋|세|넷|네|다섯|여섯)/) || number(/(?<!(아이|어린이)[는은가이도]? ?)(?<n>\d+|한|두|세|네|다섯|여섯) ?(명|사람|석)/) || 1;
  const [brand] = /일반|할인|특가/.exec(text) ?? [];
  return {
    day, places, date: day ?? before?.date, from: from ?? (to && to === before?.to || !to ? before?.from : null), to: to ?? before?.to,
    hours: /아침|오전/.test(text) ? [0, 12] : /저녁|밤/.test(text) ? [17, 24] : /오후|낮/.test(text) ? [12, 24] : [0, 24],
    seats: adults + children, children, bookingClass: brand && CLASS[brand], flightNo: /ZX\d{3,4}/i.exec(text)?.[0].toUpperCase(),
  };
}

const priced = ({ classes }, seats) => classes.filter(c => c.bookableSeats >= seats && !c.sale).sort((a, b) => a.total - b.total);

function open({ date, from, to, hours, bookingClass, flightNo }, seats) {
  return search({ origin: from, destination: to, date, seats }).filter(f => Number(f.departureAt.slice(11, 13)) >= hours[0] && Number(f.departureAt.slice(11, 13)) < hours[1] && (!flightNo || f.flightNo === flightNo))
    .flatMap(f => priced(f, seats).filter(c => !bookingClass || c.bookingClass === bookingClass).slice(0, 1).map(c => ({ ...c, flight: f }))).sort((a, b) => a.total - b.total || (a.flight.departureAt < b.flight.departureAt ? -1 : 1));
}

function flights(about, talk) {
  const { date, from, to, seats, children, hours } = about, route = `${shortDay(date)} ${NAME[from]}에서 ${NAME[to]}로 가는`;
  const looked = [{ tool: 'search_flights', arguments: { origin: from, destination: to, date, seats } }];
  talk.seen = { date, from, to };
  const inTime = open(about, seats), found = inTime.length ? inTime : open({ ...about, hours: [0, 24] }, seats), [best, ...rest] = found;
  if (!best) return none(about, route, looked);
  Object.assign(talk.seen, { flightId: best.flight.flightId, bookingClass: best.bookingClass });
  const others = rest.slice(0, 2).map(x => `${x.flight.departureAt.slice(11, 16)}에 떠나는 ${x.flight.flightNo}편은 ${BRAND[x.bookingClass]} 운임 ${comma(x.total)}원`);
  return { looked, text: (found === inTime ? '' : `${hours[0] ? hours[0] === 17 ? '저녁' : '오후' : '오전'}에는 살 수 있는 편이 없어 그날 전체에서 찾았습니다.\n`)
    + `${route} 가장 싼 편은 ${best.flight.departureAt.slice(11, 16)}에 떠나는 ${best.flight.flightNo}편이고, ${BRAND[best.bookingClass]} 운임으로 어른 한 명이 세금과 수수료까지 ${comma(best.total)}원입니다.${seats > 1 ? ` 어른 ${seats - children}명${children ? `과 어린이 ${children}명` : ''}이면 모두 ${comma(together(best, seats, children))}원입니다.` : ''}`
    + (others.length ? `\n${others.join(', ')}입니다.` : '') + (talk.travellers ? '\n이 편으로 예약해 달라고 하시면 좌석을 잡아 두겠습니다.' : '\n탈 사람을 화면의 칸에 적으시면 좌석을 잡아 드릴 수 있습니다.') };
}

const together = (seat, seats, children) => quote(Array.from({ length: seats }, (_, i) => i < children ? 'CHILD' : 'ADULT'), [{ flightId: seat.flight.flightId, bookingClass: seat.bookingClass }]).total;

function none({ date, from, to }, route, looked) {
  if (date < today() || date >= addDays(today(), DAYS)) return { looked, text: `${route} 편은 아직 팔지 않습니다. 오늘부터 30일 안의 날짜로 다시 말씀해 주세요.` };
  const near = calendar({ origin: from, destination: to, from: addDays(date, -3), days: 7 }).filter(d => d.date !== date).sort((a, b) => a.total - b.total || (a.date < b.date ? -1 : 1));
  const days = [...new Map(near.map(d => [d.date, d])).values()].slice(0, 2).map(d => `${shortDay(d.date)} ${d.brand} 운임 ${comma(d.total)}원`);
  return { looked, text: `${route} 편에는 지금 바로 살 수 있는 좌석이 없습니다.${days.length ? ` 가까운 날로는 ${days.join(', ')}이 있습니다.` : ''} 예약 화면에서는 취소표를 기다리는 대기도 하실 수 있습니다.` };
}

function cheapestDays({ date, from, to, bookingClass = 'M' }) {
  const start = addDays(date ?? addDays(today(), 14), -14), days = calendar({ origin: from, destination: to, from: start < today() ? today() : start, days: 29 }).filter(d => d.bookingClass === bookingClass);
  if (!days.length) return { text: '그 무렵에는 살 수 있는 좌석이 없습니다.' };
  const lowest = Math.min(...days.map(d => d.total)), cheap = days.filter(d => d.total === lowest).slice(0, 4).map(d => shortDay(d.date));
  return { looked: [{ tool: 'price_position', arguments: { origin: from, destination: to, bookingClass } }], text: `${NAME[from]}에서 ${NAME[to]}로 가는 ${BRAND[bookingClass]} 운임은 ${cheap.join(', ')}이 ${comma(lowest)}원으로 가장 쌉니다. 가장 비싼 날은 ${comma(Math.max(...days.map(d => d.total)))}원입니다.` };
}

// ---------- 좌석 잡기와 제안 ----------

function hold(talk, about) {
  if (!talk.travellers) return { text: '좌석을 잡으려면 화면의 "탈 사람" 칸에 이름과 연락처를 먼저 적어 주세요.' };
  if (!about.date || !about.from || !about.to) return where;
  const { passengers, contactPhone } = talk.travellers, seats = passengers.filter(p => seated(p.type)).length, seen = talk.seen;
  const found = open(about, seats), best = found.find(x => !about.day && !about.flightNo && !about.bookingClass && x.flight.flightId === seen?.flightId && x.bookingClass === seen.bookingClass) ?? found[0];
  if (!best) return none(about, `${shortDay(about.date)} ${NAME[about.from]}에서 ${NAME[about.to]}로 가는`, []);
  const segments = [{ flightId: best.flight.flightId, bookingClass: best.bookingClass }], { total } = quote(passengers.map(p => p.type), segments);
  const p = bookInLine({ segments, passengers, contactPhone, expectedTotal: total }, null, null);
  talk.bookings[p.locator] = passengers[0].lastName;
  return { looked: ['search_flights', 'quote_fare', 'hold_seats'].map(tool => ({ tool, arguments: { segments } })),
    text: `${words(best.flight.departureAt)}에 떠나는 ${best.flight.flightNo}편 ${BRAND[best.bookingClass]} 좌석을 ${passengers.length}명으로 잡아 두었습니다. 예약번호는 ${p.locator}이고 모두 ${comma(p.total)}원입니다.\n${words(p.ticketingLimit)}까지 결제하지 않으시면 저절로 취소됩니다. 결제하겠다고 말씀하시면 확인 단추를 보여 드리겠습니다.` };
}

function propose(talk, p, action, amount, more = {}) {
  const token = crypto.randomUUID();
  talk.proposals[token] = { action, locator: p.locator, amount, until: nowMs() + LIFE, ...more };
  return { token, action, locator: p.locator, amount, expiresAt: iso(nowMs() + LIFE) };
}

function checkout(p, talk) {
  requireHeld(p);
  return { looked: [{ tool: 'propose', arguments: { action: 'ISSUE', locator: p.locator } }], proposal: propose(talk, p, 'ISSUE', p.total),
    text: `예약 ${p.locator}의 결제 금액은 ${comma(p.total)}원입니다. 아래에서 카드를 고르고 단추를 누르셔야 결제되고 항공권이 나옵니다.` };
}

/** 금액이 아니라 그 표의 규정을 물었을 때. 결항이나 지연을 겪은 예약에는 이 규정이 쓰이지 않는다. */
const NEVER = { refund: ['환불', '운임을 돌려드리지 않습니다', '언제 환불하셔도 운임을 돌려드리지 않습니다'], change: ['변경', '바꿀 수 없습니다', '다른 편으로 바꿀 수 없습니다'] };
function ticketRule(p, kind) {
  if (p.status !== 'TICKETED' || p.segments.some(x => x.waived)) return null;
  const [name, late, never] = NEVER[kind], all = kind === 'refund' && voidable(p);
  const products = conditions().products.filter(x => p.items.some(i => i.kind === 'FARE' && i.code[0] === x.bookingClass));
  const rules = products.flatMap(x => {
    const fees = x[kind].filter(l => l.allowed), no = x[kind].find(l => !l.allowed);
    return fees.length ? [`${x.name} 운임의 ${name} 수수료는 한 사람의 한 구간마다 ${fees.map(l => `${l.when} ${comma(l.fee)}원`).join(', ')}입니다`, ...(no ? [`${no.when}에는 ${late}`] : [])] : [`${x.name}는 ${never}`];
  });
  return { looked: [{ tool: 'read_booking', arguments: { locator: p.locator } }], text: `${rules.join('. ')} [FARE-08].`
    + (kind === 'refund' ? ' 공항시설사용료와 유류할증료는 돌려드리고, 예매수수료는 돌려드리지 않습니다 [FARE-06].' : products.some(x => x.change[0].allowed) ? ' 새 편의 운임이 더 비싸면 그 차액도 내셔야 합니다 [CHG-02].' : '')
    + (all ? ` 오늘 발권한 항공권이라 오늘 안에 무효로 하시면 낸 돈 ${comma(all)}원을 모두 돌려받으십니다 [TKT-07].` : '') };
}

/** 무효로 할 수 있으면 돌려받을 돈, 아니면 null. */
function voidable(p) {
  try {
    return voidQuote(p);
  } catch (error) {
    if (!(error instanceof Refusal)) throw error;
    return null;
  }
}

/** 발권한 날이면 무효가 낫다. 환불로 제안하면 손님이 예매수수료를 잃는다. */
function moneyBack(p, talk, about, asked) {
  if (p.status === 'HELD' || p.status === 'WAITLISTED') return { proposal: propose(talk, p, 'CANCEL', 0), text: `예약 ${p.locator}은 아직 결제하지 않으셔서 나간 돈이 없습니다. 아래 단추를 누르시면 예약이 취소됩니다.` };
  const { total: back, lines } = refundQuote(p), looked = [{ tool: 'quote_refund', arguments: { locator: p.locator } }];
  const all = voidable(p), later = refundQuote(p, `${addDays(today(), 1)}T00:00:00`).total;
  const [action, amount] = all === null ? ['REFUND', back] : ['VOID', all];
  const text = action === 'VOID' ? `오늘 발권한 항공권이라 무효로 하면 낸 돈 ${comma(all)}원을 모두 돌려받으실 수 있습니다 [TKT-07].`
    : lines.every(l => l.waived) ? `결항이나 지연을 겪으신 예약이라 수수료 없이 낸 돈 ${comma(back)}원을 모두 돌려받으실 수 있습니다 [IRR-04].`
    : `예약 ${p.locator}을 지금 환불하면 ${comma(back)}원을 돌려받으십니다.`;
  return asked ? { looked, proposal: propose(talk, p, action, amount), text: `${text}\n아래 단추를 누르셔야 끝납니다.` } : { looked, text: `${text}${later < all ? ` 내일 환불하시면 ${comma(later)}원입니다.` : ''} 해 달라고 하시면 확인 단추를 보여 드리겠습니다.` };
}

/** 날짜나 시간대만 말하면 그때 뜨는 편으로, 등급만 말하면 같은 편의 다른 등급으로 바꾼다. */
function change(p, talk, { day, hours, bookingClass, flightNo }) {
  const segmentNo = 1 + Math.max(0, p.segments.findIndex(x => flightOf(x).departureAt > now())), old = p.segments[segmentNo - 1], f = flightOf(old);
  const moved = day || flightNo || hours[0] || hours[1] < 24;
  if (p.status !== 'TICKETED') return { text: `예약 ${p.locator}은 아직 결제 전이라 수수료 없이 바꿀 수 있습니다. 내 예약 화면에서 편을 고르시면 됩니다.` };
  if (!moved && !bookingClass) return { text: `${old.waived ? '결항이나 지연을 겪으신 예약이라 앞뒤 7일 안의 편으로 한 번은 더 내실 돈 없이 바꿀 수 있습니다 [IRR-03]. ' : ''}예약 ${p.locator}의 ${words(f.departureAt)} ${f.flightNo}편을 며칠 편으로 바꿀지 말씀해 주세요.` };
  if (bookingClass === 'K') return { text: '산 표를 특가로는 바꿀 수 없습니다 [CHG-02].' };
  const about = { date: day ?? dayOf(f.departureAt), from: f.origin, to: f.destination, hours, flightNo: moved ? flightNo : f.flightNo };
  const other = wish => open({ ...about, bookingClass: wish }, p.seats).find(x => x.bookingClass !== 'K' && (x.flight.flightId !== old.flightId || x.bookingClass !== old.bookingClass));
  const best = other(bookingClass ?? old.bookingClass) ?? other();
  if (!best) return none(about, `${shortDay(about.date)} ${NAME[about.from]}에서 ${NAME[about.to]}로 가는`, []);
  const to = { flightId: best.flight.flightId, bookingClass: best.bookingClass }, { charge, changeFee, seatRefund, waived } = reissueQuote(p, segmentNo, to);
  const cost = waived ? '결항이나 지연을 겪으신 예약이라 더 내실 돈이 없습니다.' : charge > 0 ? `변경 수수료 ${comma(changeFee)}원을 넣어 ${comma(charge)}원을 더 내셔야 합니다.` : charge < 0 ? `${comma(-charge)}원을 돌려받으십니다.` : '더 내실 돈이 없습니다.';
  const seat = seatRefund ? ` 미리 산 자리는 새 편에 없어 그 값 ${comma(seatRefund)}원을 돌려드리는 것까지 셈한 금액입니다.` : '';
  return { looked: [{ tool: 'search_flights', arguments: about }, { tool: 'quote_reissue', arguments: { locator: p.locator, segmentNo, ...to } }], proposal: propose(talk, p, 'REISSUE', charge, { segmentNo, to }),
    text: `${words(f.departureAt)} ${f.flightNo}편을 ${words(best.flight.departureAt)} ${best.flight.flightNo}편 ${BRAND[best.bookingClass]} 운임으로 바꿀 수 있습니다. ${cost}${seat}\n아래 단추를 누르셔야 바뀝니다.` };
}

/** 손님이 확인 단추를 눌렀다. 돈이 움직이는 일은 모두 여기를 지난다. */
export function confirm(id, { token, cardToken }) {
  const talk = talkOf(id), given = talk.proposals[token];
  const charges = given && (given.action === 'ISSUE' || given.action === 'REISSUE') && given.amount > 0;
  if (charges && !cardToken) throw invalid('CARD_REQUIRED', '결제할 카드가 필요합니다.');
  if (!given || given.until < nowMs()) throw conflict('PROPOSAL_GONE', '확인할 수 있는 5분이 지났거나 이미 쓴 제안입니다. 다시 말씀해 주세요.');
  delete talk.proposals[token];
  const { action, locator, amount, segmentNo, to } = given, p = find(locator, talk.bookings[locator]), key = `proposal-${token}`;
  if (action === 'ISSUE') pay(p, { total: amount, cardToken }, key);
  else if (action === 'CANCEL') cancel(p);
  else if (action === 'VOID') voidTickets(p);
  else if (action === 'REFUND') refundTickets(p, amount);
  else reissue(p, segmentNo, { ...to, expectedCharge: amount, cardToken }, key);
  return view(p);
}

// ---------- 메모리 ----------

export const memory = () => ({
  notes: allNotes().map(({ question, ...note }) => note).sort((a, b) => a.id < b.id ? -1 : 1),
  gaps: [...s.gaps].sort((a, b) => b.asked - a.asked || b.id - a.id).slice(0, 50),
});

/** 직원이 답을 적어 승인하면 그때부터 기억이 된다. 다음에 같은 것을 물으면 이 노트로 답한다. */
export function learn(gap, { title, body }) {
  const { question } = take(gap), note = { id: `LEARN-${String(gap).padStart(2, '0')}`, kind: 'LEARNED', title, body, source: '직원이 승인한 답', question };
  s.notes.push(note);
  return { id: note.id, title, body, source: note.source, closeness: null };
}

export const reject = gap => { s.gaps = s.gaps.filter(g => g.id !== gap); };

function take(gap) {
  const found = s.gaps.find(g => g.id === gap);
  if (!found) throw notFound('GAP_NOT_FOUND', '이미 처리한 질문입니다.');
  reject(gap);
  return found;
}
