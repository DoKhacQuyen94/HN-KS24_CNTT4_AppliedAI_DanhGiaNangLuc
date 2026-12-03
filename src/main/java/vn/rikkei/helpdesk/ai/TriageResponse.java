package vn.rikkei.helpdesk.ai;

import java.util.List;

/** Kết quả gợi ý phân loại, bài viết liên quan và nháp câu trả lời từ AI (Mục 4.3.1). */
public record TriageResponse(
        String category,
        String priority,
        List<ArticleSuggestion> articles,
        String replyDraft,
        boolean needsReview,
        String model) {

    /** Bài viết hướng dẫn được gợi ý (id và title lấy từ CSDL). */
    public record ArticleSuggestion(Long id, String title) {
    }
}
