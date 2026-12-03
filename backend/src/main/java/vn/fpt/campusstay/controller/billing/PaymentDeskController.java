package vn.fpt.campusstay.controller.billing;

import java.io.IOException;
import java.io.UncheckedIOException;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import vn.fpt.campusstay.service.billing.PaymentDeskService;
import vn.fpt.campusstay.common.file.FileStore;
import vn.fpt.campusstay.dto.PageQuery;

/** Manager › Payments: Invoices in scope and the confirmation of one Invoice with a receipt. Invoices are addressed by code. */
@RestController
class PaymentDeskController {

    private final PaymentDeskService payments;

    PaymentDeskController(PaymentDeskService payments) {
        this.payments = payments;
    }

    @GetMapping("/payments")
    PaymentDeskService.PaymentPage list(@RequestParam(required = false) Long termId,
            @RequestParam(required = false) String block, @RequestParam(required = false) String q,
            @RequestParam(required = false) String type, @RequestParam(required = false) String status,
            @RequestParam(required = false) String method, @RequestParam(required = false) String date,
            @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer pageSize) {
        return payments.list(new PaymentDeskService.Filter(termId, block, q, type, status, method, date),
                PageQuery.of(page, pageSize));
    }

    @PostMapping(path = "/payments/{invoiceId}/confirm", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirm(@PathVariable String invoiceId, @RequestParam(required = false) Long received,
            @RequestParam(required = false) String reference,
            @RequestPart(name = "receipt", required = false) MultipartFile receipt) {
        payments.confirm(invoiceId, command(received, reference, receipt));
    }

    /** A transfer that does not pay the Invoice (too little, twice, or the Invoice is cancelled) goes back in full. */
    @PostMapping(path = "/payments/{invoiceId}/return", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    Returned returnTransfer(@PathVariable String invoiceId, @RequestParam(required = false) Long received,
            @RequestParam(required = false) String reference,
            @RequestPart(name = "receipt", required = false) MultipartFile receipt) {
        return new Returned(payments.returnTransfer(invoiceId, command(received, reference, receipt)));
    }

    record Returned(String refundId) {
    }

    private static PaymentDeskService.ConfirmCommand command(Long received, String reference, MultipartFile receipt) {
        return new PaymentDeskService.ConfirmCommand(received, reference,
                receipt == null ? null : receipt.getOriginalFilename(), bytes(receipt));
    }

    /** The receipt attached on manual confirmation (A-09). */
    @GetMapping("/payments/{invoiceId}/receipt-file")
    ResponseEntity<byte[]> receiptFile(@PathVariable String invoiceId) {
        FileStore.FileContent file = payments.receiptFile(invoiceId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.file().contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.inline().filename(file.file().name()).build().toString())
                .body(file.bytes());
    }

    private static byte[] bytes(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return null;
        }
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
