-- Dev-only deterministic seed data for Bishkek (activated solely by spring.profiles.active=dev).
-- Dev staff login credentials (DO NOT use in production):
--   admin@tulpar.kg / TulparDev123!
--   ops@tulpar.kg   / TulparDev123!

INSERT INTO staff_users (id, email, password_hash, full_name, role, status)
VALUES
    ('10000000-0000-4000-8000-000000000001', 'admin@tulpar.kg',
     '$2a$12$.CmQ3rvEW.QkPMY8fVBpDeG7xL4Uo5LaDVMwVbDcuYm3U1F2hhduG', 'Tulpar Super Admin', 'ADMIN', 'ACTIVE'),
    ('10000000-0000-4000-8000-000000000002', 'ops@tulpar.kg',
     '$2a$12$.CmQ3rvEW.QkPMY8fVBpDeG7xL4Uo5LaDVMwVbDcuYm3U1F2hhduG', 'Bishkek Ops Manager', 'MANAGER', 'ACTIVE')
ON CONFLICT (email) DO NOTHING;

INSERT INTO entry_points (id, name_en, name_ky, address, location, barrier_code, driver_instructions_en, driver_instructions_ky)
VALUES
    ('55555555-5555-4555-8555-555555555501', 'Asanbay Residence — Gate 2', 'Асанбай Резиденс — 2-дарбаза',
     'Tokombaev St 21/4', ST_SetSRID(ST_MakePoint(74.62891, 42.81842), 4326)::geography, '#7890',
     'Enter from South Magistral, stop before block B', 'Түштүк магистралдан кирип, Б блогунун алдында токтоңуз'),
    ('55555555-5555-4555-8555-555555555502', 'Ala-Too Square — North Dropoff', 'Ала-Тоо аянты — Түндүк токтоо жайы',
     'Chuy Ave 148', ST_SetSRID(ST_MakePoint(74.60371, 42.87592), 4326)::geography, NULL,
     'Pull into the right-hand pocket near monument', 'Эстеликтин жанындагы оң тилкеге токтоңуз'),
    ('55555555-5555-4555-8555-555555555503', 'Bishkek Park Mall — East Entrance', 'Бишкек Парк — Чыгыш кире бериши',
     'Kievskaya St 148', ST_SetSRID(ST_MakePoint(74.59025, 42.87495), 4326)::geography, 'B102',
     'Pick up outside coffee terrace', 'Кофе террасасынын алдынан алыңыз'),
    ('55555555-5555-4555-8555-555555555504', 'Asia Mall — Main Taxi Bay', 'Азия Молл — Негизги такси тилкеси',
     'Chingiz Aitmatov Ave 3', ST_SetSRID(ST_MakePoint(74.58585, 42.85595), 4326)::geography, 'AM01',
     'Use south taxi pickup lane', 'Түштүк такси тилкесин колдонуңуз'),
    ('55555555-5555-4555-8555-555555555505', 'Vefa Center — Gorky St Bay', 'Вефа Борбору — Горький көч.',
     'Gorky St 27/1', ST_SetSRID(ST_MakePoint(74.60980, 42.85760), 4326)::geography, NULL,
     'Wait next to supermarket entrance', 'Супермаркет кире беришинин жанында күтүңүз'),
    ('55555555-5555-4555-8555-555555555506', 'Dordoi Plaza 2 — Courtyard Gate', 'Дордой Плаза 2 — Короо дарбазасы',
     'Ibraimov St 115', ST_SetSRID(ST_MakePoint(74.61840, 42.87520), 4326)::geography, '4420*',
     'Enter courtyard behind building', 'Имараттын артындагы короого кириңиз'),
    ('55555555-5555-4555-8555-555555555507', 'AUCA Campus — Main Gate', 'БААУ Кампусу — Башкы дарбаза',
     'Tokombaev St 7/6', ST_SetSRID(ST_MakePoint(74.68090, 42.81120), 4326)::geography, 'AUCA',
     'Drop off beside security post 1', '1-күзөт постунун жанына түшүрүңүз'),
    ('55555555-5555-4555-8555-555555555508', 'Osh Bazaar — Eastern Pavilion', 'Ош базары — Чыгыш павильону',
     'Beishenalieva St 42', ST_SetSRID(ST_MakePoint(74.56810, 42.87320), 4326)::geography, NULL,
     'Stop 30m past bus shelter', 'Аялдамадан 30м өтүп токтоңуз'),
    ('55555555-5555-4555-8555-555555555509', 'Philharmonic Hall — Manas Bay', 'Филармония — Манас тилкеси',
     'Chuy Ave 251', ST_SetSRID(ST_MakePoint(74.58710, 42.87810), 4326)::geography, NULL,
     'Pick up near fountain steps', 'Фонтан тепкичтеринин жанынан алыңыз'),
    ('55555555-5555-4555-8555-555555555510', 'Ala-Archa Mall — South Gate', 'Ала-Арча Молл — Түштүк дарбаза',
     'Chingiz Aitmatov Ave 299v', ST_SetSRID(ST_MakePoint(74.58440, 42.82560), 4326)::geography, '3310#',
     'Enter from side lane', 'Капталдагы тилкеден кириңиз')
