package io.github.maxmuthee.orderflow.common.security;

import java.util.UUID;

import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;

/** Maps the "roles" claim (["CUSTOMER"], ["ADMIN"]) to ROLE_CUSTOMER / ROLE_ADMIN authorities. */
public final class JwtRoles {

    private JwtRoles() {
    }

    public static JwtAuthenticationConverter converter() {
        JwtGrantedAuthoritiesConverter roles = new JwtGrantedAuthoritiesConverter();
        roles.setAuthoritiesClaimName("roles");
        roles.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(roles);
        return converter;
    }

    public static UUID userId(Authentication auth) {
        return UUID.fromString(auth.getName());
    }

    public static String email(Authentication auth) {
        return auth.getPrincipal() instanceof Jwt jwt ? jwt.getClaimAsString("email") : null;
    }

    public static boolean isAdmin(Authentication auth) {
        return auth.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }
}
