package ph.gov.pcso.fas.assistant.internal;

import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The AI assistant: whether it is on, and the signed-in user's own conversations with it. */
@RestController
@RequestMapping("/api/v1/assistant")
class AssistantController {

    private final AssistantService assistant;

    AssistantController(AssistantService assistant) {
        this.assistant = assistant;
    }

    record Question(String question) {
    }

    @GetMapping("/status")
    public AssistantService.Status status() {
        return assistant.status();
    }

    @GetMapping("/conversations")
    public List<Conversations.Summary> conversations() {
        return assistant.mine();
    }

    @GetMapping("/conversations/{id}")
    public AssistantService.ConversationView conversation(@PathVariable UUID id) {
        return assistant.conversation(id);
    }

    /** Asks a first question, which starts a new conversation. */
    @PostMapping("/conversations")
    @ResponseStatus(HttpStatus.CREATED)
    public AssistantService.Answer start(@RequestBody Question body) {
        return assistant.ask(null, body.question());
    }

    /** Asks a further question in a conversation. */
    @PostMapping("/conversations/{id}/questions")
    public AssistantService.Answer ask(@PathVariable UUID id, @RequestBody Question body) {
        return assistant.ask(id, body.question());
    }

    /** Removes a conversation from the list; it stays on record. */
    @DeleteMapping("/conversations/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void archive(@PathVariable UUID id) {
        assistant.archive(id);
    }
}
