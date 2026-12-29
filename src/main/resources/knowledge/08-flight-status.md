# 운항

## FLT-01 파는 단위와 나는 단위는 다르다
> the commercial unit corresponding to the passenger journey traveling between two points with the same flight
> operation of the aircraft between a departure station and the next arrival station

출처: OnDemandFlightStatus_v2 DatedFlight
뜻: 손님에게 파는 구간(segment)은 같은 편명으로 가는 한 번의 여정이고, 레그(leg)는 비행기가 한 번 뜨고 내리는 단위다. 중간에 한 번 내렸다 가는 편은 구간 하나에 레그 둘이다.
우리 항공사: 참고. 모든 편이 직항이라 구간과 레그가 같다.

## FLT-02 편명 뒤에 글자가 붙으면 바뀐 편이다
> 1-letter operational suffix of the flight

출처: OnDemandFlightStatus_v2 FlightDesignator
뜻: 같은 날 같은 편명이 두 번 뜨게 되면 글자를 붙여 구분한다. 그래서 편명과 날짜만으로는 편을 못 가릴 때가 있다.
우리 항공사: 적용. 편명과 출발 시각을 함께 고유하게 두고, 예약은 편의 내부 번호를 가리킨다.

## FLT-03 출발 시각은 예정과 지연을 나눠 적는다
> delays that might be recorded on a timing

출처: OnDemandFlightStatus_v2 Timing
뜻: 예정 시각을 덮어쓰지 않고 지연을 따로 쌓는다. 지연 보상이나 환불을 판단할 때 처음 예정 시각이 필요하기 때문이다.
우리 항공사: 적용. 예정 시각은 그대로 두고 늦어지는 시간을 따로 적는다. 화면에는 예정 시각과 새 시각을 함께 보여 준다. 한 시간 이상 늦어지면 수수료 없이 바꾸거나 모두 돌려받을 수 있다.

## FLT-04 파는 회사와 나르는 회사가 다를 수 있다
> including both operating and marketing details when applicable

출처: FlightCreateOrders_v1 FlightSegment
뜻: 공동운항 편은 판매 편명과 운항 항공사가 다르다. 손님에게 실제로 타는 항공사를 알려야 한다.
우리 항공사: 참고. 공동운항은 없다.
