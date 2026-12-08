package com.isaacggr.goldforge.service;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.auth0.jwt.exceptions.JWTCreationException;
import com.auth0.jwt.exceptions.JWTVerificationException;
import com.auth0.jwt.interfaces.Claim;
import com.auth0.jwt.interfaces.DecodedJWT;
import com.isaacggr.goldforge.domain.entity.User;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Date;

@Service
public class TokenService {

    public static final String CLAIM_TOKEN_VERSION = "tv";
    private static final int MIN_SECRET_BYTES = 32;

    public record TokenClaims(String subject, Integer tokenVersion) {}

    private final String secret;
    private final long expirationMillis;

    public TokenService(
            @Value("${jwt.secret}") String secret,
            @Value("${jwt.expiration:86400000}") long expirationMillis
    ) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "JWT_SECRET deve conter no mínimo 32 bytes (256 bits) para assinatura HMAC-SHA256 segura."
            );
        }
        this.secret = secret;
        this.expirationMillis = expirationMillis;
    }

    public long getExpirationMillis() {
        return expirationMillis;
    }

    public String generateToken(User user) {
        try {
            Algorithm algorithm = Algorithm.HMAC256(secret);
            Date issuedAt = new Date();
            return JWT.create()
                    .withIssuer("finance-app")
                    .withSubject(user.getId().toString())
                    .withClaim(CLAIM_TOKEN_VERSION, user.getTokenVersion())
                    .withIssuedAt(issuedAt)
                    .withExpiresAt(new Date(issuedAt.getTime() + expirationMillis))
                    .sign(algorithm);
        } catch (JWTCreationException exception) {
            throw new RuntimeException("Erro ao gerar token JWT", exception);
        }
    }

    public TokenClaims parseToken(String token) {
        try {
            Algorithm algorithm = Algorithm.HMAC256(secret);
            DecodedJWT decoded = JWT.require(algorithm)
                    .withIssuer("finance-app")
                    .build()
                    .verify(token);
            Claim tvClaim = decoded.getClaim(CLAIM_TOKEN_VERSION);
            Integer tokenVersion = (tvClaim != null && !tvClaim.isNull()) ? tvClaim.asInt() : null;
            return new TokenClaims(decoded.getSubject(), tokenVersion);
        } catch (JWTVerificationException exception) {
            return null;
        }
    }

    public String validateToken(String token) {
        TokenClaims claims = parseToken(token);
        return claims != null ? claims.subject() : null;
    }
}
