import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Locale;
import static java.nio.charset.StandardCharsets.UTF_8;

public final class Main {
    private final Store store;
    private final Path web;
    private final AssignmentPolicy assignment = new FirstAvailableDriver();

    Main(Store store, Path web) {
        this.store = store;
        this.web = web;
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);
        int port = Integer.parseInt(args[1]);
        var app = new Main(new Store(Path.of(args[2]), root.resolve("src/schema.sql")), root.resolve("web"));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/", app::handle);
        server.start();
        System.out.printf("Таксопарк — http://127.0.0.1:%s/%n", server.getAddress().getPort());
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if (method.equals("GET") && !path.startsWith("/api/")) {
                staticFile(exchange, path);
                return;
            }
            if (method.equals("POST")) {
                var origin = exchange.getRequestHeaders().getFirst("Origin");
                String local = "http://127.0.0.1:" + exchange.getLocalAddress().getPort();
                if (origin != null && !origin.equals(local)) {
                    throw new Problem(403, "Запрос получен с другого сайта.");
                }
            }
            String response = switch (method + " " + path) {
                case "GET /api/trips" -> store.json("""
                    SELECT t.*, f.name AS tariff, d.name AS driver, v.model AS vehicle, v.plate
                    FROM trip t JOIN tariff f ON f.id=t.tariff_id
                    LEFT JOIN driver d ON d.id=t.driver_id LEFT JOIN vehicle v ON v.id=d.vehicle_id
                    ORDER BY t.id DESC
                    """);
                case "GET /api/drivers" -> store.json("""
                    SELECT d.id,d.name,d.on_shift,v.model,v.plate,f.name AS tariff,
                      (SELECT t.id FROM trip t WHERE t.driver_id=d.id AND t.status IN ('assigned','active')) AS trip_id
                    FROM driver d JOIN vehicle v ON v.id=d.vehicle_id JOIN tariff f ON f.id=v.tariff_id ORDER BY d.id
                    """);
                case "GET /api/tariffs" -> store.json("SELECT * FROM tariff ORDER BY base;");
                case "GET /api/events" -> store.json("SELECT * FROM trip_event WHERE trip_id=" +
                    positive(params(exchange.getRequestURI().getRawQuery()), "id") + " ORDER BY id;");
                case "POST /api/quote" -> quoteTrip(body(exchange), false);
                case "POST /api/trips" -> quoteTrip(body(exchange), true);
                case "POST /api/status" -> changeStatus(body(exchange));
                case "POST /api/shift" -> changeShift(body(exchange));
                default -> throw new Problem(404, "Страница не найдена.");
            };
            send(exchange, 200, "application/json", response);
        } catch (Problem problem) {
            send(exchange, problem.code, "application/json", "{\"error\":\"" + problem.getMessage() + "\"}");
        } catch (Exception failure) {
            failure.printStackTrace();
            send(exchange, 500, "application/json", "{\"error\":\"Ошибка базы данных. Попробуйте ещё раз.\"}");
        } finally {
            exchange.close();
        }
    }

    private void staticFile(HttpExchange exchange, String path) throws IOException {
        switch (path) {
            case "/", "/index.html" -> send(exchange, 200, "text/html", Files.readString(web.resolve("index.html")));
            case "/style.css" -> send(exchange, 200, "text/css", Files.readString(web.resolve("style.css")));
            case "/app.js" -> send(exchange, 200, "text/javascript", Files.readString(web.resolve("app.js")));
            default -> throw new Problem(404, "Страница не найдена.");
        }
    }

    private String quoteTrip(Map<String, String> form, boolean save) throws Exception {
        String key = required(form, "tariff", 15);
        String[] row = store.row("SELECT base,per_km,per_min,minimum FROM tariff WHERE id=" + Store.quote(key) + ";");
        if (row.length != 4) throw new Problem(400, "Выберите тариф из списка.");
        int[] rate = Store.numbers(row);
        int distance = distance(form);
        int minutes = positive(form, "minutes");
        if (minutes > 1440) throw new Problem(400, "Укажите время от 1 до 1440 минут.");
        long fare = new Tariff(key, rate[0], rate[1], rate[2], rate[3]).fare(distance, minutes);
        if (!save) return "{\"fare\":" + fare + "}";
        String customer = required(form, "customer", 80);
        String phone = required(form, "phone", 25).replaceAll("[ ()-]", "");
        if (!phone.matches("\\+?[0-9]{10,15}")) throw new Problem(400, "Укажите корректный телефон.");
        String pickup = required(form, "pickup", 180);
        String destination = required(form, "destination", 180);
        if (pickup.equalsIgnoreCase(destination)) throw new Problem(400, "Адреса подачи и назначения должны различаться.");
        return store.json("""
            INSERT INTO trip(customer,phone,pickup,destination,tariff_id,distance_m,minutes,fare)
            VALUES(%s,%s,%s,%s,%s,%d,%d,%d) RETURNING id,fare;
            """.formatted(Store.quote(customer), Store.quote(phone), Store.quote(pickup),
                Store.quote(destination), Store.quote(key), distance, minutes, fare));
    }

    private synchronized String changeStatus(Map<String, String> form) throws Exception {
        int id = positive(form, "id");
        String action = required(form, "action", 12);
        String[] row = store.row("SELECT status,tariff_id FROM trip WHERE id=" + id);
        if (row.length != 2) throw new Problem(404, "Заказ не найден.");
        TripStatus current = TripStatus.valueOf(row[0].toUpperCase(Locale.ROOT));
        TripStatus next = current.next(action);
        if (next == null) throw new Problem(409, "Действие недоступно для текущего статуса.");

        String driverUpdate = "";
        String driverCheck = "";
        if (action.equals("assign")) {
            int driver = assignment.select(candidates(), row[1])
                .orElseThrow(() -> new Problem(409, "Нет свободных водителей этого тарифа.")).id();
            driverUpdate = ",driver_id=" + driver;
            driverCheck = " AND EXISTS(SELECT 1 FROM driver WHERE id=" + driver + " AND on_shift=1)"
                + " AND NOT EXISTS(SELECT 1 FROM trip WHERE driver_id=" + driver + " AND status IN ('assigned','active'))";
        }
        String updated = store.sql("UPDATE trip SET status='" + next.key() + "'" + driverUpdate
            + " WHERE id=" + id + " AND status='" + current.key() + "'" + driverCheck + " RETURNING id;", "list");
        if (updated.isBlank()) throw new Problem(409, "Данные изменились. Обновите список заказов.");
        return "{\"ok\":true}";
    }

    private ArrayList<Candidate> candidates() throws Exception {
        var result = new ArrayList<Candidate>();
        for (String line : store.sql("""
            SELECT d.id,v.tariff_id,d.on_shift,
              EXISTS(SELECT 1 FROM trip WHERE driver_id=d.id AND status IN ('assigned','active'))
            FROM driver d JOIN vehicle v ON v.id=d.vehicle_id;
            """, "tabs").lines().toList()) {
            String[] fields = line.split("\t");
            result.add(new Candidate(Integer.parseInt(fields[0]), fields[1], fields[2].equals("1"), fields[3].equals("1")));
        }
        return result;
    }

    private synchronized String changeShift(Map<String, String> form) throws Exception {
        int id = positive(form, "id");
        String value = required(form, "on_shift", 1);
        if (!value.matches("[01]")) throw new Problem(400, "Некорректный статус смены.");
        String result = store.sql("UPDATE driver SET on_shift=" + value + " WHERE id=" + id
            + " AND NOT EXISTS(SELECT 1 FROM trip WHERE driver_id=" + id
            + " AND status IN ('assigned','active')) RETURNING id;", "list");
        if (result.isBlank()) throw new Problem(409, "Смена недоступна для этого водителя.");
        return "{\"ok\":true}";
    }

    private static int distance(Map<String, String> form) {
        try {
            String value = required(form, "distance", 8).replace(',', '.');
            if (!value.matches("[0-9]{1,3}(\\.[0-9]{1,3})?")) throw new NumberFormatException();
            int meters = new BigDecimal(value).movePointRight(3).intValueExact();
            if (meters >= 100 && meters <= 500000) return meters;
        } catch (NumberFormatException | ArithmeticException ignored) {
            // The same validation message applies to format and bounds.
        }
        throw new Problem(400, "Укажите расстояние от 0,1 до 500 км с точностью до метра.");
    }

    private static int positive(Map<String, String> form, String key) {
        try {
            int number = Integer.parseInt(form.getOrDefault(key, ""));
            if (number > 0) return number;
        } catch (NumberFormatException ignored) {
            // A missing value is handled like an invalid number.
        }
        throw new Problem(400, "Проверьте числовые поля.");
    }

    private static String required(Map<String, String> form, String key, int limit) {
        String value = form.getOrDefault(key, "").strip();
        if (value.isBlank() || value.length() > limit || value.codePoints().anyMatch(Character::isISOControl)) {
            throw new Problem(400, "Проверьте обязательные поля и длину значений.");
        }
        return value;
    }

    private static Map<String, String> body(HttpExchange exchange) throws IOException {
        byte[] bytes = exchange.getRequestBody().readNBytes(8193);
        if (bytes.length > 8192) throw new Problem(413, "Слишком большой запрос.");
        return params(new String(bytes, UTF_8));
    }

    private static Map<String, String> params(String query) {
        Map<String, String> result = new HashMap<>();
        if (query == null) return result;
        try {
            for (String item : query.split("&")) {
                String[] pair = item.split("=", 2);
                if (pair.length == 2) result.put(URLDecoder.decode(pair[0], UTF_8), URLDecoder.decode(pair[1], UTF_8));
            }
        } catch (IllegalArgumentException ex) {
            throw new Problem(400, "Некорректный формат запроса.");
        }
        return result;
    }

    private static void send(HttpExchange exchange, int code, String mime, String content) throws IOException {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", mime + "; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(code, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static final class Problem extends RuntimeException {
        final int code;
        Problem(int code, String message) {
            super(message);
            this.code = code;
        }
    }
}
