package vn.fpt.campusstay.service.application;

import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import vn.fpt.campusstay.repository.application.ApplicationStore;
import vn.fpt.campusstay.service.billing.Billing;

/**
 * A student the dormitory found no Bed for gets the whole Deposit back, whatever the cancellation rules say (user
 * decision 29/10/2026): the Round-2 waitlist ending, a withdrawal, and a Round-2 publication with no Bed left.
 */
@Component
public class NoBedRefunds {

    private final ApplicationStore applications;
    private final Billing billing;

    NoBedRefunds(ApplicationStore applications, Billing billing) {
        this.applications = applications;
        this.billing = billing;
    }

    /**
     * Cancels the Application if its status is one of {@code from} and refunds the paid Deposit in full, in the
     * caller's transaction. @return the Deposit paid, or -1 when the Application was in none of {@code from}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public long cancel(long applicationId, Set<String> from, String text) {
        if (!applications.transition(applicationId, from, "CANCELLED")) {
            return -1;
        }
        applications.event(applicationId, "CANCELLED", text, "The Application is cancelled; the Deposit is refunded "
                + "after a Manager approves.", null);
        String code = applications.find(applicationId, false).map(ApplicationStore.Application::code).orElse("");
        long paid = depositPaid(applicationId);
        // Linked to the paid Deposit Invoice, so no later path can refund it again (BE-APP-BIL-08).
        billing.invoicesOfApplication(applicationId).stream()
                .filter(i -> i.type().equals("deposit") && i.status().equals("Paid"))
                .forEach(i -> billing.refundInFull(i.id(), "APPLICATION_CANCEL", applicationId,
                        text + " · Application " + code));
        return paid;
    }

    /** The Deposit the student paid for the Application (VND). */
    public long depositPaid(long applicationId) {
        return billing.invoicesOfApplication(applicationId).stream()
                .filter(i -> i.type().equals("deposit") && i.status().equals("Paid"))
                .mapToLong(Billing.InvoiceLine::amount).sum();
    }
}
