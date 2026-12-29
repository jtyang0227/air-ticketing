# 좌석표

## SEAT-01 좌석에는 세 가지 상태가 있다
> the seat is not occupied and is available to book

출처: flights.md Select a seat
뜻: 고를 수 있음(AVAILABLE), 비었지만 이 손님은 못 고름(BLOCKED), 이미 찼음(OCCUPIED)으로 나눈다. 못 고르는 까닭이 다르면 다르게 보여 준다.
우리 항공사: 참고. 좌석 번호를 고르는 기능은 아직 없다. 좌석 수만 다룬다.

## SEAT-02 비상구 자리에는 어린이가 앉을 수 없다
> children may not sit in exit rows

출처: flights.md Select a seat
뜻: 같은 빈자리라도 승객 유형이나 운임에 따라 막힌다. 그래서 좌석 상태는 승객마다 따로 계산한다.
우리 항공사: 참고. 좌석 지정을 만들 때 승객 유형을 함께 확인해야 한다.

## SEAT-03 고른 좌석 값은 총액에 넣어 다시 확인한다
> to get a final order summary with the included seat

출처: flights.md Select a seat
뜻: 좌석 지정료나 수하물 값도 운임과 같은 방법으로 총액에 넣고, 예약 직전에 한 번 더 확인한다.
우리 항공사: 참고. 부가 서비스를 넣으면 요금 항목을 한 줄 더하면 된다.
