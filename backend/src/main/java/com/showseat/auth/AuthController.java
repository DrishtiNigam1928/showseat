package com.showseat.auth;

import com.showseat.auth.AuthDtos.AuthResponse;
import com.showseat.auth.AuthDtos.LoginRequest;
import com.showseat.auth.AuthDtos.RegisterRequest;
import com.showseat.auth.AuthDtos.UserDto;
import com.showseat.ratelimit.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "Auth")
public class AuthController {

    private final AuthService service;

    public AuthController(AuthService service) {
        this.service = service;
    }

    @Operation(summary = "Create a USER account and get a JWT")
    @PostMapping("/register")
    @RateLimit(name = "register", capacity = 10, refillPerSecond = 0.1, by = RateLimit.KeyBy.IP)
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.register(request));
    }

    @Operation(summary = "Log in and get a JWT")
    @PostMapping("/login")
    @RateLimit(name = "login", capacity = 10, refillPerSecond = 0.2, by = RateLimit.KeyBy.IP)
    public AuthResponse login(@Valid @RequestBody LoginRequest request) {
        return service.login(request);
    }

    @Operation(summary = "Log out: revoke the token used for this call")
    @SecurityRequirement(name = "bearerAuth")
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal AuthUser user) {
        service.logout(user);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Who am I?")
    @SecurityRequirement(name = "bearerAuth")
    @GetMapping("/me")
    public UserDto me(@AuthenticationPrincipal AuthUser user) {
        return service.me(user.id());
    }
}
