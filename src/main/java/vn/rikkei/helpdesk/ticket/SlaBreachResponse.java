package vn.rikkei.helpdesk.ticket;

import java.time.LocalDateTime;

/** Thông tin một ticket bị trễ cam kết thời gian xử lý SLA (Mục 4.2.2). */
public record SlaBreachResponse(
        Long id,
        String subject,
        String priority,
        String status,
        LocalDateTime createdAt,
        long hoursOpen,
        long slaHours) {
}
