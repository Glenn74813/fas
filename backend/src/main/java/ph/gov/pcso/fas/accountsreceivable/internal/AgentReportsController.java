package ph.gov.pcso.fas.accountsreceivable.internal;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Reports on the agents' master file by area, region and branch (TOR 19.6). */
@RestController
@RequestMapping("/api/v1/ar/agent-reports")
class AgentReportsController {

    private final AgentMasterfileReport reports;

    AgentReportsController(AgentMasterfileReport reports) {
        this.reports = reports;
    }

    @GetMapping("/summary")
    public AgentMasterfileReport.Summary summary(@RequestParam(required = false) String level, @RequestParam(required = false) String area,
            @RequestParam(required = false) String region, @RequestParam(required = false) String branch) {
        return reports.summary(level, area, region, branch);
    }

    record Download(String area, String region, String branch, String q) {
    }

    @PostMapping("/masterfile/download")
    public ResponseEntity<byte[]> download(@RequestBody(required = false) Download b) {
        var d = b == null ? new Download(null, null, null, null) : b;
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"agent-masterfile.csv\"")
                .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).body(reports.csv(d.area(), d.region(), d.branch(), d.q()));
    }
}
