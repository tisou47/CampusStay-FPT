package vn.fpt.campusstay.controller.maintenance;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import vn.fpt.campusstay.service.maintenance.MaintenanceLevelService;

/**
 * Admin › Maintenance levels: priority levels, severity levels, priority rules and condition signs
 * ({@code /admin/**} is Admin only); their labels for every screen that shows a Maintenance Request or a checklist;
 * and the read-only guide Staff and Managers work with.
 */
@RestController
class MaintenanceLevelController {

    record PrioritiesRequest(List<MaintenanceLevelService.PriorityValue> items) {
    }

    record SeveritiesRequest(List<MaintenanceLevelService.SeverityValue> items) {
    }

    record SignsRequest(List<MaintenanceLevelService.Sign> items) {
    }

    /** @param openRequestsUpdated open requests whose priority the change set again */
    record Applied(int openRequestsUpdated) {
    }

    private final MaintenanceLevelService levels;

    MaintenanceLevelController(MaintenanceLevelService levels) {
        this.levels = levels;
    }

    @GetMapping("/maintenance-requests/levels")
    MaintenanceLevelService.Labels labels() {
        return levels.labels();
    }

    @GetMapping("/maintenance-requests/level-guide")
    MaintenanceLevelService.Guide guide() {
        return levels.guide();
    }

    @GetMapping("/admin/maintenance-levels")
    MaintenanceLevelService.Page page() {
        return levels.page();
    }

    @PutMapping("/admin/maintenance-levels/priorities")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setPriorities(@RequestBody PrioritiesRequest body) {
        levels.setPriorities(body.items());
    }

    @PutMapping("/admin/maintenance-levels/severities")
    Applied setSeverities(@RequestBody SeveritiesRequest body) {
        return new Applied(levels.setSeverities(body.items()));
    }

    @PutMapping("/admin/maintenance-levels/rules")
    Applied setRules(@RequestBody MaintenanceLevelService.Rules body) {
        return new Applied(levels.setRules(body));
    }

    @PutMapping("/admin/maintenance-levels/signs")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setSigns(@RequestBody SignsRequest body) {
        levels.setSigns(body.items());
    }
}
