package study.air.agent;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import study.air.pnr.BookingRequest;
import study.air.pnr.Pnr;

@RestController
@RequestMapping("/api/agent")
class AgentController {
    record Question(@NotBlank @Size(max = 500) String text) {
    }

    record Owner(@NotBlank String locator, @NotBlank String lastName) {
    }

    record Party(@NotEmpty @Size(max = 18) List<BookingRequest.@NotNull @Valid Passenger> passengers,
                 @NotNull @Pattern(regexp = "[0-9+\\-]{8,20}") String contactPhone) {
    }

    record Confirm(@NotBlank String token, @Pattern(regexp = "[A-Za-z0-9-]{8,64}") String cardToken) {
    }

    record Answer(@NotBlank @Size(max = 200) String title, @NotBlank @Size(max = 1000) String body) {
    }

    record Learning(List<MemoryMapper.Row> notes, List<MemoryMapper.Gap> gaps) {
    }

    private final AirAgent agent;
    private final Memory memory;

    AgentController(AirAgent agent, Memory memory) {
        this.agent = agent;
        this.memory = memory;
    }

    @PostMapping("/conversations")
    Map<String, String> start() {
        return Map.of("id", agent.start());
    }

    @PostMapping("/conversations/{id}/messages")
    AirAgent.Reply ask(@PathVariable String id, @Valid @RequestBody Question question) {
        return agent.ask(id, question.text());
    }

    @PostMapping("/conversations/{id}/bookings")
    Pnr open(@PathVariable String id, @Valid @RequestBody Owner owner) {
        return agent.open(id, owner.locator(), owner.lastName());
    }

    @PutMapping("/conversations/{id}/travellers")
    void travellers(@PathVariable String id, @Valid @RequestBody Party party) {
        agent.setTravellers(id, new Conversations.Travellers(party.passengers(), party.contactPhone()));
    }

    /** 손님이 확인 단추를 눌렀다. 돈이 움직이는 일은 모두 여기를 지난다. */
    @PostMapping("/conversations/{id}/confirm")
    Pnr confirm(@PathVariable String id, @Valid @RequestBody Confirm request) {
        return agent.confirm(id, request.token(), request.cardToken());
    }

    @GetMapping("/memory")
    Learning memory() {
        return new Learning(memory.all(), memory.gaps());
    }

    /** 직원이 답을 적어 승인하면 그때부터 에이전트의 기억이 된다. */
    @PostMapping("/memory/gaps/{gap}/answer")
    Memory.Found learn(@PathVariable long gap, @Valid @RequestBody Answer answer) {
        return memory.learn(gap, answer.title(), answer.body());
    }

    @PostMapping("/memory/gaps/{gap}/reject")
    void reject(@PathVariable long gap) {
        memory.reject(gap);
    }
}
