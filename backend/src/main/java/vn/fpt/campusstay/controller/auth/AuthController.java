package vn.fpt.campusstay.controller.auth;

import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import vn.fpt.campusstay.security.AuthenticatedUser;
import vn.fpt.campusstay.config.AuthProperties;
import vn.fpt.campusstay.security.CurrentUser;
import vn.fpt.campusstay.security.SessionCookies;
import vn.fpt.campusstay.service.auth.AccountService;
import vn.fpt.campusstay.service.auth.PasswordService;
import vn.fpt.campusstay.service.auth.SessionService;
import vn.fpt.campusstay.service.auth.SignInService;
import vn.fpt.campusstay.service.auth.UserView;
import vn.fpt.campusstay.service.auth.UserViewMapper;
import vn.fpt.campusstay.exception.ApiException;

/** Session endpoints of the API contract plus the Google and password additions (see API contract changes). */
@RestController
@RequestMapping("/auth")
class AuthController {

    // "remember" is optional (missing = false). It is a Boolean because Jackson 3 rejects a missing primitive.
    record SignInRequest(
            @NotBlank(message = "Enter your email.") @Email(message = "Enter a valid email.") @Size(max = 254) String email,
            @NotBlank(message = "Enter your password.") @Size(max = 128) String password,
            Boolean remember) {
    }

    /**
     * Exactly one of {@code code} (web) and {@code credential} (Android ID token), ADR-14. {@code redirectUri}: the
     * sign-in page, only when the web used Google's redirect flow because the popup was blocked (A-22).
     */
    record GoogleSignInRequest(@Size(max = 4096) String code, @Size(max = 4096) String credential,
            @Size(max = 500) String redirectUri, Boolean remember) {
    }

    /** @param session names the sign-in for {@code X-Session-Cookie} (web); apps send the token */
    record SignInResponse(String token, String session, UserView user) {
    }

    record ForgotPasswordRequest(@NotBlank(message = "Enter your email.") @Email(message = "Enter a valid email.") @Size(max = 254) String email) {
    }

    /** The token of a reset or invitation link, sent in the body so it never lands in a URL log. */
    record LinkRequest(@NotBlank @Size(max = 100) String token) {
    }

    record ResetPasswordRequest(@NotBlank @Size(max = 100) String token,
            @NotBlank(message = "Enter a new password.") @Size(max = 128) String newPassword) {
    }

    record SetPasswordRequest(@NotBlank(message = "Enter a new password.") @Size(max = 128) String newPassword) {
    }

    record ChangePasswordRequest(@NotBlank(message = "Enter your current password.") @Size(max = 128) String currentPassword,
            @NotBlank(message = "Enter a new password.") @Size(max = 128) String newPassword) {
    }

    /** {@code vi} or {@code en} (ADR-25). */
    record LocaleRequest(@NotBlank(message = "Choose vi or en.") @Size(max = 10) String locale) {
    }

    private final SignInService signIn;
    private final SessionService sessions;
    private final PasswordService passwords;
    private final AccountService accounts;
    private final CurrentUser currentUser;
    private final UserViewMapper views;
    private final AuthProperties auth;

    AuthController(SignInService signIn, SessionService sessions, PasswordService passwords, AccountService accounts,
            CurrentUser currentUser, UserViewMapper views, AuthProperties auth) {
        this.auth = auth;
        this.signIn = signIn;
        this.sessions = sessions;
        this.passwords = passwords;
        this.accounts = accounts;
        this.currentUser = currentUser;
        this.views = views;
    }

    @PostMapping("/sign-in")
    SignInResponse signIn(@Valid @RequestBody SignInRequest body, HttpServletRequest request, HttpServletResponse response) {
        boolean remember = Boolean.TRUE.equals(body.remember());
        return signedIn(signIn.signInWithPassword(body.email(), body.password(), remember), remember, request, response);
    }

    @PostMapping("/google")
    SignInResponse google(@Valid @RequestBody GoogleSignInRequest body, HttpServletRequest request,
            HttpServletResponse response) {
        boolean hasCode = StringUtils.hasText(body.code());
        if (hasCode == StringUtils.hasText(body.credential())) {
            throw ApiException.badRequest("VALIDATION_FAILED", "Google sign-in could not start. Try again.",
                    Map.of("fields", Map.of("code", "Send either the Google authorization code or the ID token.")));
        }
        boolean remember = Boolean.TRUE.equals(body.remember());
        var result = hasCode ? signIn.signInWithGoogleCode(body.code(), body.redirectUri(), remember)
                : signIn.signInWithGoogle(body.credential(), remember);
        return signedIn(result, remember, request, response);
    }

    private SignInResponse signedIn(SignInService.SignInResult result, boolean remember, HttpServletRequest request,
            HttpServletResponse response) {
        if (request.getHeader(SessionCookies.HEADER) != null) {
            SessionCookies.surplus(request).forEach(c -> response.addHeader(HttpHeaders.SET_COOKIE, c.toString()));
            response.addHeader(HttpHeaders.SET_COOKIE,
                    SessionCookies.of(result.token(), remember ? auth.rememberTtl() : null).toString());
        }
        return new SignInResponse(result.token(), SessionCookies.id(result.token()), views.of(result.user()));
    }

    @PostMapping("/sign-out")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signOut(HttpServletRequest request, HttpServletResponse response) {
        sessions.revoke(currentUser.get().sessionId());
        ResponseCookie cleared = SessionCookies.cleared(request);
        if (cleared != null) {
            response.addHeader(HttpHeaders.SET_COOKIE, cleared.toString());
        }
    }

    @GetMapping("/me")
    UserView me() {
        AuthenticatedUser user = currentUser.get();
        return views.of(user);
    }

    /** The account's language for notifications, push and emails (ADR-25, contract change B-04). */
    @PutMapping("/me/locale")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void locale(@Valid @RequestBody LocaleRequest body) {
        accounts.setLocale(body.locale());
    }

    @PostMapping("/password/forgot")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void forgot(@Valid @RequestBody ForgotPasswordRequest body) {
        passwords.requestReset(body.email());
    }

    /** Whether a reset or invitation link still works, before the form is shown (QA B30): 204, or 400 LINK_INVALID. */
    @PostMapping("/password/check-link")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void checkLink(@Valid @RequestBody LinkRequest body) {
        passwords.checkLink(body.token());
    }

    @PostMapping("/password/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reset(@Valid @RequestBody ResetPasswordRequest body) {
        passwords.resetWithToken(body.token(), body.newPassword());
    }

    /** The first password of an account created by Google sign-up (ADR-26, contract change A-17). */
    @PostMapping("/password/set")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void setFirst(@Valid @RequestBody SetPasswordRequest body) {
        passwords.setFirst(currentUser.get(), body.newPassword());
    }

    @PostMapping("/password/change")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void change(@Valid @RequestBody ChangePasswordRequest body) {
        passwords.change(currentUser.get(), body.currentPassword(), body.newPassword());
    }
}
