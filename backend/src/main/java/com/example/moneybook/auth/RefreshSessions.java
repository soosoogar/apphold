package com.example.moneybook.auth;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;

@Service
public class RefreshSessions {
    private final RefreshSessionRepository sessions;
    private final SecureRandom random = new SecureRandom();

    public RefreshSessions(RefreshSessionRepository sessions) {
        this.sessions = sessions;
    }

    @Transactional
    public String create(long memberId) {
        var now = OffsetDateTime.now(ZoneOffset.UTC);
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(secret);
        sessions.deleteExpired(now);
        sessions.save(new RefreshSession(hash(token), memberId, now.plusDays(30)));
        return token;
    }

    public long member(String token) {
        return sessions.findByTokenHashAndExpiresAtAfter(hash(token), OffsetDateTime.now(ZoneOffset.UTC))
                .map(session -> session.memberId).orElseThrow(() ->
                        new ResponseStatusException(HttpStatus.UNAUTHORIZED, "다시 로그인하세요."));
    }

    public void revoke(String token) {
        sessions.deleteById(hash(token));
    }

    private static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
