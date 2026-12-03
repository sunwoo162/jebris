package jebris.service;

import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public final class PushEnrollmentTest {
    private static final String DEVICE = "11111111-1111-4111-8111-111111111111";
    private static final String OTHER_DEVICE = "22222222-2222-4222-8222-222222222222";
    private static final String FIRST = "https://push.example.invalid/sub/first";
    private static final String ROTATED = "https://push.example.invalid/sub/rotated";

    public static void main(String[] args) throws Exception {
        FakeStore store = new FakeStore();
        PushEnrollment enrollment = new PushEnrollment(store);
        byte[] point = new byte[65];
        point[0] = 4;
        String key = encode(point);
        String auth = encode(new byte[16]);
        check(enrollment.register(1, DEVICE, FIRST, key, auth), "first registration");
        check(enrollment.register(1, DEVICE, FIRST, key, auth) && store.rows.size() == 1, "retry is idempotent");
        check(!enrollment.register(2, DEVICE, FIRST, key, auth), "cannot claim another member's endpoint");
        check(!enrollment.register(1, OTHER_DEVICE, FIRST, key, auth), "endpoint cannot be registered twice");
        enrollment.revoke(2, DEVICE, true);
        check(store.rows.size() == 1, "revocation is member scoped");
        check(enrollment.register(1, DEVICE, ROTATED, key, auth) && store.rows.size() == 1,
                "replacement removes the previous endpoint");
        check(!enrollment.register(2, DEVICE, FIRST, key, auth), "revocation before enrollment defeats a delayed registration");
        check(enrollment.register(2, OTHER_DEVICE, FIRST, key, auth), "released endpoint can be enrolled with a new device ID");
        enrollment.revoke(1, DEVICE, false);
        enrollment.revoke(1, DEVICE, false);
        check(!enrollment.register(1, DEVICE, ROTATED, key, auth), "late registration cannot restore a revoked endpoint");
        check(store.rows.size() == 1 && store.rows.containsKey(new Installation(2, OTHER_DEVICE)), "revocation is idempotent");
        enrollment.revoke(1, OTHER_DEVICE, false);
        check(!store.revoked.contains(new Installation(1, OTHER_DEVICE)),
                "disabled enrollment cannot create a revocation record for an unknown device");
        for (String endpoint : new String[] {"http://push.example.invalid/sub/1",
                "https://user@push.example.invalid/sub/1", "https://push.example.invalid:444/sub/1",
                "https://push.example.invalid/sub/1#token", "https://push.example.invalid/" + "x".repeat(2048)}) {
            reject(() -> enrollment.register(1, DEVICE, endpoint, key, auth));
        }
        reject(() -> enrollment.register(1, "wrong-id", FIRST, key, auth));
        reject(() -> enrollment.register(1, DEVICE, FIRST, key, "bad"));
        reject(() -> enrollment.register(1, DEVICE, FIRST, key + "=", auth));
        check(store.rows.size() == 1, "invalid input never writes");
        System.out.println("PushEnrollmentTest passed");
    }

    private static String encode(byte[] data) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(data);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void reject(CheckedAction action) throws Exception {
        try {
            action.run();
            throw new AssertionError("invalid subscription accepted");
        } catch (IllegalArgumentException expected) {
            // The store is checked separately.
        }
    }

    @FunctionalInterface
    private interface CheckedAction {
        void run() throws Exception;
    }

    private record Installation(long memberId, String deviceId) {
    }

    private static final class FakeStore implements PushEnrollment.Store {
        private final Map<Installation, PushEnrollment.Subscription> rows = new HashMap<>();
        private final Set<Installation> revoked = new HashSet<>();

        @Override
        public boolean save(long memberId, String deviceId, PushEnrollment.Subscription subscription) {
            Installation installation = new Installation(memberId, deviceId);
            if (revoked.contains(installation) || rows.entrySet().stream().anyMatch(row -> !row.getKey().equals(installation)
                    && row.getValue().endpointHash().equals(subscription.endpointHash()))) {
                return false;
            }
            rows.put(installation, subscription);
            return true;
        }

        @Override
        public void remove(long memberId, String deviceId, boolean recordUnknownDevice) {
            Installation installation = new Installation(memberId, deviceId);
            if (rows.remove(installation) != null || recordUnknownDevice) {
                revoked.add(installation);
            }
        }
    }
}
