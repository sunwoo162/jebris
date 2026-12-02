package jebris.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jebris.dao.InterestDAO;
import jebris.dto.InterestSettings;
import jebris.dto.InterestState;

/** Test double with the same contract as InterestJdbcDAO and sql/04 (primary keys, CHECK constraints). */
class InterestMemoryDAO implements InterestDAO {
    final Map<String, InterestState> interests = new LinkedHashMap<>();
    final Map<Long, InterestSettings> settings = new LinkedHashMap<>();
    final Map<String, Object[]> deliveries = new LinkedHashMap<>(); // {mode, briefingDate}
    final Map<String, Integer> briefings = new LinkedHashMap<>();
    private long tick;

    @Override
    public InterestState findInterest(long memberId, String opportunityId) {
        InterestState s = interests.get(memberId + "\u0000" + opportunityId);
        return s == null ? null : s.copy();
    }

    @Override
    public List<InterestState> findInterests(long memberId, int limit) {
        List<InterestState> result = new ArrayList<>();
        for (InterestState s : interests.values()) {
            if (s.getMemberId() == memberId) result.add(0, s.copy()); // newest first
        }
        return result.subList(0, Math.min(limit, result.size()));
    }

    @Override
    public void saveInterest(InterestState s) {
        String key = s.getMemberId() + "\u0000" + s.getOpportunityId();
        interests.remove(key);
        if (!s.isEmpty()) {
            InterestState copy = s.copy();
            copy.setUpdatedAt(LocalDateTime.of(2026, 12, 1, 0, 0).plusSeconds(++tick));
            interests.put(key, copy);
        }
    }

    @Override
    public InterestSettings findSettings(long memberId) {
        InterestSettings s = settings.get(memberId);
        return s == null ? null : s.copy();
    }

    @Override
    public void saveSettings(InterestSettings s) {
        s.validate(); // CHECK constraints of INTEREST_SETTING
        settings.put(s.getMemberId(), s.copy());
    }

    @Override
    public Set<Long> findDeliveredIds(long memberId, long fromNotificationId) {
        Set<Long> ids = new HashSet<>();
        for (String key : deliveries.keySet()) {
            String[] parts = key.split("\u0000");
            long id = Long.parseLong(parts[1]);
            if (Long.parseLong(parts[0]) == memberId && id >= fromNotificationId) ids.add(id);
        }
        return ids;
    }

    @Override
    public boolean claimDelivery(long memberId, long notificationId, DeliveryMode mode, LocalDate briefingDate) {
        if ((mode == DeliveryMode.BRIEFING) != (briefingDate != null)) {
            throw new IllegalStateException("violates ck_notif_delivery_mode");
        }
        return deliveries.putIfAbsent(memberId + "\u0000" + notificationId, new Object[] {mode, briefingDate}) == null;
    }

    @Override
    public boolean insertBriefingIfAbsent(long memberId, LocalDate briefingDate, int noticeCount) {
        return briefings.putIfAbsent(memberId + "\u0000" + briefingDate, noticeCount) == null;
    }

    @Override
    public boolean briefingExists(long memberId, LocalDate briefingDate) {
        return briefings.containsKey(memberId + "\u0000" + briefingDate);
    }

    @Override
    public List<Long> findBriefingNotificationIds(long memberId, LocalDate briefingDate) {
        List<Long> ids = new ArrayList<>();
        deliveries.forEach((key, value) -> {
            String[] parts = key.split("\u0000");
            if (Long.parseLong(parts[0]) == memberId && briefingDate.equals(value[1])) {
                ids.add(Long.parseLong(parts[1]));
            }
        });
        ids.sort(null);
        return ids;
    }

    DeliveryMode mode(long memberId, long notificationId) {
        Object[] value = deliveries.get(memberId + "\u0000" + notificationId);
        return value == null ? null : (DeliveryMode) value[0];
    }
}
