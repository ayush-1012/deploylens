package com.deploylens.account;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class RecoveryController {

    record Forgot(@NotBlank @Email @Size(max = 254) String email) {}

    record Reset(@NotBlank @Size(max = 100) String token, @NotBlank @Size(min = 10, max = 72) String password) {}

    record Verify(@NotBlank @Size(max = 100) String token) {}

    private final Recovery recovery;
    private final LoginThrottle throttle;

    RecoveryController(Recovery recovery, LoginThrottle throttle) {
        this.recovery = recovery;
        this.throttle = throttle;
    }

    @PostMapping("/api/auth/forgot")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void forgot(@Valid @RequestBody Forgot body, HttpServletRequest request) {
        // Counted per address, so nobody's inbox can be flooded.
        String key = "forgot|" + body.email().toLowerCase(Locale.ROOT);
        throttle.check(key);
        throttle.failed(key);
        recovery.sendReset(body.email());
    }

    @PostMapping("/api/auth/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reset(@Valid @RequestBody Reset body) {
        recovery.reset(body.token(), body.password());
    }

    @PostMapping("/api/auth/verify")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void verify(@Valid @RequestBody Verify body) {
        recovery.verify(body.token());
    }

    @PostMapping("/api/auth/resend")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void resend(@AuthenticationPrincipal CurrentUser user) {
        String key = "resend|" + user.userId();
        throttle.check(key);
        throttle.failed(key);
        recovery.sendVerification(user.userId(), user.email());
    }
}
