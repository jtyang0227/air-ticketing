// 2분 둘러보기의 네 걸음. 화면을 옮겨 다니는 동안 무엇을 누르면 되는지 위쪽에 적어 준다.
import { make, remembered } from './common.js';

export const STEPS = [
  { page: 'sale.html', title: '특가 줄 서기', doc: '특가가-열리는-날',
    act: '‘기다리지 않고 연습 특가 열기’를 누르고, 10초 뒤에 열리면 줄을 섭니다. 가짜 손님 500명과 함께 기다리는 동안 탈 사람을 적어 두고, 차례가 되면 편을 골라 좌석을 잡습니다.',
    why: '기다리는 손님은 Redis만 보고, 차례가 된 손님만 Oracle로 갑니다.' },
  { page: 'trip.html', title: '답이 사라진 결제', doc: '좌석과-돈',
    act: '잡은 좌석을 ‘승인됐는데 답이 사라지는 카드’로 결제합니다. 1분 안에 항공권이 나옵니다.',
    why: '다시 결제하지 않고 같은 주문번호로 물어봅니다. 결제 단추를 여러 번 눌러도 돈은 한 번만 나갑니다.' },
  { page: 'desk.html', title: '결항과 문자', doc: '결항-처리',
    act: '당직 책임자로 들어가 방금 산 편을 결항시키고 내 예약을 엽니다. 먼저 예약한 손님부터 옮기므로 몇 초 뒤에 옮겨진 편과 받은 문자가 나옵니다.',
    why: '예약마다 트랜잭션을 나눠 옮깁니다. 도중에 서버를 죽여도 빠뜨리거나 두 번 옮긴 예약이 없었습니다.' },
  { page: 'desk-watch.html', title: '직원의 성능 화면', doc: '느린-쿼리',
    act: '요청 수와 응답 시간, 데이터베이스 연결, 가장 오래 일한 SQL을 봅니다. 그림을 가리키면 그 1초의 값이 나옵니다.',
    why: '결제 209만 건을 넣고 실행 계획을 보며 정산 쿼리를 2.9초에서 11ms로 줄였습니다.' },
];

/** 결항시킬 편은 산 편이 뜨는 날에 있다. */
const address = i => STEPS[i].page + (i === 2 && remembered()?.day ? `?date=${remembered().day}` : '');

export function start(i) {
  sessionStorage.setItem('tour', i);
  location.href = address(i);
}

/** 둘러보는 동안에만 보인다. 좌석을 잡고 내 예약으로 넘어가는 것처럼 스스로 다음 화면에 오면 한 걸음 나아간다. */
export function steps(file) {
  let now = Number(sessionStorage.getItem('tour'));
  if (STEPS[now + 1]?.page === file) sessionStorage.setItem('tour', ++now);
  const step = STEPS[now], next = STEPS[now + 1], seat = remembered();
  const there = file === step.page || file === 'desk-login.html' && step.page.startsWith('desk');   // 직원 화면은 로그인을 거쳐 열린다
  const box = make('aside', { class: 'wrap steering', 'aria-label': '2분 둘러보기' }, make('div', {},
    make('p', {}, make('b', {}, `둘러보기 ${now + 1}/${STEPS.length}. ${step.title}`)),
    make('p', {}, step.act, now === 1 && !seat && [' 잡은 좌석이 없으면 ', make('a', { href: 'book.html' }, '예약'), '에서 아무 편이나 골라 주세요.'], now === 2 && seat?.flightNo && ` 방금 산 편은 ${seat.flightNo}편입니다.`),
    make('p', { class: 'actions' },
      !there ? make('a', { href: address(now) }, '하던 곳으로 돌아가기') : now === 2 && seat && make('a', { href: 'trip.html' }, '내 예약 열기'),
      next ? make('button', { type: 'button', class: 'button quiet', onclick: () => start(now + 1) }, `다음, ${next.title}`) : make('a', { class: 'button quiet', href: 'tour.html#made', onclick: stop }, '어떻게 만들었는지 보기'),
      make('button', { type: 'button', class: 'link', onclick: () => { stop(); box.remove(); } }, '그만 보기'))));
  return box;
}

const stop = () => sessionStorage.removeItem('tour');
