import java.nio.file.*;
import java.sql.*;

/**
 * Runs scripts/demo-reset.sql against the database named by the environment:
 * DB_URL, DB_USER, DB_PASSWORD. Prints one line per statement so a half-finished reset is obvious.
 *
 * javac -d /tmp/dr scripts/DemoReset.java
 * java -cp "/tmp/dr:$(find ~/.m2 -name 'postgresql-*.jar' | head -1)" DemoReset
 */
public class DemoReset {
    public static void main(String[] args) throws Exception {
        String url = env("DB_URL"), user = env("DB_USER"), pass = env("DB_PASSWORD");
        String source = new String(Files.readAllBytes(Paths.get("scripts/demo-reset.sql")), java.nio.charset.StandardCharsets.UTF_8);
        // strip block comments first: a ';' inside one would otherwise split the file in the middle of the comment
        String sql = source.replaceAll("(?s)/\\*.*?\\*/", "");
        try (Connection c = DriverManager.getConnection(url, user, pass)) {
            c.setAutoCommit(true);
            int done = 0;
            for (String raw : sql.split(";")) {
                String statement = raw.trim();
                if (statement.isEmpty() || statement.startsWith("/*") && statement.indexOf("*/") == statement.length() - 2) continue;
                try (Statement s = c.createStatement()) {
                    int rows = s.executeUpdate(statement);
                    done++;
                    System.out.println(rows + " rows: " + statement.replaceAll("\\s+", " ").substring(0, Math.min(90, statement.replaceAll("\\s+", " ").length())));
                }
            }
            System.out.println("done: " + done + " statements");
        }
    }

    private static String env(String name) {
        String v = System.getenv(name);
        if (v == null || v.isBlank()) throw new IllegalStateException(name + " is required");
        return v;
    }
}
