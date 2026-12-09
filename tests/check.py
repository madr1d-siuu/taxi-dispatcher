"""Проверка процедурных функций и HTTP API на отдельной учебной базе."""
import json
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import sys
from urllib.error import HTTPError
from urllib.parse import urlencode
from urllib.request import urlopen

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "src"))
from algorithms import calculate_fare, next_status, select_driver

BASE = sys.argv[1] if len(sys.argv) > 1 else "http://127.0.0.1:18765"


def api(path, data=None, expected=200):
    body = None if data is None else urlencode(data).encode()
    try:
        with urlopen(f"{BASE}/api/{path}", body, timeout=10) as response:
            status, payload = response.status, json.load(response)
    except HTTPError as error:
        status, payload = error.code, json.load(error)
    assert status == expected, (path, status, expected, payload)
    return payload


def main():
    form = dict(customer="Тест О'Нил", phone="+70000000007", pickup="Арбат, 8",
                destination="Тверская, 19", tariff="economy", distance="5,6", minutes=18)
    for tariff, distance, meters, minutes, expected in [
        ("economy", "5,6", 5600, 18, 350), ("comfort", "0.1", 100, 1, 320),
        ("comfort", "4.5", 4500, 14, 446), ("business", "500", 500000, 1440, 46630),
    ]:
        assert calculate_fare(tariff, meters, minutes) == expected
        assert api("quote", form | dict(tariff=tariff, distance=distance, minutes=minutes))["fare"] == expected
    print("T01: 4 расчёта Java/Python, включая округление, минимум и верхнюю границу")

    api("quote", form | {"distance": "0.001"}, 400)
    api("trips", form | {"destination": form["pickup"]}, 400)
    api("trips", form | {"phone": "нет номера"}, 400)
    api("trips", form | {"pickup": "Адрес\0"}, 400)
    print("T02: 4 некорректных запроса отклонены")

    initial = api("trips")
    assert len(initial) == 6, "Для проверки нужна свежая демонстрационная база"
    first = api("trips", form)[0]["id"]
    second = api("trips", form | {"customer": "Тест Б"})[0]["id"]
    assert api("trips")[1]["customer"] == "Тест О'Нил"
    api("status", {"id": first, "action": "start"}, 409)
    candidates = [(6, "economy", False, False), (2, "economy", True, False), (1, "economy", True, True)]
    assert select_driver(candidates, "economy") == 2
    assert select_driver(candidates, "business") is None
    assert next_status("new", "start") is None
    assert next_status("new", "assign") == "assigned"
    print("T03: создание, сохранение апострофа и запрет пропуска назначения")

    def assign(identifier):
        try:
            api("status", {"id": identifier, "action": "assign"})
            return identifier, True
        except AssertionError as error:
            assert error.args[0][1] == 409
            return identifier, False

    with ThreadPoolExecutor(max_workers=2) as pool:
        results = list(pool.map(assign, [first, second]))
    accepted = [identifier for identifier, ok in results if ok]
    rejected = [identifier for identifier, ok in results if not ok]
    assert len(accepted) == len(rejected) == 1
    winner, waiting = accepted[0], rejected[0]
    assert next(trip for trip in api("trips") if trip["id"] == winner)["driver_id"] == 2
    assert api("events?id=" + str(waiting))[-1]["status"] == "new"
    api("shift", {"id": 2, "on_shift": 0}, 409)
    print("T04: два одновременных назначения, один водитель, отказ второй заявке")

    api("status", {"id": winner, "action": "start"})
    api("status", {"id": winner, "action": "finish"})
    assert [event["status"] for event in api("events?id=" + str(winner))] == ["new", "assigned", "active", "done"]
    api("status", {"id": winner, "action": "cancel"}, 409)
    api("status", {"id": waiting, "action": "assign"})
    api("status", {"id": waiting, "action": "cancel"})
    assert [event["status"] for event in api("events?id=" + str(waiting))] == ["new", "assigned", "canceled"]
    assert next(driver for driver in api("drivers") if driver["id"] == 2)["trip_id"] is None
    api("shift", {"id": 2, "on_shift": 0})
    assert next(driver for driver in api("drivers") if driver["id"] == 2)["on_shift"] == 0
    api("shift", {"id": 2, "on_shift": 1})
    print("T05: завершение, отмена, события, освобождение водителя и управление сменой")


if __name__ == "__main__":
    main()
