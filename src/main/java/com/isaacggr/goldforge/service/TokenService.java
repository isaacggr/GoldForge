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

import java.util.Date;

@Service
public class TokenService {

    public static final String CLAIM_TOKEN_VERSION = "tv";

    public record TokenClaims(String subject, Integer tokenVersion) {}

    private final String secret;
    private final long expirationMillis;

    public TokenService(
            @Value("${jwt.secret}") String secret,
            @Value("${jwt.expiration:86400000}") long expirationMillis
    ) {
        this.secret = secret;
        this.expirationMillis = expirationMillis;
    }

    public long getExpirationMillis() {
        return expirationMillis;
    }

    public String generateToken(User user) {
        try {
            Algorithm algorithm = Algorithm.HMAC256(secret);
            return JWT.create()
                    .withIssuer("finance-app")
                    .withSubject(user.getId().toString())
                    .withClaim("email", user.getEmail())
                    .withClaim("name", user.getName())
                    .withClaim(CLAIM_TOKEN_VERSION, user.getTokenVersion())
                    .withExpiresAt(new Date(System.currentTimeMillis() + expirationMillis))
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
