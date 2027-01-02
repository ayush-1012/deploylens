package com.deploylens.account;

import com.deploylens.core.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AuthController {

    // BCrypt only reads the first 72 bytes, so longer passwords are refused.
    record SignUp(@NotBlank @Email @Size(max = 254) String email,
                  @NotBlank @Size(min = 10, max = 72) String password,
                  @NotBlank @Size(max = 100) String organisation) {}

    record Login(@NotBlank @Size(max = 254) String email, @NotBlank @Size(max = 72) String password) {}

    private final AccountService accounts;
    private final boolean signupEnabled;
    private final Recovery recovery;
    private final LoginThrottle throttle;
    private final SecurityContextRepository contexts;

    AuthController(AccountService accounts, LoginThrottle throttle, SecurityContextRepository contexts,
                   @Value("${app.signup.enabled}") boolean signupEnabled, Recovery recovery) {
        this.recovery = recovery;
        this.signupEnabled = signupEnabled;
        this.accounts = accounts;
        this.throttle = throttle;
        this.contexts = contexts;
    }

    @PostMapping("/api/auth/signup")
    @ResponseStatus(HttpStatus.CREATED)
    CurrentUser signUp(@Valid @RequestBody SignUp body, HttpServletRequest request, HttpServletResponse response) {
        if (!signupEnabled) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Sign-up is closed");
        }
        var user = accounts.signUp(body.email(), body.password(), body.organisation());
        recovery.sendVerification(user.userId(), user.email());
        return startSession(user, request, response);
    }

    @PostMapping("/api/auth/login")
    CurrentUser login(@Valid @RequestBody Login body, HttpServletRequest request, HttpServletResponse response) {
        String key = body.email().toLowerCase(Locale.ROOT) + "|" + request.getRemoteAddr();
        throttle.check(key);
        var user = accounts.authenticate(body.email(), body.password()).orElseThrow(() -> {
            throttle.failed(key);
            return new ApiException(HttpStatus.UNAUTHORIZED, "Wrong email or password");
        });
        throttle.succeeded(key);
        return startSession(user, request, response);
    }

    @GetMapping("/api/me")
    CurrentUser me(@AuthenticationPrincipal CurrentUser user) {
        return user;
    }

    CurrentUser startSession(CurrentUser user, HttpServletRequest request, HttpServletResponse response) {
        if (request.getSession(false) != null) {
            request.changeSessionId(); // stops session fixation
        }
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                user, null, List.of(new SimpleGrantedAuthority("ROLE_" + user.role()))));
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
        return user;
    }
}
