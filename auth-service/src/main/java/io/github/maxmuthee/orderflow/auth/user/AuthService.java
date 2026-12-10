package io.github.maxmuthee.orderflow.auth.user;

import java.time.Instant;
import java.util.UUID;

import io.github.maxmuthee.orderflow.auth.token.RefreshToken;
import io.github.maxmuthee.orderflow.auth.token.RefreshTokenRepository;
import io.github.maxmuthee.orderflow.auth.token.TokenService;
import io.github.maxmuthee.orderflow.auth.web.Dtos.LoginRequest;
import io.github.maxmuthee.orderflow.auth.web.Dtos.RegisterRequest;
import io.github.maxmuthee.orderflow.auth.web.Dtos.TokenResponse;
import io.github.maxmuthee.orderflow.common.web.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final TokenService tokens;
    private final PasswordEncoder encoder;
    /** Compared against when the email is unknown, so both paths take as long as a real bcrypt check. */
    private final String dummyHash;

    AuthService(UserRepository users, RefreshTokenRepository refreshTokens, TokenService tokens,
                PasswordEncoder encoder) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.tokens = tokens;
        this.encoder = encoder;
        this.dummyHash = encoder.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public User register(RegisterRequest req) {
        String email = normalize(req.email());
        if (users.existsByEmail(email)) {
            throw ApiException.conflict("An account with this email already exists");
        }
        try {
            return users.saveAndFlush(new User(email, encoder.encode(req.password()), req.fullName().trim(),
                    Role.CUSTOMER));
        } catch (DataIntegrityViolationException e) {
            // lost a race with a concurrent signup for the same email
            throw ApiException.conflict("An account with this email already exists");
        }
    }

    @Transactional
    public TokenResponse login(LoginRequest req) {
        User user = users.findByEmail(normalize(req.email())).orElse(null);
        String hash = user != null ? user.getPasswordHash() : dummyHash;
        boolean ok = encoder.matches(req.password(), hash);
        if (user == null || !ok) {
            throw ApiException.unauthorized("Invalid email or password");
        }
        return issue(user, UUID.randomUUID());
    }

    /**
     * Rotation with reuse detection: a refresh token works once. If an already-used token
     * comes back, someone copied it, so the whole family is revoked and both the thief and
     * the real user must log in again.
     */
    @Transactional(noRollbackFor = ApiException.class)
    public TokenResponse refresh(String rawToken) {
        RefreshToken current = refreshTokens.findByTokenHash(TokenService.hash(rawToken))
                .orElseThrow(() -> ApiException.unauthorized("Invalid refresh token"));
        if (current.getRevokedAt() != null) {
            int revoked = refreshTokens.revokeFamily(current.getFamilyId(), Instant.now());
            log.warn("refresh token reuse for user {}; revoked {} tokens in family {}",
                    current.getUserId(), revoked, current.getFamilyId());
            throw ApiException.unauthorized("Refresh token was already used; please log in again");
        }
        if (current.getExpiresAt().isBefore(Instant.now())) {
            throw ApiException.unauthorized("Refresh token expired");
        }
        User user = users.findById(current.getUserId())
                .orElseThrow(() -> ApiException.unauthorized("Invalid refresh token"));
        TokenService.Issued next = tokens.refreshToken(user.getId(), current.getFamilyId());
        current.revoke(next.entity().getId());
        return response(user, next.raw());
    }

    @Transactional
    public void logout(String rawToken) {
        refreshTokens.findByTokenHash(TokenService.hash(rawToken))
                .ifPresent(t -> refreshTokens.revokeFamily(t.getFamilyId(), Instant.now()));
    }

    private TokenResponse issue(User user, UUID familyId) {
        return response(user, tokens.refreshToken(user.getId(), familyId).raw());
    }

    private TokenResponse response(User user, String refreshToken) {
        return new TokenResponse(tokens.accessToken(user), refreshToken, "Bearer", tokens.accessTokenTtlSeconds());
    }

    static String normalize(String email) {
        return email.trim().toLowerCase();
    }
}
