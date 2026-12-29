package study.air.agent;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface MemoryMapper {
    record Row(String id, String kind, String title, String body, String source) {
    }

    record Near(String id, double closeness) {
    }

    record Gap(long id, String question, int asked, LocalDateTime askedAt) {
    }

    /** 글이 그대로면 아무것도 바꾸지 않고, 달라졌으면 embedding을 비워 다시 만들게 한다. */
    void save(@Param("id") String id, @Param("kind") String kind, @Param("title") String title, @Param("body") String body,
              @Param("source") String source, @Param("now") LocalDateTime now);

    void removeOldSpecs(@Param("ids") List<String> ids);

    List<Row> all();

    List<Row> withoutEmbedding();

    void setEmbedding(@Param("id") String id, @Param("vector") String vector);

    /** 뜻이 가까운 순서. closeness는 1이 가장 가깝다. */
    List<Near> near(@Param("vector") String vector, @Param("count") int count);

    int nextLearned();

    void addGap(@Param("question") String question, @Param("now") LocalDateTime now);

    List<Gap> gaps();

    int closeGap(@Param("id") long id, @Param("status") String status);
}
