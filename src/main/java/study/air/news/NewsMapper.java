package study.air.news;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import study.air.common.NewId;

@Mapper
interface NewsMapper {
    /** 위에 붙인 것부터, 그다음은 새것부터. */
    List<News.Shown> shown(@Param("now") LocalDateTime now, @Param("most") int most);

    List<News> all(int most);

    int count();

    /** 고치거나 내리려고 읽는다. 다른 직원이 고치는 중이면 끝날 때까지 기다린다. */
    News lock(long id);

    void insert(@Param("key") NewId key, @Param("news") News.Draft news);

    void update(@Param("id") long id, @Param("news") News.Draft news);

    void end(@Param("id") long id, @Param("at") LocalDateTime at);

    void delete(long id);
}
