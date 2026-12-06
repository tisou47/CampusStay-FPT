package vn.fpt.campusstay.controller.assignment;

import java.math.BigDecimal;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService;
import vn.fpt.campusstay.service.assignment.CheckOutVerificationService;

/** Staff flag and verify the students' check-out reports (spec 2026-12-06 R5, R6). */
@RestController
class CheckOutVerificationController {

    record FlagRequest(@NotBlank(message = "Write what Staff should check.")
            @Size(max = 500, message = "Keep the note under 500 characters.") String note) {
    }

    record VerificationRequest(@Size(max = 100) List<CheckOutFurnitureService.Answer> items,
            @DecimalMin(value = "0", message = "Enter a reading of 0 or more.")
            @DecimalMax(value = "99999999", message = "Enter a valid reading.") BigDecimal electricity,
            @DecimalMin(value = "0", message = "Enter a reading of 0 or more.")
            @DecimalMax(value = "99999999", message = "Enter a valid reading.") BigDecimal water) {
    }

    record RoomRecordRequest(@NotNull(message = "Record the Room's furniture.") @Size(max = 100)
            List<CheckOutFurnitureService.Answer> items) {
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

    @PostMapping("/check-outs/{allocationId}/verification")
    CheckOutFurnitureService.Charges verify(@PathVariable String allocationId,
            @Valid @RequestBody VerificationRequest body) {
        return verification.verify(allocationId, body.electricity(), body.water(), body.items());
    }

    @GetMapping("/check-outs/turnover")
    CheckOutVerificationService.Turnover turnover(@RequestParam(required = false) String block) {
        return verification.turnover(block);
    }

    @PutMapping("/check-outs/turnover/{room}")
    CheckOutVerificationService.Recorded recordRoom(@PathVariable String room,
            @RequestParam(required = false) String block, @Valid @RequestBody RoomRecordRequest body) {
        return verification.recordRoom(block, room, body.items());
    }
}
