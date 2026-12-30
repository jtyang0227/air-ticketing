import { CODE, fill, find, header, make } from './common.js';
import { ABOUT, crowd } from './crowd.js';
import { STEPS, start } from './steps.js';

const doc = name => `${CODE}/blob/main/docs/${encodeURIComponent(name)}.md`;
const link = (href, name) => make('a', { href }, name);

header();

fill(find('#start'), make('button', { type: 'button', class: 'button', onclick: () => start(0) }, '둘러보기 시작'), link(CODE, '코드부터 보기'));
fill(find('#steps'), STEPS.map((s, i) => make('li', {}, make('h2', {}, make('button', { type: 'button', class: 'link', onclick: () => start(i) }, `${i + 1}. ${s.title}`)),
  make('p', {}, s.act), make('p', { class: 'soft small' }, s.why, ' ', make('a', { class: 'whole', href: doc(s.doc) }, '더 읽기')))));

const SOLVED = [
  ['4석짜리 특가에 8,000명이 몰린다', '특가가-열리는-날', '차례가 된 손님만 예약하고, 줄 서는 요청은 서버 앞에서 기다리게 함', '다른 편을 사는 손님의 응답이 3.2초에서 0.04초'],
  ['승인은 났는데 결제 회사의 답이 사라진다', '좌석과-돈', '다시 결제하지 않고 같은 주문번호로 물어봄', '1분 안에 항공권이 나오고 돈은 한 번만 나감'],
  ['구경하는 손님이 사는 손님을 막는다', '조회가-몰리는-날', '좌석이 바뀐 편만 1초마다 읽어 두고 답함', '초당 2,000번 찾는 동안 예약이 347ms에서 34ms'],
  ['한 곳이 고장 나면 상관없는 손님까지 멈춘다', '장애가-나면', '기다리는 손님이 데이터베이스 연결을 쥐지 않게 함', '거의 모두 실패하던 다른 손님이 평소와 같음'],
  ['하루의 편이 모두 결항한다', '결항-처리', '예약마다 트랜잭션을 나눠 옮기고 문자를 보냄', '685명을 7초에, 서버가 죽어도 빠짐없이'],
  ['직원은 손님의 이름과 연락처를 볼 수 있다', '직원과-개인정보', '맡은 일만큼만 열고, 볼 때마다 고칠 수 없는 표에 남김', '누가 언제 누구의 예약을 열었는지 답할 수 있음'],
  ['정산 쿼리가 느리다', '느린-쿼리', '결제 209만 건을 넣고 실행 계획을 보며 고침', '2.9초에서 11ms'],
  ['AI가 규칙을 지어낸다', '에이전트-평가', '규칙 노트를 근거로 답하고 금액은 코드가 검사', '처음 보는 35문항에서 맞힌 답이 17개에서 33개'],
];
fill(find('#solved'), SOLVED.map(([problem, name, work, result]) => make('tr', {}, make('td', {}, link(doc(name), problem)), make('td', { class: 'soft' }, work), make('td', {}, result))));

find('#about').textContent = ABOUT;
crowd(find('#crowd'));
fill(find('#more'), link(CODE, '코드 보기'), link(doc('표와-관계'), '테이블 관계도'), link(doc('읽는-순서'), '코드를 읽는 순서'));
