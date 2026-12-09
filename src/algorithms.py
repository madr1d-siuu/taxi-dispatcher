"""Процедурная реализация расчёта, назначения и переходов заказа."""

TARIFFS = {
    "economy": (120, 25, 5, 220),
    "comfort": (190, 35, 7, 320),
    "business": (350, 58, 12, 580),
}

TRANSITIONS = {
    ("new", "assign"): "assigned",
    ("assigned", "start"): "active",
    ("active", "finish"): "done",
    ("new", "cancel"): "canceled",
    ("assigned", "cancel"): "canceled",
    ("active", "cancel"): "canceled",
}


def calculate_fare(tariff_id, distance_m, minutes):
    base, per_km, per_min, minimum = TARIFFS[tariff_id]
    distance_cost = (distance_m * per_km + 500) // 1000
    return max(minimum, base + distance_cost + minutes * per_min)


def select_driver(drivers, tariff_id):
    selected = None
    for driver_id, driver_tariff, on_shift, busy in drivers:
        if driver_tariff == tariff_id and on_shift and not busy:
            if selected is None or driver_id < selected:
                selected = driver_id
    return selected


def next_status(status, action):
    return TRANSITIONS.get((status, action))


if __name__ == "__main__":
    drivers = [(3, "comfort", True, False), (2, "economy", True, False),
               (1, "economy", True, True)]
    print("Стоимость:", calculate_fare("economy", 5600, 18), "руб.")
    print("Водитель:", select_driver(drivers, "economy"))
    print("Следующий статус:", next_status("new", "assign"))
