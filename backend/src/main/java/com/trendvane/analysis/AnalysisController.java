package com.trendvane.analysis;

import com.trendvane.shared.Paged;
import com.trendvane.shared.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/analyses")
class AnalysisController {

    record CreateRequest(@NotBlank String symbol, @NotBlank String timeframe) {
    }

    record AskRequest(@NotBlank @Size(max = 500) String question) {
    }

    private final AnalysisService analyses;
    private final AnalysisChatService chat;

    AnalysisController(AnalysisService analyses, AnalysisChatService chat) {
        this.analyses = analyses;
        this.chat = chat;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    AnalysisService.AnalysisDto create(@Valid @RequestBody CreateRequest req) {
        return analyses.create(CurrentUser.id(), req.symbol(), req.timeframe());
    }

    @GetMapping
    Paged<AnalysisService.AnalysisDto> list(@RequestParam(required = false) String symbol,
                                            @RequestParam(defaultValue = "0") int page) {
        return analyses.list(CurrentUser.id(), symbol, page);
    }

    @GetMapping("/{id}")
    AnalysisService.AnalysisDto get(@PathVariable UUID id) {
        return analyses.get(CurrentUser.id(), id);
    }

    @GetMapping("/{id}/messages")
    AnalysisChatService.ChatThread messages(@PathVariable UUID id) {
        return chat.thread(CurrentUser.id(), id);
    }

    @PostMapping("/{id}/messages")
    AnalysisChatService.ChatThread ask(@PathVariable UUID id, @Valid @RequestBody AskRequest req) {
        return chat.ask(CurrentUser.id(), id, req.question());
    }
}
