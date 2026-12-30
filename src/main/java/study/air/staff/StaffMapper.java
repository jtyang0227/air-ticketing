package study.air.staff;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
interface StaffMapper {
    /** duties는 쉼표로 이은 이름이다. */
    record Row(long id, String loginId, String name, String password, String duties) {
    }

    Row find(String loginId);

    /** 비밀번호를 견주기 전에 한 번 찍은 것으로 센다. 이미 most번 찍어 막혀 있으면 0을 돌려준다. */
    int tried(@Param("id") long id, @Param("most") int most, @Param("now") LocalDateTime now, @Param("until") LocalDateTime until);

    void entered(long id);

    int count();

    void add(@Param("loginId") String loginId, @Param("name") String name, @Param("password") String password);

    void give(@Param("loginId") String loginId, @Param("duty") Duty duty);

    /** since가 있으면, 같은 직원이 그 뒤로 같은 것을 본 기록이 있을 때는 다시 적지 않는다. */
    void log(@Param("staffId") long staffId, @Param("row") PrivacyLog.Row row, @Param("since") LocalDateTime since);

    List<PrivacyLog.Row> seen(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to, @Param("most") int most);

    List<PrivacyLog.Viewer> viewers(@Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
