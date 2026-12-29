// 연습용 카드. 진짜 카드 번호를 적는 칸은 어디에도 없다.
import { make } from './common.js';

const CARDS = [
  ['1111', '승인되는 카드', '바로 항공권이 나옵니다.'],
  ['0002', '거절되는 카드', '돈이 나가지 않고 예약은 그대로 남습니다.'],
  ['0003', '승인됐는데 답이 사라지는 카드', '결제 회사에 다시 물어보고 항공권을 만듭니다. 돈은 한 번만 나갑니다.'],
  ['0004', '답이 없는 카드', '승인된 거래가 없는 것을 확인하면 결제하기 전으로 돌아갑니다.'],
];

export function cards() {
  return make('fieldset', { class: 'cards' }, make('legend', { class: 'soft small' }, '연습용 카드를 골라 주세요. 어떤 카드를 골라도 진짜 돈은 나가지 않습니다.'),
    CARDS.map(([end, name, what], i) => make('label', {}, make('input', { type: 'radio', name: 'card', value: end, checked: i === 0 }),
      make('span', {}, name, make('small', { class: 'soft' }, what)))));
}

/** 고른 카드와, 두 번 눌러도 한 번만 결제되게 하는 키. 키는 카드 칸을 그릴 때 한 번 정한다. */
export const cardToken = box => 'practice-card-' + box.querySelector('[name=card]:checked').value;
export const newKey = () => 'web-' + crypto.randomUUID();
