package study.air.desk;

import java.util.List;

import study.air.flight.Flight;

/** 직원이 보는 편 하나. seats는 비행기의 좌석 수로, 등급마다 나눈 정원을 모두 더하면 언제나 이 수다. */
record FlightSheet(Flight flight, int seats, List<Line> classes) {
    /** left는 지금 살 수 있는 좌석, waiting은 대기 손님, amount는 어른 한 명의 운임이다. 결항한 편은 정원이 남아 있어도 left가 0이다. */
    record Line(String bookingClass, String brand, int capacity, int booked, int left, int waiting, long amount) {
    }
}