ON CONFLICT (id) DO NOTHING;

INSERT INTO organizations (id, name, tax_id, billing_email, contact_phone, active)
VALUES
    ('20000000-0000-4000-8000-000000000001', 'Bishkek Coffee Roasters LLC', '01234567890123',
     'finance@roasters.kg', '+996555111222', TRUE),
    ('20000000-0000-4000-8000-000000000002', 'Tien Shan Tech Park', '09876543210987',
     'ap@tienshan.kg', '+996700222333', TRUE)
ON CONFLICT (id) DO NOTHING;

INSERT INTO users (id, phone, role, first_name, last_name, gender, status, preferred_locale)
VALUES
    ('11111111-1111-4111-8111-111111111101', '+996700123456', 'COMMUTER', 'Aibek', 'Turgunov', 'MALE', 'ACTIVE', 'en'),
    ('11111111-1111-4111-8111-111111111102', '+996700654321', 'COMMUTER', 'Aigul', 'Asanova', 'FEMALE', 'ACTIVE', 'ky'),
    ('99999999-9999-4999-8999-999999999901', '+996555987654', 'DRIVER', 'Azamat', 'Osmonov', 'MALE', 'ACTIVE', 'ky'),
    ('99999999-9999-4999-8999-999999999902', '+996555876543', 'DRIVER', 'Bermet', 'Kadyrova', 'FEMALE', 'ACTIVE', 'ky')
ON CONFLICT (phone) DO NOTHING;

INSERT INTO organization_members (organization_id, user_id)
VALUES
    ('20000000-0000-4000-8000-000000000001', '11111111-1111-4111-8111-111111111101'),
    ('20000000-0000-4000-8000-000000000002', '11111111-1111-4111-8111-111111111102')
ON CONFLICT DO NOTHING;

INSERT INTO driver_profiles (
    user_id, verification_status, license_number, women_verified, is_online, last_location, last_location_at
)
VALUES
    ('99999999-9999-4999-8999-999999999901', 'VERIFIED', 'KG-12345678', FALSE, TRUE,
     ST_SetSRID(ST_MakePoint(74.61420, 42.84510), 4326)::geography, now()),
    ('99999999-9999-4999-8999-999999999902', 'VERIFIED', 'KG-87654321', TRUE, TRUE,
     ST_SetSRID(ST_MakePoint(74.62100, 42.82150), 4326)::geography, now())
ON CONFLICT (user_id) DO NOTHING;

INSERT INTO vehicles (id, driver_user_id, make, model, year, color, plate_number, car_class, approved)
VALUES
    ('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaa01', '99999999-9999-4999-8999-999999999901',
     'Toyota', 'Camry', 2019, 'White', '01KG 482 ABC', 'COMFORT', TRUE),
    ('aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaa02', '99999999-9999-4999-8999-999999999902',
     'Hyundai', 'Sonata', 2021, 'Silver', '01KG 779 WMN', 'COMFORT', TRUE)
ON CONFLICT (driver_user_id) DO NOTHING;
