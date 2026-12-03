package vn.rikkei.helpdesk.ai;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Yêu cầu phân loại và gợi ý trả lời ticket bằng AI (Mục 4.3.1). */
public record TriageRequest(
        @NotBlank(message = "subject là bắt buộc")
        @Size(max = 200, message = "subject tối đa 200 ký tự")
        String subject,

        @NotBlank(message = "body là bắt buộc")
        @Size(max = 4000, message = "body tối đa 4000 ký tự")
        String body) {
}
