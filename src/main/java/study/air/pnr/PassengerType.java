package study.air.pnr;

/** 이름은 아마데우스 명세의 travelerType을 따른다. HELD_INFANT는 어른이 안고 타므로 좌석이 없다. */
public enum PassengerType {
    ADULT(true), CHILD(true), HELD_INFANT(false);

    private final boolean seated;

    PassengerType(boolean seated) {
        this.seated = seated;
    }

    public boolean seated() {
        return seated;
    }
}
