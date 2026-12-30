package study.air.fare;

import java.time.LocalDate;
import java.time.Period;

/** 이름은 아마데우스 명세의 travelerType을 따른다. HELD_INFANT는 어른이 안고 타므로 좌석이 없다. */
public enum PassengerType {
    ADULT(true, 12, 200), CHILD(true, 0, 12), HELD_INFANT(false, 0, 2);

    private final boolean seated;
    private final int from;
    private final int below;

    PassengerType(boolean seated, int from, int below) {
        this.seated = seated;
        this.from = from;
        this.below = below;
    }

    public boolean seated() {
        return seated;
    }

    /** 이 나이가 되기 전까지다. */
    public int below() {
        return below;
    }

    /** 나이는 예약하는 날이 아니라 출발하는 날로 따진다. */
    public boolean fits(LocalDate birthDate, LocalDate departure) {
        int age = Period.between(birthDate, departure).getYears();
        return !birthDate.isAfter(departure) && age >= from && age < below;
    }
}
