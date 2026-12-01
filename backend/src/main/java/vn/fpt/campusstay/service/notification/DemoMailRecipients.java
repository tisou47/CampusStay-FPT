package vn.fpt.campusstay.service.notification;

/**
 * Which fictional accounts get emails on a demo server (implemented by CFG's demo tools). A jump of the demo clock
 * notifies thousands of fictional students; sent to the one demo mailbox they hit Gmail's daily limit within an hour,
 * and then no email went out at all, invitations included.
 */
public interface DemoMailRecipients {

    /** Whether an email to this fictional account is sent: it plays in a demo scenario (always true without the tools). */
    boolean mailable(String email);
}
