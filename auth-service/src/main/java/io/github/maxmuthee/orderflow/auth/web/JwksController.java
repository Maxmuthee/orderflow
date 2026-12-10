package io.github.maxmuthee.orderflow.auth.web;

import java.util.Map;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "keys")
class JwksController {

    private final Map<String, Object> jwks;

    JwksController(RSAKey signingKey) {
        // public half only: toPublicJWK() drops the private exponent
        this.jwks = new JWKSet(signingKey.toPublicJWK()).toJSONObject();
    }

    @GetMapping("/.well-known/jwks.json")
    @Operation(summary = "Public keys for verifying access tokens")
    Map<String, Object> jwks() {
        return jwks;
    }
}
