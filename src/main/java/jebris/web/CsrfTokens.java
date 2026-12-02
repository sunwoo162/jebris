package jebris.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;

/**
 * 세션별 CSRF 토큰을 만들고 비교한다 (P2-G). Servlet API에 의존하지 않아 테스트에서 바로 쓸 수 있다.
 * 토큰은 폼의 숨은 필드({@link #PARAM}) 또는 fetch 헤더({@link #HEADER})로 받는다.
 */
public final class CsrfTokens {

    /** 세션 속성 이름 */
    public static final String SESSION_ATTR = "jebris.csrfToken";
    /** 폼 숨은 필드 이름 */
    public static final String PARAM = "_csrf";
    /** fetch/XHR 요청 헤더 이름 */
    public static final String HEADER = "X-CSRF-Token";

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int TOKEN_BYTES = 32;

    private CsrfTokens() {
    }

    /** 32바이트 난수를 URL-safe Base64(패딩 없음)로 만든다. */
    public static String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /**
     * 세션에 저장된 토큰과 요청 토큰을 상수 시간으로 비교한다. 둘 중 하나라도 없거나 비어 있으면 false.
     * 길이가 다르면 바로 false지만 토큰 길이는 공개 정보라 문제없다.
     */
    public static boolean matches(String expected, String actual) {
        if (expected == null || actual == null || expected.isEmpty() || actual.isEmpty()) {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                actual.getBytes(StandardCharsets.UTF_8));
    }

    /** 상태를 바꿀 수 있는 메서드인지. GET, HEAD, OPTIONS, TRACE만 안전한 메서드로 본다. */
    public static boolean requiresToken(String method) {
        if (method == null) {
            return true;
        }
        switch (method.toUpperCase(Locale.ROOT)) {
            case "GET":
            case "HEAD":
            case "OPTIONS":
            case "TRACE":
                return false;
            default:
                return true;
        }
    }
}
