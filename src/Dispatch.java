import java.util.Comparator;
import java.util.List;
import java.util.Optional;

record Tariff(String id, int base, int perKm, int perMin, int minimum) {
    long fare(int distanceMeters, int minutes) {
        long variable = (distanceMeters * (long) perKm + 500) / 1000;
        return Math.max(minimum, base + variable + minutes * (long) perMin);
    }
}

record Candidate(int id, String tariffId, boolean onShift, boolean busy) {}

interface AssignmentPolicy {
    Optional<Candidate> select(List<Candidate> drivers, String tariffId);
}

final class FirstAvailableDriver implements AssignmentPolicy {
    @Override
    public Optional<Candidate> select(List<Candidate> drivers, String tariffId) {
        return drivers.stream()
            .filter(driver -> driver.onShift() && !driver.busy() && driver.tariffId().equals(tariffId))
            .min(Comparator.comparingInt(Candidate::id));
    }
}

enum TripStatus {
    NEW, ASSIGNED, ACTIVE, DONE, CANCELED;

    TripStatus next(String action) {
        return switch (action) {
            case "assign" -> this == NEW ? ASSIGNED : null;
            case "start" -> this == ASSIGNED ? ACTIVE : null;
            case "finish" -> this == ACTIVE ? DONE : null;
            case "cancel" -> this == NEW || this == ASSIGNED || this == ACTIVE ? CANCELED : null;
            default -> null;
        };
    }

    String key() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
