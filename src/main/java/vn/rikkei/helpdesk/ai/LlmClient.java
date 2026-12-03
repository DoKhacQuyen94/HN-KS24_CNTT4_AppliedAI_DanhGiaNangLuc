package vn.rikkei.helpdesk.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import vn.rikkei.helpdesk.common.BusinessException;

/**
 * Thành phần gọi API Chat Completions kiểu OpenAI bằng java.net.http.
 * Xử lý timeout, lỗi HTTP, retry khi gặp 429 (Mục 4.3.5b) và không để lộ khoá API.
 */
@Component
public class LlmClient {

    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);
    private static final int MAX_RETRY_AFTER_SECONDS = 3;

    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final int timeoutSeconds;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public LlmClient(
            @Value("${llm.base-url}") String baseUrl,
            @Value("${llm.api-key:}") String apiKey,
            @Value("${llm.model}") String model,
            @Value("${llm.timeout-seconds:20}") int timeoutSeconds,
            ObjectMapper objectMapper) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.replaceAll("/+$", "");
        this.apiKey = apiKey == null ? "" : apiKey;
        this.model = model;
        this.timeoutSeconds = Math.max(1, timeoutSeconds);
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(this.timeoutSeconds))
                .build();
    }

    public String getModel() {
        return model;
    }

    /**
     * Gửi tin nhắn system + user tới endpoint /chat/completions và trả về nội dung choices[0].message.content.
     * Nếu gặp mã 429 (vượt hạn mức), chờ theo header Retry-After (tối đa 3 giây) rồi thử lại đúng 1 lần.
     */
    public String chatCompletion(String systemPrompt, String userPrompt) {
        String requestBody;
        try {
            Map<String, Object> payload = Map.of(
                    "model", model,
                    "temperature", 0.2,
                    "response_format", Map.of("type", "json_object"),
                    "messages", List.of(
                            Map.of("role", "system", "content", systemPrompt),
                            Map.of("role", "user", "content", userPrompt)));
            requestBody = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE,
                    "AI_UNAVAILABLE", "Không thể tạo yêu cầu tới dịch vụ AI");
        }

        HttpRequest request;
        try {
            request = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                    .timeout(Duration.ofSeconds(timeoutSeconds))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
                    .build();
        } catch (IllegalArgumentException e) {
            log.warn("Cấu hình llm.base-url không hợp lệ: {}", e.getMessage());
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE,
                    "AI_UNAVAILABLE", "Dịch vụ AI tạm thời không phản hồi");
        }

        HttpResponse<String> response = sendWith429Retry(request);
        if (response.statusCode() != 200) {
            log.warn("LLM trả mã HTTP {}", response.statusCode());
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE,
                    "AI_UNAVAILABLE", "Dịch vụ AI tạm thời không phản hồi");
        }

        try {
            JsonNode root = objectMapper.readTree(response.body());
            return root.path("choices").path(0).path("message").path("content").asText("");
        } catch (JsonProcessingException e) {
            throw new BusinessException(HttpStatus.BAD_GATEWAY,
                    "AI_BAD_OUTPUT", "AI trả kết quả không hợp lệ");
        }
    }

    private HttpResponse<String> sendWith429Retry(HttpRequest request) {
        HttpResponse<String> response = sendOnce(request);
        if (response.statusCode() == 429) {
            long waitSeconds = parseRetryAfterSeconds(response.headers().firstValue("Retry-After").orElse(null));
            log.warn("LLM trả 429 (vượt hạn mức), chờ {}s trước khi thử lại", waitSeconds);
            try {
                Thread.sleep(waitSeconds * 1000L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE,
                        "AI_UNAVAILABLE", "Dịch vụ AI tạm thời không phản hồi");
            }
            response = sendOnce(request);
        }
        return response;
    }

    private HttpResponse<String> sendOnce(HttpRequest request) {
        try {
            return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE,
                    "AI_UNAVAILABLE", "Dịch vụ AI tạm thời không phản hồi");
        } catch (IOException e) {
            log.warn("Lỗi kết nối hoặc quá thời gian khi gọi LLM: {}", e.getClass().getSimpleName());
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE,
                    "AI_UNAVAILABLE", "Dịch vụ AI tạm thời không phản hồi");
        }
    }

    private long parseRetryAfterSeconds(String headerValue) {
        if (headerValue == null || headerValue.isBlank()) {
            return 1L;
        }
        try {
            long parsed = Long.parseLong(headerValue.trim());
            if (parsed <= 0) {
                return 1L;
            }
            return Math.min(parsed, MAX_RETRY_AFTER_SECONDS);
        } catch (NumberFormatException e) {
            return 1L;
        }
    }
}
