package edu.campus.lostfound.matching;

import java.util.UUID;
import org.springframework.stereotype.Service;

/** Owner-scoped reads, without private verification material. */
@Service
public class AssistantReportLookup {
    private final LostReportService reports;
    private final CandidateProjectionService candidates;

    AssistantReportLookup(LostReportService reports, CandidateProjectionService candidates) {
        this.reports = reports;
        this.candidates = candidates;
    }

    public Object reports(UUID actor) {
        return reports.list(actor, null, 12);
    }

    public Object candidates(UUID actor, UUID report) {
        return candidates.forReport(actor, report, "NEW", null, 12);
    }
}
