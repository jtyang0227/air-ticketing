# 예약

## BOOK-01 예약과 발권은 다른 단계다
> Booking a flight involves two key steps: generating a flight order and issuing the ticket.

출처: glossary.md Reservation vs. Ticket Issued
뜻: 예약(PNR)을 만들면 좌석만 잡힌 상태다. 결제하고 발권해야 탈 권리가 생긴다.
우리 항공사: 적용. 예약은 HELD로 시작하고, 발권해야 TICKETED가 된다.

## BOOK-02 한 예약에는 아홉 명, 유아까지 열여덟 명이다
> Maximum number of passengers older than 2 yo (CHILD, ADULT, YOUGHT): 9. Each adult can travel with one INFANT so maximum total number of passengers: 18

출처: FlightOffersSearch_v2 travelers
뜻: 좌석을 쓰는 승객은 아홉 명까지다. 어른 한 명이 유아 한 명을 안을 수 있어서 모두 합치면 열여덟 명이 된다. 더 많으면 예약을 나눠야 한다.
우리 항공사: 적용. 좌석을 쓰는 승객이 열 명이면 SEAT_COUNT로 거절한다.

## BOOK-03 안고 타는 유아는 어른 한 명에게 묶인다
> corresponds to the adult traveler's id who will share the seat

출처: FlightCreateOrders_v1 associatedAdultId
뜻: 안고 타는 유아는 좌석을 쓰지 않고, 함께 앉을 어른의 번호를 반드시 가진다. 어른 한 명에 유아 한 명이다.
우리 항공사: 적용. 안을 어른이 없거나 같은 어른에게 둘이 붙으면 INFANT_ADULT로 거절하고, 데이터베이스의 고유 인덱스로 한 번 더 막는다.

## BOOK-04 구간마다 예약 상태가 있다
> booking status of the segment

출처: FlightOrderManagement_v1 bookingStatus
뜻: 확정(CONFIRMED), 대기(WAITLISTED), 취소(CANCELLED), 처리 중(PENDING), 거절(DENIED)이 있다. 대기는 좌석을 아직 못 잡았지만 순서를 가진 상태다.
우리 항공사: 적용. 매진된 등급은 한 구간씩 대기를 받고, 좌석이 돌아오면 먼저 온 순서로 확정한다. 확정되면 두 시간 안에 결제해야 하고, 출발 세 시간 전까지 확정되지 않으면 대기가 끝난다.

## BOOK-05 구간 하나라도 못 잡으면 예약 전체를 만들지 않는다
> Could not sell segment 1

출처: flights.md Price discrepancy
뜻: 왕복에서 가는 편만 잡힌 예약은 손님에게 쓸모가 없다. 한 구간이라도 실패하면 이미 잡은 좌석까지 돌려놓는다.
우리 항공사: 적용. 모든 구간을 한 트랜잭션에서 잡고, 실패하면 NO_SEATS로 모두 되돌린다.

## BOOK-06 시한을 넘기면 취소하거나 직원에게 보낸다
> cancel the reservation at a wished date if the payment is not done
> queue the reservation at a wished date if the payment is not done

출처: FlightCreateOrders_v1 TicketingAgreementOption
뜻: 정한 때까지 결제하지 않으면 자동으로 취소(DELAY_TO_CANCEL)하거나, 직원이 살펴볼 목록(DELAY_TO_QUEUE)에 넣는다. 예약마다 고를 수 있다.
우리 항공사: 적용. 시한이 지나면 자동으로 취소하고 좌석을 돌려놓는다. 일곱 명 이상 단체는 직원에게 먼저 알리고 하루를 더 준다. 특가는 단체여도 바로 취소한다.

## BOOK-07 시각을 적지 않으면 현지 0시에 처리한다
> When no time is specified, reservation is queued or cancelled at 00:00.

출처: FlightCreateOrders_v1 TicketingAgreementOption
뜻: 날짜만 적으면 그날 0시, 곧 하루가 시작될 때 처리된다. 그날 끝까지라고 오해하기 쉬운 부분이다.
우리 항공사: 적용. 날짜만 저장하지 않고 분까지 적은 한국 시각을 저장한다.

## BOOK-08 발권한 뒤에는 예약만 지울 수 없다
> Cancellation is possible with the Flight Orders Management API as long as the booking has not been issued

출처: faq.md How can I cancel a flight?
뜻: 항공권이 나온 뒤에 예약만 지우면 돈을 받은 항공권이 허공에 뜬다. 발권한 예약은 무효나 환불로 항공권부터 정리한다.
우리 항공사: 적용. 발권한 예약을 취소하려고 하면 TICKETED_PNR로 거절하고 무효나 환불을 안내한다.

## BOOK-09 발권 전에는 지우고 다시 예약한다
> You will need to delete the booking and rebook with the modifications.

출처: faq.md How can I modify my booking once the ticket is issued?
뜻: 발권 전이면 돈이 오가지 않았으므로 고치는 것보다 새로 예약하는 편이 단순하고 안전하다.
우리 항공사: 적용. 결제하기 전에는 수수료 없이 취소하고 다시 예약할 수 있다. 한 구간만 다른 편으로 바꿀 수도 있는데, 값은 새로 매기고 결제 시한은 늘어나지 않는다.

## BOOK-10 직원이 볼 일은 대기열에 모은다
> Queuing involves assigning a booking to a specific queue within a consolidator’s ticketing system.

출처: glossary.md Queuing
뜻: 기계가 혼자 끝내지 못한 예약을 종류별 목록에 넣고 사람이 하나씩 처리한다. 손님이 기다리는 특가 대기열과는 다른 것이다.
우리 항공사: 적용. 결제 결과를 모르는 건, 정산이 어긋난 건, 시한이 지난 단체 예약, 확정된 대기 예약을 직원 처리 목록(work_queue)에 넣는다. 직원이 처리하면 목록에서 내린다. 돈을 돌려주지 못한 건처럼 기계가 계속 다시 해 보는 일은 풀릴 때까지 다시 올라온다.

## BOOK-11 한 번 산 여정이 예약 여러 개로 나뉠 수 있다
> this pricing solution is expected to yield multiple records

출처: FlightCreateOrders_v1 nonHomogeneous
뜻: 항공사가 다르거나 시스템이 다르면 예약번호가 여러 개 생긴다. 하나만 취소되어도 여정 전체가 깨질 수 있다.
우리 항공사: 참고. 한 항공사만 다루므로 생기지 않는다.

## BOOK-12 다른 회사 시스템의 예약번호를 함께 적어 둔다
> In case of a codeshare relation, it enables to identify the operating PNR.

출처: FlightCreateOrders_v1 AssociatedRecordCommon.reference
뜻: 공동운항이면 파는 회사와 나르는 회사에 예약이 하나씩 생긴다. 상대 예약번호를 저장해 두어야 서로 맞춰 볼 수 있다.
우리 항공사: 참고. 다른 항공사와 이어 팔 때 필요한 칸이다.

## BOOK-13 연락처는 쓰임을 정해 받는다
> is standard contact that are not share with third party outside of Amadeus

출처: FlightCreateOrders_v1 ContactPurpose
뜻: 영수증용인지, 안내용인지, 다른 회사에 넘겨도 되는지를 연락처마다 표시한다.
우리 항공사: 참고. 연락처 하나만 받고, 화면과 기록에는 뒤 네 자리만 보여 준다.
