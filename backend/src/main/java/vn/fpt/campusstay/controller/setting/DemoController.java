package vn.fpt.campusstay.controller.setting;

import java.nio.charset.StandardCharsets;

import jakarta.validation.constraints.Size;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import vn.fpt.campusstay.service.setting.DemoAccountsService;
import vn.fpt.campusstay.service.setting.DemoClockService;
import vn.fpt.campusstay.service.setting.DemoResetService;

/** Admin › System › Reset demo data (demo servers only, {@code DEMO_TOOLS=true}). */
@RestController
class DemoController {

    record ResetRequest(@Size(max = 5) String stage, @Size(max = 20) String confirm) {
    }

    record ClockRequest(@Size(max = 40) String to, @Size(max = 20) String confirm) {
    }

    private final DemoResetService demo;
    private final DemoClockService clock;
    private final DemoAccountsService accounts;

    DemoController(DemoResetService demo, DemoClockService clock, DemoAccountsService accounts) {
        this.demo = demo;
        this.clock = clock;
        this.accounts = accounts;
    }

    /** The scenario accounts with their live records (Admin › Demo data › Route). */
    @GetMapping("/admin/demo/accounts")
    DemoAccountsService.Accounts accounts() {
        return accounts.accounts();
    }

    @GetMapping("/admin/demo")
    DemoResetService.Status status() {
        return demo.status();
    }

    /** A sample file to upload during the demo, made from the stage loaded now. */
    @GetMapping("/admin/demo/files/{kind}")
    ResponseEntity<byte[]> file(@PathVariable String kind) {
        DemoResetService.DemoFile file = demo.file(kind);
        return ResponseEntity.ok()
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.name()).build().toString())
                .body(file.bytes());
    }

    /** The demo clock: real time, demo time and the milestones of the published Terms. */
    @GetMapping("/admin/demo/clock")
    DemoClockService.Status clock() {
        return clock.status();
    }

    /** Moves the demo clock forward to a milestone ({@code <termId>:<column>}), {@code +1h} or {@code +1d}, then runs the jobs in the background (202). */
    @PostMapping("/admin/demo/clock")
    ResponseEntity<DemoClockService.Started> jump(@RequestBody ClockRequest body) {
        return ResponseEntity.accepted().body(clock.jump(body.to(), body.confirm()));
    }

    @PostMapping("/admin/demo/reset")
    ResponseEntity<DemoResetService.Started> reset(@RequestBody ResetRequest body) {
        return ResponseEntity.accepted().body(demo.reset(body.stage(), body.confirm()));
    }
}
