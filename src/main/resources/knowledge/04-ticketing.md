# 발권

## TKT-01 항공권은 돈을 받았고 탈 권리가 있다는 확인이다
> ticket is a confirmation that payment has been received, the reservation has been logged, and the customer has the right to enjoy the flight.

출처: flights.md Issue a ticket
뜻: 결제, 예약 기록, 탑승 권리 세 가지가 모두 맞아야 항공권을 낸다. 하나라도 빠지면 발권하지 않는다.
우리 항공사: 적용. 결제 승인 뒤 예약을 다시 잠가 상태를 확인하고 항공권을 만든다. 만들지 못하면 결제를 취소한다.

## TKT-02 항공권 번호는 항공사 번호 세 자리로 시작한다
> Identifier of the travel document prefixed by its owner code [NALC - 3 digits].

출처: FlightCreateOrders_v1 AirTravelDocumentCommon.documentNumber
뜻: 앞 세 자리로 어느 항공사가 낸 항공권인지 안다. 뒤에 열 자리 일련번호가 붙어 모두 열세 자리다.
우리 항공사: 적용. 가상 항공사라서 실제 항공사와 겹치지 않게 000으로 시작한다.

## TKT-03 항공권에는 다섯 가지 상태가 있다
> Status of the travel document contained in the fare element

출처: FlightCreateOrders_v1 documentStatus
뜻: 발행됨(ISSUED), 환불됨(REFUNDED), 무효(VOID), 교환의 원본(ORIGINAL), 교환됨(EXCHANGED)이 있다. 기록은 지우지 않고 상태만 바꾼다.
우리 항공사: 적용. 항공권은 ISSUED, VOID, REFUNDED, EXCHANGED로 두고, 새 항공권에 원래 번호를 적어 잇는다.

## TKT-04 항공권은 승객마다 나오고 구간을 묶는다
> id of the impacted traveler
> Ids of the impacted segments

출처: FlightCreateOrders_v1 AirTravelDocument
뜻: 두 사람이 왕복하면 항공권은 두 장이고, 한 장에 가는 편과 오는 편이 들어 있다. 구간마다 쿠폰 한 장이 있어 따로 쓰인다.
우리 항공사: 적용. 승객마다 항공권 한 장, 구간마다 쿠폰 한 줄을 만든다. 유아도 항공권을 받는다.

## TKT-05 항공권 말고도 돈을 받는 문서가 있다
> Type of the travel document

출처: FlightCreateOrders_v1 documentType
뜻: 전자항공권(ETICKET)은 비행에, EMD는 추가 수하물이나 좌석 지정, 변경 수수료 같은 부가 서비스에 쓴다.
우리 항공사: 적용. 위탁 수하물을 더 사면 항공권과 따로 번호가 나온다. 무료로 맡기는 무게는 일반과 할인이 한 사람에 15kg이고, 특가에는 없다. 더 맡기려면 항공권을 산 뒤 내 예약 화면에서 산다. 값은 5kg에 8,000원, 10kg에 16,000원, 15kg에 24,000원, 20kg에 32,000원이고, 한 사람이 한 구간에 20kg까지 더할 수 있다. 기내에는 누구나 10kg까지 가지고 탄다. 출발 24시간 전까지 사고, 그때까지는 하나씩 취소해 낸 값을 모두 돌려받는다. 항공권을 환불하면 이 값도 모두 돌려받고, 편을 바꾸면 산 수하물은 새 편으로 옮겨 간다.

## TKT-06 이미 탄 구간은 되돌릴 수 없다
> indicator set to true if segment is flown

출처: FlightOrderManagement_v1 isFlown
뜻: 탑승한 구간에는 표시가 남고, 그 구간은 환불이나 변경에서 빠진다.
우리 항공사: 적용. 아직 타지 않은 구간만 환불하거나 바꿀 수 있다. 왕복에서 가는 편을 이미 탔으면 오는 편만 된다. 탑승 수속을 마쳤으면 내 예약 화면에서 수속부터 취소해야 한다.

## TKT-07 발권한 뒤의 일은 취소, 변경, 무효로 나뉜다
> Full post-ticketing capabilities include all available post-ticketing actions, such as cancellations, changes, and voiding.

출처: glossary.md Full Post Ticketing Capabilities
뜻: 무효(void)는 발권을 없던 일로 하는 것이고, 환불은 규정대로 돈을 돌려주는 것이고, 변경은 새 항공권으로 바꾸는 것이다. 회계에서 남는 기록이 서로 다르다.
우리 항공사: 적용. 무효는 발권한 날 안에만 되고 예매수수료까지 낸 돈을 모두 돌려준다. 다음 날부터는 환불 규정을 따른다. 한 번 변경해서 다시 받은 항공권은 무효로 할 수 없다.

## TKT-08 발권을 미루면 돈을 받을 시간이 생긴다
> Delayed ticketing allows travel agents to postpone ticket issuance until a specified time

출처: glossary.md Delayed Ticketing
뜻: 예약과 발권 사이에 시간을 두면 손님은 결제할 여유를 얻고, 항공사는 그동안 좌석을 못 판다. 그래서 운임마다 시간을 다르게 준다.
우리 항공사: 적용. 결제할 시간으로 일반은 24시간, 할인은 3시간, 특가는 10분을 준다. 그 전에 판매가 끝나는 편이면 출발 한 시간 전까지다.
