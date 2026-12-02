package jebris.service;

import static jebris.service.BriefingPolicyTest.check;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Pattern;

import jebris.dao.InterestDAO;
import jebris.dao.InterestJdbcDAO;

/** Static checks on the Oracle side, which cannot run here: member scoping and a create-only migration. */
public class InterestSqlTest {
    public static void main(String[] args) throws Exception {
        int statements = 0;
        for (Field field : InterestJdbcDAO.class.getDeclaredFields()) {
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
                    check(sql.contains("(member_id"), field.getName() + " sets member_id");
                }
                default -> {
                    // column lists
                }
            }
            check(!sql.contains("'"), field.getName() + " has no inline literals; values are bound parameters");
            check(!sql.contains("DROP") && !sql.contains("TRUNCATE"), field.getName() + " is not destructive DDL");
        }
        check(statements == 13, "all DAO statements inspected, got " + statements);

        String migration = Files.readString(Path.of("sql/04_interest_briefing.sql"), StandardCharsets.UTF_8);
        String code = migration.replaceAll("(?m)--.*$", "").toUpperCase(Locale.ROOT);
        var destructive = Pattern.compile("(?m)^\\s*(DROP|TRUNCATE|DELETE|ALTER|RENAME|UPDATE|MERGE|INSERT|GRANT)\\b")
                .matcher(code);
        check(!destructive.find(), "migration must only create");
        check(!code.contains("DROP "), "no DROP anywhere");
        for (String table : new String[] {"INTEREST_OPPORTUNITY", "INTEREST_SETTING", "BRIEFING_RUN",
                "NOTIFICATION_DELIVERY"}) {
            check(code.contains("CREATE TABLE " + table + " ("), "creates " + table);
        }
        var cascade = Pattern.compile("FOREIGN KEY \\(MEMBER_ID\\) REFERENCES MEMBER \\(MEMBER_ID\\) ON DELETE CASCADE")
                .matcher(code);
        int memberFks = 0;
        while (cascade.find()) {
            memberFks++;
        }
        check(memberFks == 4, "every table follows member deletion, got " + memberFks);
        check(code.contains("REFERENCES NOTIFICATION (NOTIFICATION_ID) ON DELETE CASCADE"),
                "delivery rows follow notification deletion");
        check(code.contains("CONSTRAINT PK_INTEREST_OPPORTUNITY PRIMARY KEY (MEMBER_ID, OPPORTUNITY_ID)"),
                "one decision row per member and opportunity");
        check(code.contains("CONSTRAINT PK_BRIEFING_RUN PRIMARY KEY (MEMBER_ID, BRIEFING_DATE)"),
                "one briefing per member and day");
        check(code.contains("CONSTRAINT PK_NOTIFICATION_DELIVERY PRIMARY KEY (MEMBER_ID, NOTIFICATION_ID)"),
                "one delivery decision per notification");
        for (InterestDAO.DeliveryMode mode : InterestDAO.DeliveryMode.values()) {
            check(code.contains("'" + mode.name() + "'"), "CHECK allows " + mode);
            check(mode.name().length() <= 10, "mode fits VARCHAR2(10)");
        }
        var names = Pattern.compile("(?:CONSTRAINT|INDEX|SEQUENCE|TABLE)\\s+([A-Z_]+)").matcher(code);
        int named = 0;
        while (names.find()) {
            named++;
            check(names.group(1).length() <= 30, "Oracle 11g identifier too long: " + names.group(1));
        }
        check(named >= 19, "identifiers inspected, got " + named);
        System.out.println("InterestSqlTest passed (" + statements + " DAO statements, " + named + " identifiers)");
    }
}
