package jebris.extension.devlog;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Local intent/opaque project selector only. Never forwards an utterance or personal context. */
public final class DevlogIntent {
    private static final Pattern PROJECT = Pattern.compile("(?<![A-Za-z0-9_-])PRJ-[A-Za-z0-9_-]{1,75}(?![A-Za-z0-9_-])");

    private DevlogIntent() { }

    public static String match(String text) {
        String value = text == null ? "" : text.toLowerCase(Locale.ROOT);
        if (value.matches(".*(?<![a-z0-9_])ci(?![a-z0-9_]).*") || value.contains("빌드 실패")) return "devlog.ci_status";
        if (value.contains("디자인") && (value.contains("바뀐") || value.contains("변경"))) return "devlog.design_changes";
        boolean project = value.contains("공모전") || value.contains("프로젝트") || value.contains("prj-");
        if (value.contains("남은") && (value.contains("업무") || value.contains("마감") || project)) return "devlog.remaining";
        if ((project && (value.contains("어디까지") || value.contains("진행"))) || value.contains("준비 진행")) return "devlog.progress";
        if (value.contains("이번 주") && (value.contains("팀") || value.contains("활동"))) return "devlog.team_activity";
        return null;
    }

    /** Recognize disabled commands without changing enabled manifest/longest-keyword routing priority. */
    public static boolean recognizes(String text) {
        String value = text == null ? "" : text.strip().toLowerCase(Locale.ROOT);
        return match(value) != null
                || value.matches("devlog\\.(pr_summary|team_activity|progress|design_changes|remaining|ci_status)")
                || Pattern.compile("(?<![a-z0-9_])pr(?![a-z0-9_])|커밋").matcher(value).find();
    }
    public static Map<String, String> slots(String text) {
        Matcher matcher = PROJECT.matcher(text == null ? "" : text);
        if (!matcher.find()) return Map.of();
        String projectId = matcher.group();
        return matcher.find() ? Map.of() : Map.of("projectId", projectId);
    }
}
