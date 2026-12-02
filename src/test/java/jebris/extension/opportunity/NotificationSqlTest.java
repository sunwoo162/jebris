package jebris.extension.opportunity;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Pattern;

import jebris.dao.NotificationJdbcDAO;

/** Static checks on the Oracle side, which cannot run here: member scoping and a create-only migration. */
public class NotificationSqlTest {
    public static void main(String[] args) throws Exception {
        int statements = 0;
        for (Field field : NotificationJdbcDAO.class.getDeclaredFields()) {
            if (field.getType() != String.class || !Modifier.isStatic(field.getModifiers())
                    || !Modifier.isFinal(field.getModifiers())) {
                continue;
            }
            field.setAccessible(true);
            String sql = (String) field.get(null);
            String verb = sql.strip().split("\\s+", 2)[0].toUpperCase(Locale.ROOT);
            switch (verb) {
                case "SELECT", "UPDATE", "DELETE" -> {
                    statements++;
                    check(Pattern.compile("\\bWHERE member_id = \\?").matcher(sql).find(),
                            field.getName() + " must be scoped by member_id");
                }
                case "INSERT" -> {
                    statements++;
                    check(sql.contains("(member_id") || sql.contains(", member_id"), field.getName() + " sets member_id");
                }
                default -> {
                    // column lists
                }
            }
            check(!sql.contains("'"), field.getName() + " has no inline literals; values are bound parameters");
        }
        check(statements == 10, "all DAO statements inspected, got " + statements);

        String migration = Files.readString(Path.of("sql/03_notification_inbox.sql"), StandardCharsets.UTF_8);
        String code = migration.replaceAll("(?m)--.*$", "").toUpperCase(Locale.ROOT);
        var destructive = Pattern.compile("(?m)^\\s*(DROP|TRUNCATE|DELETE|ALTER|RENAME|UPDATE|MERGE|INSERT)\\b")
                .matcher(code);
        check(!destructive.find(), "migration must only create");
        check(code.contains("CONSTRAINT UQ_NOTIFICATION_NOTICE UNIQUE (MEMBER_ID, NOTICE_KEY)"),
                "unique member + notice key");
        check(code.contains("REFERENCES MEMBER (MEMBER_ID) ON DELETE CASCADE"), "rows follow member deletion");
        var names = Pattern.compile("(?:CONSTRAINT|INDEX|SEQUENCE|TABLE)\\s+([A-Z_]+)").matcher(code);
        int named = 0;
        while (names.find()) {
            named++;
            check(names.group(1).length() <= 30, "Oracle 11g identifier too long: " + names.group(1));
        }
        check(named >= 12, "identifiers inspected");
        System.out.println("NotificationSqlTest passed (" + statements + " DAO statements, " + named + " identifiers)");
    }

    private static void check(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }
}
