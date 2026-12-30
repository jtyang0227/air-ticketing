package study.air.news;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api")
class NewsController {
    /** version은 고칠 때만 쓴다. 고치기 전에 화면에서 본 것이다. */
    record Request(@NotNull News.Kind kind, @NotBlank @Size(max = 60) String title, @NotBlank @Size(max = 1000) String body,
                   @NotNull LocalDateTime startsAt, LocalDateTime endsAt, @NotNull Boolean pinned, Integer version) {
        News.Draft draft() {
            return new News.Draft(kind, title.trim(), body.trim(), startsAt, endsAt, pinned);
        }
    }

    record Written(long id) {
    }

    private final NewsService service;

    NewsController(NewsService service) {
        this.service = service;
    }

    @GetMapping("/news")
    List<News.Shown> shown() {
        return service.shown();
    }

    @GetMapping("/desk/news")
    List<News> all() {
        return service.all();
    }

    @PostMapping("/desk/news")
    @ResponseStatus(HttpStatus.CREATED)
    Written write(@Valid @RequestBody Request request) {
        return new Written(service.write(request.draft()));
    }

    @PutMapping("/desk/news/{id}")
    void change(@PathVariable long id, @Valid @RequestBody Request request) {
        service.change(id, request.version() == null ? 0 : request.version(), request.draft());
    }

    @PostMapping("/desk/news/{id}/close")
    void close(@PathVariable long id) {
        service.close(id);
    }
}
