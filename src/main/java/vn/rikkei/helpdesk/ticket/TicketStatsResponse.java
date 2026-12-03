package vn.rikkei.helpdesk.ticket;

import java.util.Map;

/** Thống kê số lượng ticket theo trạng thái và mức độ ưu tiên (Mục 4.2.3). */
public record TicketStatsResponse(
        long total,
        Map<String, Long> byStatus,
        Map<String, Long> byPriority) {
}
