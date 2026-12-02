package jebris.web;

import java.util.HashSet;
import java.util.Set;

public final class CsrfTokensTest {
    public static void main(String[] args) {
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            String t = CsrfTokens.newToken();
            check(t.matches("[A-Za-z0-9_-]{43}"), "token is 32 bytes url-safe base64: " + t);
            check(seen.add(t), "tokens are unique");
        }

        String token = CsrfTokens.newToken();
        check(CsrfTokens.matches(token, new String(token)), "same token matches");
        check(!CsrfTokens.matches(token, token.substring(1)), "shorter token rejected");
        check(!CsrfTokens.matches(token, token + "x"), "longer token rejected");
        char last = token.charAt(token.length() - 1);
        String flipped = token.substring(0, token.length() - 1) + (last == 'A' ? 'B' : 'A');
        check(!CsrfTokens.matches(token, flipped), "one changed char rejected");
        check(!CsrfTokens.matches(token, null), "missing request token rejected");
        check(!CsrfTokens.matches(token, ""), "empty request token rejected");
        check(!CsrfTokens.matches(null, token), "missing session token rejected");
        check(!CsrfTokens.matches(null, null), "both missing rejected");
        check(!CsrfTokens.matches("", ""), "both empty rejected");

        for (String m : new String[] {"POST", "post", "PUT", "DELETE", "PATCH", "PROPFIND", null}) {
            check(CsrfTokens.requiresToken(m), "requires token: " + m);
        }
        for (String m : new String[] {"GET", "get", "HEAD", "OPTIONS", "TRACE"}) {
            check(!CsrfTokens.requiresToken(m), "safe method: " + m);
        }
        System.out.println("CsrfTokensTest passed");
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what);
        }
    }
}
