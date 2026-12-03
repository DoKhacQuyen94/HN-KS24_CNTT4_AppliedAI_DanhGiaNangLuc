package vn.rikkei.helpdesk.ticket;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.helpdesk.common.BadRequestException;
import vn.rikkei.helpdesk.common.BusinessException;
import vn.rikkei.helpdesk.common.PageResponse;
import vn.rikkei.helpdesk.common.ResourceNotFoundException;

@Service
@Transactional
public class TicketService {

    /** Các bước chuyển trạng thái được phép (B2: OPEN chỉ được chuyển sang IN_PROGRESS, không đóng thẳng sang CLOSED). */
    static final Map<String, List<String>> CHUYEN = Map.of(
            "OPEN", List.of("IN_PROGRESS"),
            "IN_PROGRESS", List.of("RESOLVED"),
            "RESOLVED", List.of("CLOSED", "IN_PROGRESS"),
            "CLOSED", List.of());

    /** Số giờ SLA tối đa được phép mở theo từng mức ưu tiên (Mục 4.2.2). */
    static final Map<String, Long> SLA_HOURS = Map.of(
            "URGENT", 4L,
            "HIGH", 24L,
            "MEDIUM", 72L,
            "LOW", 168L);

    private static final List<String> ALL_STATUSES = List.of("OPEN", "IN_PROGRESS", "RESOLVED", "CLOSED");
    private static final List<String> ALL_PRIORITIES = List.of("LOW", "MEDIUM", "HIGH", "URGENT");

    private final TicketRepository ticketRepository;

    public TicketService(TicketRepository ticketRepository) {
        this.ticketRepository = ticketRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<TicketResponse> search(String status, String priority, int page, int size) {
        if (page < 0 || size < 1 || size > 50) {
            throw new BadRequestException("page phải >= 0, size từ 1 đến 50");
        }
        // B1: Sắp xếp mới nhất lên đầu (createdAt giảm dần, nếu bằng nhau thì id giảm dần)
        PageRequest p = PageRequest.of(page, size, Sort.by("createdAt").descending().and(Sort.by("id").descending()));
        return PageResponse.from(ticketRepository.search(status, priority, p).map(TicketResponse::from));
    }

    @Transactional(readOnly = true)
    public TicketResponse getById(Long id) {
        return TicketResponse.from(tim(id));
    }

    public TicketResponse create(CreateTicketRequest req) {
        Ticket t = new Ticket();
        t.setCustomerEmail(req.customerEmail().trim().toLowerCase());
        t.setSubject(req.subject().trim());
        t.setBody(req.body().trim());
        t.setPriority(req.priority() == null ? "MEDIUM" : req.priority());
        t.setStatus("OPEN");
        t.setCreatedAt(LocalDateTime.now().withNano(0));
        return TicketResponse.from(ticketRepository.save(t));
    }

    public TicketResponse changeStatus(Long id, String moi) {
        Ticket t = tim(id);
        if (!CHUYEN.get(t.getStatus()).contains(moi)) {
            throw new BusinessException(HttpStatus.CONFLICT, "INVALID_TRANSITION",
                    "Không chuyển được từ " + t.getStatus() + " sang " + moi);
        }
        t.setStatus(moi);
        // B3: Chỉ ghi resolvedAt khi chuyển sang RESOLVED; khi mở lại (IN_PROGRESS) thì xoá về null
        if (moi.equals("RESOLVED")) {
            t.setResolvedAt(LocalDateTime.now().withNano(0));
        }
        if (moi.equals("IN_PROGRESS")) {
            t.setResolvedAt(null);
        }
        return TicketResponse.from(t);
    }

    /**
     * Phân công nhân viên xử lý ticket (Mục 4.2.1):
     * - Chỉ cho phép khi ticket đang OPEN (chuyển sang IN_PROGRESS) hoặc IN_PROGRESS (giữ nguyên trạng thái).
     * - Nếu đã RESOLVED hoặc CLOSED thì ném 409 INVALID_STATE.
     */
    public TicketResponse assign(Long id, String assigneeEmail) {
        Ticket t = tim(id);
        if ("RESOLVED".equals(t.getStatus()) || "CLOSED".equals(t.getStatus())) {
            throw new BusinessException(HttpStatus.CONFLICT, "INVALID_STATE",
                    "Không thể phân công yêu cầu ở trạng thái " + t.getStatus());
        }
        if ("OPEN".equals(t.getStatus())) {
            t.setStatus("IN_PROGRESS");
        }
        t.setAssignee(assigneeEmail.trim().toLowerCase());
        return TicketResponse.from(t);
    }

    /**
     * Danh sách ticket trễ SLA (Mục 4.2.2):
     * - Chỉ xét ticket đang OPEN hoặc IN_PROGRESS.
     * - hoursOpen = số giờ làm tròn xuống từ createdAt đến hiện tại; trễ khi hoursOpen > slaHours.
     * - Sắp xếp theo mức trễ (hoursOpen - slaHours) giảm dần, bằng nhau thì id tăng dần.
     */
    @Transactional(readOnly = true)
    public List<SlaBreachResponse> getSlaBreaches() {
        LocalDateTime now = LocalDateTime.now();
        return ticketRepository.findByStatusIn(List.of("OPEN", "IN_PROGRESS")).stream()
                .map(t -> {
                    long sla = SLA_HOURS.getOrDefault(t.getPriority(), 72L);
                    long hoursOpen = Math.max(0L, Duration.between(t.getCreatedAt(), now).toHours());
                    return new SlaBreachResponse(
                            t.getId(), t.getSubject(), t.getPriority(), t.getStatus(),
                            t.getCreatedAt(), hoursOpen, sla);
                })
                .filter(b -> b.hoursOpen() > b.slaHours())
                .sorted(Comparator.comparingLong((SlaBreachResponse b) -> b.hoursOpen() - b.slaHours())
                        .reversed()
                        .thenComparingLong(SlaBreachResponse::id))
                .toList();
    }

    /**
     * Thống kê tổng số ticket theo trạng thái và mức ưu tiên (Mục 4.2.3).
     * Luôn khởi tạo đủ 4 khoá ở mỗi nhóm kể cả khi số lượng bằng 0.
     */
    @Transactional(readOnly = true)
    public TicketStatsResponse getStats() {
        List<Ticket> all = ticketRepository.findAll();
        Map<String, Long> byStatus = new LinkedHashMap<>();
        ALL_STATUSES.forEach(s -> byStatus.put(s, 0L));
        Map<String, Long> byPriority = new LinkedHashMap<>();
        ALL_PRIORITIES.forEach(p -> byPriority.put(p, 0L));

        for (Ticket t : all) {
            if (t.getStatus() != null && byStatus.containsKey(t.getStatus())) {
                byStatus.compute(t.getStatus(), (k, v) -> v + 1);
            }
            if (t.getPriority() != null && byPriority.containsKey(t.getPriority())) {
                byPriority.compute(t.getPriority(), (k, v) -> v + 1);
            }
        }
        return new TicketStatsResponse(all.size(), byStatus, byPriority);
    }

    Ticket tim(Long id) {
        return ticketRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy yêu cầu hỗ trợ id=" + id));
    }
}
