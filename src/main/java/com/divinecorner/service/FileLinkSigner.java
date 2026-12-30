package com.divinecorner.service;

import com.divinecorner.exception.NotFoundException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * Temporary links to private files. The browser downloads them natively (no login header possible there),
 * which keeps big files out of the page's memory and lets a broken download resume.
 */
@Component
public class FileLinkSigner {

    /** VIEW opens in the browser, DOWNLOAD saves one file, ZIP saves every file of a request. */
    public enum Kind { VIEW, DOWNLOAD, ZIP }

    public record Link(Kind kind, UUID id) {
    }

    private static final Duration VALID_FOR = Duration.ofHours(6);
    private final SecretKeySpec key;

    public FileLinkSigner(@Value("${jwt.secret.access}") String secret) {
        this.key = new SecretKeySpec(("file-links:" + secret).getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    public String sign(Kind kind, UUID id) {
        return sign(kind, id, Instant.now().plus(VALID_FOR));
    }

    String sign(Kind kind, UUID id, Instant expires) {
        String body = kind + "." + id + "." + expires.getEpochSecond();
        return body + "." + mac(body);
    }

    public Link verify(String token) {
        int cut = token.lastIndexOf('.');
        if (cut > 0) {
            String body = token.substring(0, cut);
            boolean genuine = MessageDigest.isEqual(mac(body).getBytes(StandardCharsets.UTF_8),
                    token.substring(cut + 1).getBytes(StandardCharsets.UTF_8));
            if (genuine) {
                String[] p = body.split("\\.");
                if (Instant.now().getEpochSecond() <= Long.parseLong(p[2])) {
                    return new Link(Kind.valueOf(p[0]), UUID.fromString(p[1]));
                }
            }
        }
        throw new NotFoundException("This link has expired. Please open the file again from the website.");
    }

    private String mac(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
