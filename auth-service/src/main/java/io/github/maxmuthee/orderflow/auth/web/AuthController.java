package io.github.maxmuthee.orderflow.auth.web;

import io.github.maxmuthee.orderflow.auth.user.AuthService;
import io.github.maxmuthee.orderflow.auth.web.Dtos.LoginRequest;
import io.github.maxmuthee.orderflow.auth.web.Dtos.RefreshRequest;
import io.github.maxmuthee.orderflow.auth.web.Dtos.RegisterRequest;
import io.github.maxmuthee.orderflow.auth.web.Dtos.TokenResponse;
import io.github.maxmuthee.orderflow.auth.web.Dtos.UserView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "auth")
class AuthController {

    private final AuthService auth;

    AuthController(AuthService auth) {
        this.auth = auth;
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Create a customer account")
    UserView register(@Valid @RequestBody RegisterRequest req) {
        return UserView.of(auth.register(req));
    }

    @PostMapping("/login")
    @Operation(summary = "Exchange email and password for an access token and a refresh token")
    TokenResponse login(@Valid @RequestBody LoginRequest req) {
        return auth.login(req);
    }

    @PostMapping("/refresh")
    @Operation(summary = "Rotate a refresh token: the old one stops working, a new pair is returned")
    TokenResponse refresh(@Valid @RequestBody RefreshRequest req) {
        return auth.refresh(req.refreshToken());
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Revoke the refresh token and every token rotated from the same login")
    void logout(@Valid @RequestBody RefreshRequest req) {
        auth.logout(req.refreshToken());
    }
}
