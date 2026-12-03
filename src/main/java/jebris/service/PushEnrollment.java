package jebris.service;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.Base64;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** 브라우저 구독의 검증·관리만 담당한다. 전송기는 연결하지 않는다. */
public final class PushEnrollment {
    private static final Pattern DEVICE = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private static final Pattern BASE64_URL = Pattern.compile("[A-Za-z0-9_-]+");

    public interface Store {
        boolean save(long memberId, String deviceId, Subscription subscription) throws SQLException;
        void remove(long memberId, String deviceId, boolean recordUnknownDevice) throws SQLException;
    }

    public record Subscription(String endpoint, String endpointHash, String publicKey, String auth) {
    }

    private final Store store;

    public PushEnrollment(Store store) {
        this.store = store;
    }

    public boolean register(long memberId, String deviceId, String endpoint, String publicKey, String auth)
            throws SQLException {
        requireDevice(deviceId);
        if (endpoint.length() > 2048 || !endpoint.chars().allMatch(c -> c >= 33 && c <= 126)) {
            throw new IllegalArgumentException("invalid push endpoint");
        }
        URI uri = URI.create(endpoint);
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null
                || uri.getRawFragment() != null || (uri.getPort() != -1 && uri.getPort() != 443)
                || !validPublicKey(publicKey) || !validKey(auth, 16, false)) {
            throw new IllegalArgumentException("invalid push subscription");
        }
        return store.save(memberId, deviceId, new Subscription(endpoint, hash(endpoint), publicKey, auth));
    }

    public void revoke(long memberId, String deviceId, boolean recordUnknownDevice) throws SQLException {
        requireDevice(deviceId);
        store.remove(memberId, deviceId, recordUnknownDevice);
    }

    public static boolean validPublicKey(String key) {
        return validKey(key, 65, true);
    }

    private static boolean validKey(String key, int length, boolean uncompressedPoint) {
        if (key == null || key.length() != (length * 8 + 5) / 6 || !BASE64_URL.matcher(key).matches()) {
            return false;
        }
        byte[] decoded = Base64.getUrlDecoder().decode(key);
        return decoded.length == length && (!uncompressedPoint || decoded[0] == 4)
                && Base64.getUrlEncoder().withoutPadding().encodeToString(decoded).equals(key);
    }

    private static void requireDevice(String id) {
        if (id == null || !DEVICE.matcher(id).matches()) {
            throw new IllegalArgumentException("invalid push device");
        }
    }

    private static String hash(String endpoint) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(endpoint.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
