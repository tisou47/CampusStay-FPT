package vn.fpt.campusstay.controller.assignment;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.List;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;
import vn.fpt.campusstay.service.assignment.CheckOutFurnitureService;
import vn.fpt.campusstay.service.assignment.MyCheckOut;

/**
 * Furniture at check-out: Staff record conditions ({@code /check-outs/{allocationId}/furniture}); the student reads
 * the record, sends a photo of each meter and submits the declaration ({@code /students/me/check-out}). The student
 * does not agree with or dispute the charges: Staff confirm the check-out at the desk.
 */
@RestController
class CheckOutFurnitureController {

    record FurnitureRequest(@Size(max = 100) List<CheckOutFurnitureService.Answer> items,
            @DecimalMin(value = "0", message = "Enter a reading of 0 or more.")
            @DecimalMax(value = "999999999", message = "Enter a valid reading.") BigDecimal electricity,
            @DecimalMin(value = "0", message = "Enter a reading of 0 or more.")
            @DecimalMax(value = "999999999", message = "Enter a valid reading.") BigDecimal water) {
    }

    private final CheckOutFurnitureService furniture;
    private final MyCheckOut myCheckOut;

    CheckOutFurnitureController(CheckOutFurnitureService furniture, MyCheckOut myCheckOut) {
        this.furniture = furniture;
        this.myCheckOut = myCheckOut;
    }

    @GetMapping("/check-outs/{allocationId}/furniture")
    CheckOutFurnitureService.Charges view(@PathVariable String allocationId) {
        return furniture.view(allocationId);
    }

    @PutMapping("/check-outs/{allocationId}/furniture")
    CheckOutFurnitureService.Charges record(@PathVariable String allocationId, @Valid @RequestBody FurnitureRequest body) {
        return furniture.record(allocationId, body.items(), body.electricity(), body.water());
    }

    @GetMapping("/students/me/check-out")
    CheckOutFurnitureService.Charges mine() {
        return myCheckOut.mine();
    }

    /** The photo of one meter: {@code meter} = {@code ELECTRICITY} or {@code WATER}; a new one replaces the old. */
    @PostMapping(path = "/students/me/check-out/meters/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    CheckOutFurnitureService.MeterPhoto addMeterPhoto(@RequestParam(required = false) String meter,
            @RequestPart(name = "photo", required = false) MultipartFile photo) {
        byte[] bytes;
        try {
            bytes = photo == null ? null : photo.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return myCheckOut.addMyMeterPhoto(meter, photo == null ? null : photo.getOriginalFilename(), bytes);
    }

    @PostMapping("/students/me/check-out/submit")
    CheckOutFurnitureService.Charges submitDeclaration(@RequestBody(required = false) SubmitBody body) {
        return myCheckOut.submitMyDeclaration(body == null ? null : body.electricity(),
                body == null ? null : body.water());
    }

    /** The meter readings the student reads from their photos. */
    record SubmitBody(BigDecimal electricity, BigDecimal water) {
    }
}
