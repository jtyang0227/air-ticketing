package study.air.agent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** knowledge 폴더의 노트를 읽는다. 사람이 읽는 글과 에이전트가 읽는 글이 같은 파일이다. */
public final class KnowledgeNotes {
    private KnowledgeNotes() {
    }

    public static List<Note> load() {
        try {
            Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath*:knowledge/*.md");
            List<Note> notes = new ArrayList<>();
            for (Resource file : Arrays.stream(files).sorted(Comparator.comparing(Resource::getFilename)).toList()) {
                notes.addAll(parse(file.getContentAsString(StandardCharsets.UTF_8)));
            }
            return notes;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static List<Note> parse(String markdown) {
        List<Note> notes = new ArrayList<>();
        for (String block : markdown.split("(?m)^## ")) {
            if (block.startsWith("#") || block.isBlank()) {
                continue;
            }
            List<String> lines = block.lines().toList();
            String[] head = lines.getFirst().split(" ", 2);
            String[] source = field(lines, "출처: ").split(" ", 2);
            notes.add(new Note(head[0], head[1],
                    lines.stream().filter(l -> l.startsWith("> ")).map(l -> l.substring(2)).toList(),
                    source[0], source[1], field(lines, "뜻: "), field(lines, "우리 항공사: ")));
        }
        return notes;
    }

    private static String field(List<String> lines, String name) {
        return lines.stream().filter(l -> l.startsWith(name)).map(l -> l.substring(name.length())).findFirst()
                .orElseThrow(() -> new IllegalArgumentException(lines.getFirst() + "에 '" + name.trim() + "' 줄이 없습니다."));
    }
}
