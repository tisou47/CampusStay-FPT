package vn.fpt.campusstay.controller.request;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import vn.fpt.campusstay.service.request.NextTermRequestsService;

/**
 * Every open next-Term request of a requests window (room changes and swaps) in one list, decided in bulk (spec
 * §6.10, §6.11). Extensions and the end of stay were removed (spec 2026-12-05 R2, R3). Room Class change
 * requests were removed (user decision 19/11/2026): a Room's class per Term is set by Managers only.
 */
@RestController
class NextTermRequestController {

    record BulkRequest(@Size(max = 200, message = "Decide at most 200 requests at once.")
            List<NextTermRequestsService.Target> items, @Size(max = 20) String decision,
            @Size(max = 500, message = "Keep the reason under 500 characters.") String reason) {
    }

    private final NextTermRequestsService requests;

    NextTermRequestController(NextTermRequestsService requests) {
        this.requests = requests;
    }

    @GetMapping("/next-term-requests")
    NextTermRequestsService.OpenPage open(@RequestParam(required = false) Long termId,
            @RequestParam(required = false) String block, @RequestParam(required = false) String kind) {
        return requests.open(termId, block, kind);
    }

    @PostMapping("/next-term-requests/decision")
    NextTermRequestsService.BulkResult decide(@Valid @RequestBody BulkRequest body) {
        return requests.decide(body.items(), body.decision(), body.reason());
    }
}
