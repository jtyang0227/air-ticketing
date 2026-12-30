package study.air.staff;

/** 여러 손님이 한꺼번에 나오는 목록에서는 이름과 연락처의 가운데를 가린다. 다 보려면 예약을 하나씩 열어야 하고, 그러면 누가 열었는지 남는다(PrivacyLog). */
public final class Mask {
    private Mask() {
    }

    /** HONG GILDONG은 HONG G******이 된다. */
    public static String name(String name) {
        return name.replaceAll("(?<= .{1,40})\\S|(?<= )\\S$", "*");
    }

    /** 010-1234-5678은 010-****-5678이 된다. 전화한 손님이 부르는 끝 네 자리와 견줄 수 있게 끝은 남긴다. */
    public static String phone(String phone) {
        long digits = phone.chars().filter(Character::isDigit).count();
        StringBuilder shown = new StringBuilder();
        int no = 0;
        for (char c : phone.toCharArray()) {
            boolean hidden = Character.isDigit(c) && ++no > 3 && no <= digits - 4;
            shown.append(hidden ? '*' : c);
        }
        return shown.toString();
    }
}
