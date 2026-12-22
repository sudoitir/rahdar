package io.github.sudoitir.rahdar.feature.alerting.web;

import io.github.sudoitir.rahdar.feature.alerting.AlertAnswers;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AcknowledgeRequest;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.AlertDetailView;
import io.github.sudoitir.rahdar.feature.alerting.web.AlertViews.NoteRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** One alert, by its number, on whichever cluster it is: what a notification links to. */
@RestController
@RequestMapping("/alerts/{seq:\\d+}")
@RequiredArgsConstructor
public class AlertAnswersController {

    private final AlertAnswers answers;

    @GetMapping
    public AlertDetailView detail(@PathVariable long seq) {
        return answers.detail(seq);
    }

    @PostMapping("/acknowledgement")
    public AlertDetailView acknowledge(@PathVariable long seq, @Valid @RequestBody AcknowledgeRequest request) {
        return answers.acknowledge(seq, request.note());
    }

    @DeleteMapping("/acknowledgement")
    public AlertDetailView release(@PathVariable long seq) {
        return answers.release(seq);
    }

    @PostMapping("/notes")
    public AlertDetailView note(@PathVariable long seq, @Valid @RequestBody NoteRequest request) {
        return answers.note(seq, request.text());
    }
}
