import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

final class Store {
    private final Path file;

    Store(Path file, Path schema) throws IOException, InterruptedException {
        this.file = file.toAbsolutePath();
        Files.createDirectories(this.file.getParent());
        if (sql("SELECT name FROM sqlite_master WHERE name='trip';", "list").isBlank()) {
            sql(Files.readString(schema), "list");
        }
    }

    String sql(String query, String mode) throws IOException, InterruptedException {
        Process process = new ProcessBuilder("/usr/bin/sqlite3", "-batch", "-bail", "-" + mode, file.toString())
            .redirectErrorStream(true).start();
        try (var input = process.getOutputStream()) {
            input.write((".timeout 4000\nPRAGMA foreign_keys=ON;\n" + query + "\n").getBytes(StandardCharsets.UTF_8));
        }
        String result = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        if (process.waitFor() != 0) throw new IOException("SQLite: " + result);
        return result;
    }

    String json(String query) throws IOException, InterruptedException {
        String result = sql(query, "json");
        return result.isEmpty() ? "[]" : result;
    }

    String[] row(String query) throws IOException, InterruptedException {
        return sql(query, "tabs").split("\t", -1);
    }

    static String quote(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    static int[] numbers(String[] values) {
        return Arrays.stream(values).mapToInt(Integer::parseInt).toArray();
    }
}
