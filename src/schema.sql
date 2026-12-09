PRAGMA foreign_keys = ON;
BEGIN IMMEDIATE;
CREATE TABLE tariff (
 id TEXT PRIMARY KEY, name TEXT NOT NULL, base INTEGER NOT NULL,
 per_km INTEGER NOT NULL, per_min INTEGER NOT NULL, minimum INTEGER NOT NULL,
 CHECK(base >= 0 AND per_km >= 0 AND per_min >= 0 AND minimum >= 0)
);
CREATE TABLE vehicle (
 id INTEGER PRIMARY KEY, plate TEXT UNIQUE NOT NULL, model TEXT NOT NULL,
 tariff_id TEXT NOT NULL REFERENCES tariff(id)
);
CREATE TABLE driver (
 id INTEGER PRIMARY KEY, name TEXT NOT NULL, vehicle_id INTEGER UNIQUE NOT NULL REFERENCES vehicle(id),
 on_shift INTEGER NOT NULL DEFAULT 1 CHECK(on_shift IN (0,1))
);
CREATE TABLE trip (
 id INTEGER PRIMARY KEY, customer TEXT NOT NULL, phone TEXT NOT NULL,
 pickup TEXT NOT NULL, destination TEXT NOT NULL, tariff_id TEXT NOT NULL REFERENCES tariff(id),
 distance_m INTEGER NOT NULL CHECK(distance_m BETWEEN 100 AND 500000),
 minutes INTEGER NOT NULL CHECK(minutes BETWEEN 1 AND 1440),
 fare INTEGER NOT NULL CHECK(fare >= 0), driver_id INTEGER REFERENCES driver(id),
 status TEXT NOT NULL DEFAULT 'new' CHECK(status IN ('new','assigned','active','done','canceled')),
 created_at TEXT NOT NULL DEFAULT (datetime('now')),
 CHECK((status='new' AND driver_id IS NULL) OR status='canceled'
    OR (status IN ('assigned','active','done') AND driver_id IS NOT NULL))
);
CREATE UNIQUE INDEX one_open_trip ON trip(driver_id) WHERE status IN ('assigned','active');
CREATE TABLE trip_event (
 id INTEGER PRIMARY KEY, trip_id INTEGER NOT NULL REFERENCES trip(id),
 status TEXT NOT NULL, at TEXT NOT NULL DEFAULT (datetime('now'))
);
CREATE TRIGGER record_trip AFTER INSERT ON trip BEGIN
 INSERT INTO trip_event(trip_id,status) VALUES (new.id,new.status);
END;
CREATE TRIGGER record_status AFTER UPDATE OF status ON trip WHEN new.status <> old.status BEGIN
 INSERT INTO trip_event(trip_id,status) VALUES (new.id,new.status);
END;
INSERT INTO tariff VALUES ('economy','Эконом',120,25,5,220), ('comfort','Комфорт',190,35,7,320), ('business','Бизнес',350,58,12,580);
INSERT INTO vehicle VALUES
 (1,'А123МТ 777','Kia Rio','economy'), (2,'Е412КВ 797','Hyundai Solaris','economy'),
 (3,'М205ТН 799','Škoda Octavia','comfort'), (4,'К907ОР 777','Toyota Camry','comfort'),
 (5,'Т381АР 797','Mercedes-Benz E','business'), (6,'В542РК 799','Volkswagen Polo','economy');
INSERT INTO driver VALUES
 (1,'Алексей Орлов',1,1),(2,'Мария Соколова',2,1),(3,'Иван Морозов',3,1),
 (4,'Анна Волкова',4,1),(5,'Дмитрий Новиков',5,1),(6,'Олег Павлов',6,0);
INSERT INTO trip(customer,phone,pickup,destination,tariff_id,distance_m,minutes,fare,driver_id,status,created_at) VALUES
 ('Елена К.','+70000000001','Ленинский проспект, 10','Парк Горького','economy',5600,18,350,NULL,'new',datetime('now','-12 minutes')),
 ('Никита Р.','+70000000002','Москва-Сити','Белорусский вокзал','comfort',7200,22,596,3,'assigned',datetime('now','-25 minutes')),
 ('Ольга С.','+70000000003','Цветной бульвар, 15','Павелецкий вокзал','economy',8400,24,450,1,'active',datetime('now','-42 minutes')),
 ('Андрей П.','+70000000004','Арбат, 16','Третьяковская галерея','comfort',4500,14,446,4,'done',datetime('now','-67 minutes')),
 ('София М.','+70000000005','Парк Победы','Киевский вокзал','business',6800,21,996,5,'done',datetime('now','-95 minutes')),
 ('Виктор А.','+70000000006','ВДНХ, главный вход','Сокольники','economy',4800,15,315,NULL,'canceled',datetime('now','-120 minutes'));
UPDATE trip_event SET at=(SELECT created_at FROM trip WHERE trip.id=trip_event.trip_id);
COMMIT;
