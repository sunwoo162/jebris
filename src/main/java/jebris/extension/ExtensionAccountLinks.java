package jebris.extension;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Explicit links to backend-provisioned opaque references from contracts/v1/common.schema.json. */
final class ExtensionAccountLinks {
    private static final Pattern USER_REF = Pattern.compile("usr_[A-Za-z0-9_-]{4,76}");
    private static final Pattern LINK = Pattern.compile("([1-9][0-9]{0,18})=(usr_[A-Za-z0-9_-]{4,76})");

    private ExtensionAccountLinks() {}

    static Map<Long, String> load(String filename, Consumer<String> warn) {
        if (filename == null || filename.isBlank()) {
            return Map.of();
        }
        try {
            return load(Path.of(filename), warn, LINK);
        } catch (IllegalArgumentException e) {
            warn.accept("확장 계정 연결 설정을 읽지 못했어요.");
            return Map.of();
        }
    }

    static Map<Long, String> loadActors(String filename, Consumer<String> warn) {
        if (filename == null || filename.isBlank()) return Map.of();
        try {
            Map<Long, String> links = load(Path.of(filename), warn,
                    Pattern.compile("([1-9][0-9]{0,18})=([A-Za-z0-9][A-Za-z0-9._:@/-]{0,159})"));
            if (links.values().stream().anyMatch(ref -> !PreparationClient.validOpportunity(ref, 1))) {
                warn.accept("Activity actor connection is invalid");
                return Map.of();
            }
            return links;
        } catch (IllegalArgumentException e) {
            warn.accept("Activity actor connection is unavailable");
            return Map.of();
        }
    }

    static Map<Long, String> load(Path path, Consumer<String> warn) {
        return load(path, warn, LINK);
    }

    private static Map<Long, String> load(Path path, Consumer<String> warn, Pattern linkPattern) {
        Map<Long, String> links = new HashMap<>();
        Set<String> usedRefs = new HashSet<>();
        try (var reader = Files.newBufferedReader(path)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                var match = linkPattern.matcher(line.strip());
                if (!match.matches()) {
                    throw new IllegalArgumentException("Invalid account link");
                }
                long memberId = Long.parseLong(match.group(1));
                String userRef = match.group(2);
                if (!usedRefs.add(userRef) || links.putIfAbsent(memberId, userRef) != null) {
                    throw new IllegalArgumentException("Duplicate account link");
                }
            }
            return Map.copyOf(links);
        } catch (IOException | IllegalArgumentException | SecurityException e) {
            warn.accept("확장 계정 연결 설정을 읽지 못했어요.");
            return Map.of();
        }
    }

    static boolean valid(String userRef) {
        return userRef != null && USER_REF.matcher(userRef).matches();
    }
}
