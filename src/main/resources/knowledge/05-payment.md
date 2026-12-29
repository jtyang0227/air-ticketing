# 결제와 정산

## PAY-01 손님에게 받는 돈과 항공사에 내는 돈은 다른 흐름이다
> The payment between you (the app owner) and your customers
> The payment between you and the consolidator

출처: flights.md How payment works
뜻: 카드 승인 금액과 항공권 판매 금액은 서로 다른 곳에 기록된다. 두 기록이 맞는지 날마다 맞춰 보는 일이 정산이다.
우리 항공사: 적용. 결제 기록, 결제 회사 기록, 항공권 판매 기록 세 가지를 날마다 새벽 2시 10분에 맞춰 본다.

## PAY-02 여행사와 항공사는 정해진 정산 제도로 돈을 주고받는다
> industry-specific settlement procedure like the BSP or ARC

출처: flights.md Issue a ticket
뜻: 여행사가 판 항공권은 BSP나 ARC라는 제도로 모아서 정산한다. 항공사 홈페이지에서 직접 판 것은 결제 회사와 정산한다.
우리 항공사: 참고. 직접 판매만 있으므로 결제 회사와의 정산만 만든다.

## PAY-03 카드 앞 여섯 자리로 카드 수수료를 미리 안다
> The first 6 digits of the credit card

출처: FlightOffersPrice_v1 payments.binNumber
뜻: 값을 매길 때는 카드 번호 전체가 필요 없다. 앞자리만으로 카드 종류와 수수료를 알 수 있다.
우리 항공사: 적용. 카드 번호는 저장하지 않고 뒤 네 자리만 남긴다.

## PAY-04 결제 수단은 종류를 나눠 기록한다
> other payment method

출처: FlightCreateOrders_v1 OtherPaymentMethod
뜻: 카드, 기업 지갑, 현금, 외상, 환불 안 됨처럼 결제 수단마다 돌려주는 방법이 다르다. 환불은 원래 낸 수단으로 돌려준다.
우리 항공사: 적용. 카드 하나만 받고, 환불은 원래 승인 건을 취소하는 방법으로 그 카드에 돌려준다.

## PAY-05 결제 없는 예약이 쌓이면 좌석이 마른다
> if you book many seats, the inventory

출처: faq.md Why do I get the SEGMENT SELL FAILURE error?
뜻: 시험 환경에서는 돈을 내지 않고 예약할 수 있어서 좌석이 금방 없어진다. 실제 서비스에서도 결제하지 않은 예약을 빨리 거둬야 하는 까닭이다.
우리 항공사: 적용. 특가의 시한을 10분으로 줄이고, 시한이 지난 예약을 10초마다 찾아 거둔다.

## PAY-06 항공권을 판 돈은 비행기가 떠나야 매출이 된다
> revenue is recognized irrespective of whether the passenger travels.

출처: 항공매출안내 타지 않은 손님
뜻: 항공권을 판 돈은 손님을 태울 때까지 맡아 둔 돈이고, 태운 날 매출이 된다. 환불도 변경도 되지 않는 항공권은 손님이 타지 않아도 그 편이 떠난 날 매출이 된다.
우리 항공사: 적용. 새벽에 하루를 닫으면서 그날 떠난 편의 손님을 구간마다 매출로 넘긴다. 공항시설사용료는 공항에 낼 돈이라 매출이 아니다. 변경 수수료는 바꾼 편이 떠난 날에, 환불하고 남은 수수료는 환불한 날에 넘긴다. 할인과 특가는 타지 않아도 운임을 매출로 넘기고, 돌려줄 공항시설사용료와 유류할증료는 손님이 찾아갈 때까지 맡아 둔다.
