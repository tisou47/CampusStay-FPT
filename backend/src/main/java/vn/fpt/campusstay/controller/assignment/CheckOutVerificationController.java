package vn.fpt.campusstay.controller.assignment;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import vn.fpt.campusstay.service.assignment.CheckOutVerificationService;

/** Staff flag and verify the students' check-out reports (spec 2026-12-06 R5, R6). */
@RestController
class CheckOutVerificationController {

    record FlagRequest(@NotBlank(message = "Write what Staff should check.")
            @Size(max = 500, message = "Keep the note under 500 characters.") String note) {
    }

    private final CheckOutVerificationService verification;

    CheckOutVerificationController(CheckOutVerificationService verification) {
        this.verification = verification;
    }

    @PostMapping("/check-outs/{allocationId}/flag")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void flag(@PathVariable String allocationId, @Valid @RequestBody FlagRequest body) {
        verification.flag(allocationId, body.note());
    }
}
