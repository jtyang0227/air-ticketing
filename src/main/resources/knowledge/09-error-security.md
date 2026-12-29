# 오류와 보안

## ERR-01 오류는 번호, 제목, 설명, 원인 위치로 알려 준다
> an application-specific error code
> an object containing references to the source of the error

출처: FlightCreateOrders_v1 Issue
뜻: 화면이나 다른 시스템은 문장이 아니라 번호로 판단한다. 문장은 사람이 읽는 용도다.
우리 항공사: 적용. 규칙 때문에 거절하는 답에는 모두 code와 우리말 설명을 함께 붙인다. 화면은 code를 보고 목록을 다시 불러올지 정하고, 손님에게는 설명을 보여 준다.

## ERR-02 좌석 판매 실패는 다시 확인하라는 신호다
> The good practice here is to use Flight Offers Price right before booking and avoid last-minute flights

출처: faq.md Why do I get the SEGMENT SELL FAILURE error?
뜻: 같은 요청을 그대로 반복해도 결과는 같다. 다시 찾아서 남은 좌석을 보여 줘야 한다.
우리 항공사: 적용. 좌석이 모자라다는 답(NO_SEATS)을 받으면 같은 요청을 다시 보내지 않는다. 예약 화면은 목록을 지금 좌석으로 고쳐서 다른 편이나 대기를 고르게 한다.

## ERR-03 권한을 주는 표는 짧게 살아 있어야 한다
> The access token is valid for 1800 seconds (30mins).

출처: faq.md How long is my Self-Service access token valid for?
뜻: 새어 나가도 오래 쓰지 못하게 권한 표에 끝나는 시각을 둔다.
우리 항공사: 적용. AIR 에이전트가 제안한 일의 확인 표는 5분 뒤에 못 쓰게 되고, 한 번만 쓸 수 있다.

## ERR-04 키는 저장소에 올리지 않는다
> we automatically revoke API keys that are publicly searchable

출처: faq.md Can I use my API key in a public repository?
뜻: 공개 저장소에 올라간 키는 곧바로 막힌다. 키는 환경 변수에 둔다.
우리 항공사: 적용. 데이터베이스 비밀번호와 Gemini 키는 환경 변수로 받는다. 내 컴퓨터에서만 쓰는 연습용 비밀번호는 기본값으로 적어 두었다.

## ERR-05 부가 서비스를 못 붙이면 예약 전체를 거절한다
> ONE OR MORE SERVICES ARE NOT AVAILABLE

출처: flights.md Confirm the final price and book
뜻: 손님이 고른 것 가운데 하나라도 안 되면 조용히 빼지 않고 전체를 멈추고 알린다.
우리 항공사: 적용. 손님이 고른 것과 다른 예약을 만들지 않는다.
