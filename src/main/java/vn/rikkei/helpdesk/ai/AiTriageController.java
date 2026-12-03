package vn.rikkei.helpdesk.ai;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Controller cho tính năng trợ lý AI phân loại yêu cầu hỗ trợ (Mục 4.3). */
@RestController
@RequestMapping("/api/ai")
public class AiTriageController {

    private final TriageService triageService;

    public AiTriageController(TriageService triageService) {
        this.triageService = triageService;
    }

    @PostMapping("/triage")
    public TriageResponse triage(@Valid @RequestBody TriageRequest request) {
        return triageService.triage(request);
    }
}
