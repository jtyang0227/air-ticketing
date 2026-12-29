package study.air.boarding;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import study.air.common.BookingException;
import study.air.flight.Flight;

/**
 * 탑승권 바코드에 담는 글자. IATA 규격(결의 792호, BCBP)에서 한 구간짜리에 꼭 있어야 하는 60자만 쓴다.
 * 날짜는 해를 적지 않고 그해의 몇 번째 날인지만 적는다.
 */
record BoardingPass(String name, String locator, String origin, String destination, String flightNo, int dayOfYear, String seatNo, int sequenceNo) {
    private static final Pattern FORM = Pattern.compile(
            "M1(.{20})E([A-Z0-9 ]{7})([A-Z]{3})([A-Z]{3})([A-Z0-9]{2}[A-Z0-9 ])(\\d{4}[\\d ])(\\d{3})[A-Z](\\d{3}[A-Z])(\\d{4}[\\d ])\\d[0-9A-F]{2}.*");

    static BoardingPass of(Traveller who, String locator, Flight flight) {
        return new BoardingPass(who.lastName() + "/" + who.firstName(), locator, flight.origin(), flight.destination(), flight.flightNo(),
                flight.departureAt().getDayOfYear(), who.seatNo(), who.sequenceNo());
    }

    static BoardingPass read(String code) {
        Matcher m = FORM.matcher(code);
        if (!m.matches()) {
            throw BookingException.invalid("BAD_PASS", "탑승권으로 읽을 수 없는 코드입니다.");
        }
        return new BoardingPass(m.group(1).trim(), m.group(2).trim(), m.group(3), m.group(4), m.group(5).trim() + number(m.group(6)), number(m.group(7)),
                m.group(8).replaceFirst("^0+", ""), number(m.group(9)));
    }

    /** 끝의 1은 수속을 마쳤다는 표시, 00은 덧붙인 것이 없다는 표시다. */
    String code() {
        return "M1%-20.20sE%-7s%s%s%-3s%04d %03dY%s%04d 100".formatted(name, locator, origin, destination, flightNo.substring(0, 2),
                Integer.parseInt(flightNo.substring(2)), dayOfYear, "0".repeat(4 - seatNo.length()) + seatNo, sequenceNo);
    }

    boolean isFor(Flight flight) {
        return flightNo.equals(flight.flightNo()) && origin.equals(flight.origin()) && destination.equals(flight.destination())
                && dayOfYear == flight.departureAt().getDayOfYear();
    }

    private static int number(String digits) {
        return Integer.parseInt(digits.trim());
    }
}
