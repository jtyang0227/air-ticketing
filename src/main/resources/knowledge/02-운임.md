# 운임과 요금 규정

## FARE-01 예약 직전에 좌석과 값을 다시 확인한다
> The availability and price of airfare fluctuate, so it’s important to confirm before proceeding to book.

출처: flights.md Confirm Fares
뜻: 찾은 시각과 예약하는 시각 사이에 값과 좌석이 바뀐다. 그래서 검색, 값 확인, 예약을 서로 다른 단계로 둔다.
우리 항공사: 적용. 예약할 때 서버가 값을 새로 매겨 저장하고, 결제할 때 그 값을 쓴다.

## FARE-02 본 값과 지금 값이 다르면 멈춘다
> Current grandTotal price (2780.28) is different from request one (2779.58)

출처: flights.md Price discrepancy
뜻: 손님이 화면에서 본 총액을 함께 받아 지금 총액과 비교한다. 다르면 발권하지 않고 두 금액을 모두 알려 준 뒤 다시 확인받는다.
우리 항공사: 적용. 손님이 본 총액과 지금 총액이 다르면 PRICE_CHANGED로 멈추고 두 금액을 모두 알려 준다.

## FARE-03 허용할 값 차이를 숫자로 정해 둔다
> The price margin percentage (plus or minus) that the booking can tolerate. When set to 0

출처: FlightCreateOrders_v1 Extended_Price.margin
뜻: 값이 조금 달라져도 그냥 진행할지를 미리 정한다. 0이면 1원도 봐주지 않는다.
우리 항공사: 적용. 허용하는 차이는 0원이다. 손님이 확인하지 않은 금액은 결제하지 않는다.

## FARE-04 운임 이름표는 등급 글자로 시작한다
> Fare basis specifying the rules of a fare. Usually, though not always, is composed of the booking class code

출처: FlightCreateOrders_v1 fareBasis
뜻: 운임마다 이름표(fare basis)가 있고, 이 이름표로 환불, 변경, 발권 시한 규정을 찾는다. 같은 비행기 같은 좌석이라도 이름표가 다르면 규정이 다르다.
우리 항공사: 적용. 일반(YFLEX), 할인(MSAVE), 특가(KSALE) 세 가지를 두고 환불, 변경, 발권 시한 규정을 이름표에 붙인다.

## FARE-05 총액은 운임, 세금, 수수료로 나눠 저장한다
> Amount without taxes
> type of fee

출처: FlightCreateOrders_v1 Price
뜻: 총액 하나만 저장하면 환불할 때 무엇을 돌려줄지 알 수 없다. 운임, 세금, 발권 수수료를 항목으로 나눠 저장한다.
우리 항공사: 적용. 승객과 구간마다 운임, 공항시설사용료, 유류할증료, 예매수수료를 한 줄씩 저장한다. 화면의 총액은 이 네 가지를 모두 더한 값이다.

## FARE-06 돌려주는 세금이 따로 있다
> The amount of taxes which are refundable

출처: FlightCreateOrders_v1 refundableTaxes
뜻: 운임은 환불이 안 되더라도 타지 않은 구간의 공항 이용료 같은 세금은 돌려줄 수 있다. 항목마다 돌려주는지 아닌지를 표시해 둔다.
우리 항공사: 적용. 특가는 운임을 돌려주지 않지만 공항시설사용료와 유류할증료는 돌려준다. 예매수수료는 어느 운임이든 환불할 때 돌려주지 않는다.

## FARE-07 바꾸는 일에는 여섯 가지 이름이 있다
> This defines what type of modification is concerned in this rule.

출처: FlightOffersPrice_v1 TermAndCondition.category
뜻: 환불(REFUND), 교환(EXCHANGE), 재확인(REVALIDATION), 재발행(REISSUE), 재예약(REBOOK), 취소(CANCELLATION)로 나눈다. 재확인은 항공권 번호를 그대로 두고 편만 고치는 일이고, 재발행은 새 번호를 만드는 일이다.
우리 항공사: 적용. 환불 규정과 변경 규정을 따로 두고, 발권한 뒤의 변경은 새 번호를 만드는 재발행으로 처리한다.

## FARE-08 규정에는 최대 위약금과 해당 없음 표시가 있다
> A string representing the maximum penalty amount for the given rule.
> A boolean indicating if the rule does not apply to the fare.

출처: flights.md Return fare rules
뜻: 수수료가 0원인 것과 아예 할 수 없는 것은 다르다. 그래서 금액과 가능 여부를 따로 적는다.
우리 항공사: 적용. 규정 한 줄에 가능 여부와 수수료를 따로 저장하고, 출발까지 남은 날에 따라 줄을 고른다. 환불 수수료는 출발 7일 전까지가 가장 싸고, 출발한 뒤가 가장 비싸거나 아예 안 된다.

## FARE-09 승객 유형은 나이로 정한다
> traveler type age restrictions : CHILD < 12y, HELD_INFANT < 2y, SEATED_INFANT < 2y, SENIOR >=60y

출처: FlightCreateOrders_v1 TravelerType
뜻: 두 살 미만은 안고 타는 유아이거나 좌석을 산 유아이고, 열두 살 미만은 어린이다. 손님이 고른 유형을 그대로 믿지 않고 생일로 확인한다.
우리 항공사: 적용. 어린이와 유아는 생일을 받아 예약하는 날이 아니라 출발하는 날의 나이로 확인한다. 안고 타는 유아는 돈을 내지 않고, 어린이는 일반과 할인에서 어른 운임의 75퍼센트, 특가에서는 어른과 같은 운임을 낸다.

## FARE-10 바로 발권해야 하는 운임이 있다
> If true, inform that a ticketing will be required at booking step.

출처: FlightCreateOrders_v1 instantTicketingRequired
뜻: 좌석만 잡아 두고 결제를 미루지 못하게 하는 표시다. 싼 좌석을 결제 없이 묶어 두는 일을 막는다.
우리 항공사: 적용. 특가는 예약하고 10분 안에 결제하지 않으면 예약이 취소되고 좌석이 다음 사람에게 넘어간다.

## FARE-11 정한 날까지는 매긴 값을 지켜 준다
> this flight offer is guaranteed to be thereafter valid for ticketing until this date (included)

출처: FlightCreateOrders_v1 lastTicketingDate
뜻: 예약한 날에 매긴 값은 발권 마감일까지 유효하다. 마감일이 지나면 다시 매긴다.
우리 항공사: 적용. 저장한 값은 발권 시한까지 지켜 준다. 결제하기 전에 구간을 바꾸면 그 값은 버리고 다시 매긴다.

## FARE-12 더 받는 돈은 따로 표시한다
> 'A'signifies additional collection.

출처: FlightCreateOrders_v1 ElementaryPrice.amount
뜻: 재발행 때 새 운임이 더 비싸면 차액만 더 받는다. 금액 뒤에 A를 붙여 처음 받은 돈과 구분한다.
우리 항공사: 적용. 재발행 차액은 처음 결제에 합치지 않고 새 결제로 따로 저장한다.

## FARE-13 같은 좌석도 조건을 묶어 다른 상품으로 판다
> The name of the Fare Family corresponding to the fares.

출처: FlightCreateOrders_v1 brandedFare
뜻: 수하물, 변경, 환불 조건을 묶어 이름을 붙인 상품이 운임 가족(fare family)이다. 손님은 글자 하나보다 이름과 조건을 보고 고른다.
우리 항공사: 적용. 화면에는 Y, M, K 대신 일반, 할인, 특가라는 이름과 환불, 변경 조건을 함께 보여 준다.
