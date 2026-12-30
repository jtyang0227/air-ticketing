package study.air.desk;

import java.util.List;

import study.air.flight.Flight;

/** 직원이 보는 편 하나. seats는 비행기의 좌석 수다. 등급마다 나눈 정원을 모두 더한 것이 이보다 적으면 그만큼은 팔지 않는 좌석이다. */
record FlightSheet(Flight flight, String aircraft, int seats, List<Line> classes) {
    /** left는 지금 살 수 있는 좌석, waiting은 대기 손님, amount는 어른 한 명의 운임이다. 결항한 편은 정원이 남아 있어도 left가 0이다. */
    record Line(String bookingClass, String brand, int capacity, int booked, int left, int waiting, long amount) {
    }
}
