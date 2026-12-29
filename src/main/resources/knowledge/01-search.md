# 검색

## FIND-01 한 번에 잡는 좌석은 아홉 석까지다
> Number of seats bookable in a single request. Can not be higher than 9.

출처: FlightCreateOrders_v1 numberOfBookableSeats
뜻: 실제로 더 남아 있어도 한 번의 요청으로 아홉 석까지만 잡을 수 있다. 화면에도 9까지만 보여 준다.
우리 항공사: 적용. FlightService.MAX_SEATS가 9이고, 검색 결과의 남은 좌석도 9에서 자른다.

## FIND-02 목록의 값은 저장해 둔 값이고, 고른 뒤에 다시 확인한다
> This API returns cached prices. Once the dates are chosen, use the

출처: flights.md Search for cheapest flights regardless of the dates
뜻: 최저가 달력처럼 많이 보는 목록은 미리 계산해 둔 값으로 빠르게 보여 주고, 손님이 고른 다음에만 실시간으로 확인한다. 목록이 조금 낡아도 결제 금액은 틀리지 않는다.
우리 항공사: 적용. 검색 목록과 최저가 달력은 서버가 들고 있는 값이라 1초쯤 전의 것일 수 있다. 예약할 때는 반드시 지금 값으로 다시 매긴다.

## FIND-03 닫힌 편과 닫힌 등급은 까닭이 따로 있다
> Status of the segment when it is closed.
> Status of the booking class when it is closed.

출처: FlightAvailabilitiesSearch_v1 closedStatus
뜻: 편이 닫힌 까닭은 결항, 출발함, 팔지 않음 가운데 하나다. 등급이 닫힌 까닭은 대기 받는 중, 대기도 마감, 문의 필요 가운데 하나다. 매진이라고만 하지 않고 대기할 수 있는지를 함께 알려 준다.
우리 항공사: 적용. 매진된 등급은 검색에 남겨 두고 취소표를 기다리는 대기를 받는다. 출발 한 시간 전에 판매가 끝난 편과 결항한 편은 검색에서 뺀다.

## FIND-04 닫힌 등급, 떠난 편, 결항 편은 기본으로 숨긴다
> By default, this API excludes closed booking classes, departed flights, and cancelled flights.

출처: faq.md Flight Availabilities Search
뜻: 살 수 없는 편을 목록에 섞지 않는다. 꼭 보고 싶을 때만 따로 요청한다.
우리 항공사: 적용. 출발 한 시간 전에 판매를 닫고 그 편은 검색에서 뺀다. 결항하면 그 자리에서 판매를 닫고, 그 뒤에 돌아오는 좌석도 다시 팔지 않는다. 좌석이 모자란 등급은 빼지 않고 대기할 수 있다고 표시한다.

## FIND-05 날짜를 앞뒤 사흘까지 넓혀서 찾는다
> Either 1, 2 or 3 extra days around the local date

출처: FlightOffersSearch_v2 dateWindow
뜻: 원하는 날에 자리가 없거나 비싸면 앞뒤 하루에서 사흘까지 함께 본다. 언제나 출발지의 현지 날짜로 센다.
우리 항공사: 적용. AIR 에이전트는 고른 날에 살 수 있는 좌석이 없으면 앞뒤 사흘의 최저가를 이어서 보여 준다.

## FIND-06 여정은 시간 순서대로, 365일 안에서만 만든다
> Dates and times must not be past nor more than 365 days in the future
> Origins and Destinations must be properly ordered in time

출처: FlightOffersSearch_v2 originDestinations
뜻: 지난 날짜와 1년보다 먼 날짜는 받지 않는다. 다음 구간은 앞 구간 뒤에 와야 한다.
우리 항공사: 적용. 다음 편이 앞 편의 도착보다 먼저 떠나면 SEGMENT_ORDER로 거절한다. 운항표는 30일치만 연다.

## FIND-07 값이 싼 편인지 비싼 편인지는 분포로 말한다
> GET itinerary price metric

출처: FlightPriceAnalysis_v1 itinerary-price-metrics
뜻: 같은 노선의 값들을 줄 세워 최저, 아래 4분의 1, 가운데, 위 4분의 1, 최고로 나눈다. 싸다거나 비싸다는 말에 근거가 생긴다.
우리 항공사: 적용. AIR 에이전트는 앞뒤 두 주의 같은 등급 값을 줄 세워, 그날이 싼 순서로 몇 번째인지 숫자로 말한다.

## FIND-08 조회는 예약 시스템을 부르지 않고 답한다
> the look-to-booked ratio dropping from 1,362:1 to just 10:1

출처: 조회분리사례 조회와 예약의 비율
뜻: 특가가 열리면 예약 하나에 조회가 천 번 넘게 온다. 조회를 예약 시스템에서 떼어 내 따로 답하게 하면, 구경하는 손님이 아무리 많아도 사려는 손님이 느려지지 않는다.
우리 항공사: 적용. 앞으로 떠날 편의 좌석과 값을 서버가 들고 있고, 1초마다 그동안 바뀐 것만 데이터베이스에서 읽는다. 그래서 방금 팔린 좌석이 1초쯤 더 보일 수 있다. 그 좌석을 누르면 예약할 때 다시 확인해서 모자란다고 알리고, 돈은 받지 않는다.
