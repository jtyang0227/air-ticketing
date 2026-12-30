package study.air.staff;

import java.io.Serializable;
import java.security.Principal;
import java.util.Set;

/** 들어와 있는 직원. 세션에 이대로 남으므로, 맡은 일을 바꾸면 그 직원의 세션을 지워야 바로 걸린다. */
public record Staff(long id, String loginId, String name, Set<Duty> duties) implements Principal, Serializable {
    /** 세션 표의 principal_name에 적히는 이름. */
    @Override
    public String getName() {
        return loginId;
    }

    public boolean on(Duty duty) {
        return duties.contains(duty);
    }
}
