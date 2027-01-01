package com.app.identity.api;

import com.app.identity.Role;
import com.app.identity.application.AuthService;
import com.app.identity.application.SessionLifecycleService;
import com.app.identity.application.AuthRateLimiter;
import com.app.identity.application.AuthService.LoginResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    record LoginRequest(@NotBlank String email, @NotBlank String password) {}

    record LoginResponse(String token, Instant expiresAt, UUID userId, UUID tenantId, List<String> roles,
                         String refreshToken, Instant refreshExpiresAt) {}
    record RefreshRequest(@NotBlank String refreshToken) {}
    record LogoutRequest(@NotBlank String refreshToken) {}
    record ForgotPasswordRequest(@NotBlank String email) {}
    record ResetPasswordRequest(@NotBlank String token,@NotBlank @jakarta.validation.constraints.Size(min=10,max=72) String newPassword) {}
    record TokenResponse(String token,Instant expiresAt,String refreshToken,Instant refreshExpiresAt,UUID userId,UUID tenantId,List<String> roles) {}

    private final AuthService auth;
    private final SessionLifecycleService sessions;
    private final AuthRateLimiter rateLimiter;

    private final int loginAttempts;
    private final java.time.Duration loginWindow;

    AuthController(AuthService auth,SessionLifecycleService sessions,AuthRateLimiter rateLimiter,
                   @org.springframework.beans.factory.annotation.Value("${app.auth.login-attempts:20}") int loginAttempts,
                   @org.springframework.beans.factory.annotation.Value("${app.auth.login-window-minutes:5}") long loginWindowMinutes) {
        this.loginAttempts = loginAttempts;
        this.loginWindow = java.time.Duration.ofMinutes(loginWindowMinutes);
        this.auth = auth;this.sessions=sessions;this.rateLimiter=rateLimiter;
    }

    @PostMapping("/login")
    LoginResponse login(@Valid @RequestBody LoginRequest request, jakarta.servlet.http.HttpServletRequest http) {
        String loginKey=http.getRemoteAddr()+":"+request.email().trim().toLowerCase(java.util.Locale.ROOT);
        // The demo signs in from many devices and a person repeats it all day, so the window is wide and a good
        // sign-in clears the count. Only guessing is throttled.
        rateLimiter.check("LOGIN",loginKey,loginAttempts,loginWindow);
        LoginResult r = auth.login(request.email(), request.password());
        rateLimiter.reset("LOGIN",loginKey);
        var issued=sessions.issue(r.user());
        return new LoginResponse(issued.accessToken(),issued.accessExpiresAt(),r.user().id(),r.user().tenantId(),
                r.user().roles().stream().map(Role::name).sorted().toList(),issued.refreshToken(),issued.refreshExpiresAt());
    }

    @PostMapping("/refresh")
    TokenResponse refresh(@Valid @RequestBody RefreshRequest request){
        var s=sessions.rotate(request.refreshToken());
        return new TokenResponse(s.accessToken(),s.accessExpiresAt(),s.refreshToken(),s.refreshExpiresAt(),s.user().id(),s.user().tenantId(),
            s.user().roles().stream().map(Role::name).sorted().toList());
    }
    @PostMapping("/logout")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    void logout(@Valid @RequestBody LogoutRequest request){sessions.revoke(request.refreshToken());}
    @PostMapping("/forgot-password")
    java.util.Map<String,String> forgot(@Valid @RequestBody ForgotPasswordRequest request,jakarta.servlet.http.HttpServletRequest http){
        rateLimiter.check("FORGOT_PASSWORD",http.getRemoteAddr()+":"+request.email().trim().toLowerCase(java.util.Locale.ROOT),5,java.time.Duration.ofMinutes(15));
        sessions.requestPasswordReset(request.email());
        return java.util.Map.of("message","If the account exists, password reset instructions will be sent.");
    }
    @PostMapping("/reset-password")
    java.util.Map<String,String> reset(@Valid @RequestBody ResetPasswordRequest request,jakarta.servlet.http.HttpServletRequest http){
        rateLimiter.check("RESET_PASSWORD",http.getRemoteAddr(),8,java.time.Duration.ofMinutes(15));
        sessions.resetPassword(request.token(),request.newPassword());
        return java.util.Map.of("message","Password has been reset. Please sign in again.");
    }
}
