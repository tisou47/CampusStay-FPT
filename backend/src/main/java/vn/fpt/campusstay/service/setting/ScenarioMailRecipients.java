package vn.fpt.campusstay.service.setting;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import vn.fpt.campusstay.config.DemoProperties;
import vn.fpt.campusstay.config.RealClock;
import vn.fpt.campusstay.service.notification.DemoMailRecipients;

/**
 * The fictional accounts that get emails on a demo server: those of the demo scenarios (db/demo/scenarios.csv, with
 * the accounts the stage loaded now puts in place of its placeholders), at {@code <account>@fpt.edu.vn}.
 */
@Component
class ScenarioMailRecipients implements DemoMailRecipients {

    // shortcut: read again at most once a minute; an account a new stage adds may miss a minute of emails.
    private static final Duration FRESH = Duration.ofMinutes(1);

    private final DemoResetService reset;
    private final DemoProperties properties;
    private final Clock clock;
    private volatile Set<String> emails = Set.of();
    private volatile Instant readAt = Instant.EPOCH;

    ScenarioMailRecipients(DemoResetService reset, DemoProperties properties, @RealClock Clock clock) {
        this.reset = reset;
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public boolean mailable(String email) {
        if (!properties.tools()) {
            return true;
        }
        Instant now = clock.instant();
        if (readAt.plus(FRESH).isBefore(now)) {
            emails = reset.scenariosWithAccounts().stream()
                    .flatMap(s -> DemoAccountsService.accountsOf(s.account()).stream())
                    .map(account -> account + "@fpt.edu.vn").collect(Collectors.toUnmodifiableSet());
            readAt = now;
        }
        return email != null && emails.contains(email.trim().toLowerCase(Locale.ROOT));
    }
}
