# AI Механик — фотобаза и таксономия деталей

Этот файл задаёт структуру будущего набора данных для двух профилей: КАМАЗ и LADA Priora.
Это **план классов**, а не утверждение, что фотографии уже скачаны, размечены или что модель обучена.

## Правила сбора

1. Собирать реальные фотографии детали отдельно: общий вид, несколько ракурсов, установленная на машине и снятая деталь.
2. Не смешивать разные детали в один класс. Не подписывать деталь по догадке.
3. Для каждого кадра хранить источник, дату получения, модель/модификацию автомобиля, подпись и разрешение на использование.
4. Каталожные взрыв-схемы применять как справочник названий и взаимного расположения, но не считать автоматически фотографиями для обучения.
5. Не использовать изображения, если условия лицензии/разрешения не позволяют обучение.
6. Сначала собирать и размечать небольшой проверенный набор; только после проверки качества обучать детектор.
7. Не считать разные фотографии одной и той же детали независимыми примерами для train и test — разделять по исходному автомобилю/съёмке.

## Первые классы — КАМАЗ

### Двигатель и топливная система
- engine_block — блок цилиндров
- cylinder_head — головка блока
- valve_cover — крышка клапанов
- oil_filter — масляный фильтр
- fuel_filter — топливный фильтр
- fuel_injector — форсунка
- high_pressure_fuel_pump — ТНВД
- turbocharger — турбокомпрессор
- starter — стартер
- alternator — генератор
- water_pump — водяной насос
- radiator — радиатор
- fan — вентилятор
- air_compressor — компрессор пневмосистемы

### Трансмиссия и ходовая
- clutch_assembly — сцепление в сборе
- gearbox — коробка передач
- driveshaft — карданный вал
- axle_housing — картер моста
- differential — дифференциал
- wheel_hub — ступица
- wheel_bearing — подшипник ступицы
- shock_absorber — амортизатор
- leaf_spring — рессора
- steering_gear — рулевой механизм

### Тормоза и пневматика
- brake_chamber — тормозная камера
- brake_drum — тормозной барабан
- brake_shoe — тормозная колодка
- air_dryer — осушитель воздуха
- brake_valve — тормозной клапан
- air_reservoir — ресивер
- air_compressor_line — трубка/шланг пневмосистемы

### Кабина и кузов
- cab — кабина
- bumper — бампер
- headlamp — фара
- mirror — зеркало
- wheel_tire — колесо/шина

## Первые классы — LADA Priora

### Двигатель и охлаждение
- engine_block — блок цилиндров
- cylinder_head — головка блока
- valve_cover — крышка клапанов
- ignition_coil — катушка зажигания
- spark_plug — свеча зажигания
- fuel_injector — форсунка
- throttle_body — дроссельный узел
- air_flow_sensor — датчик массового расхода воздуха
- crankshaft_sensor — датчик положения коленвала
- starter — стартер
- alternator — генератор
- radiator — радиатор
- thermostat — термостат
- water_pump — водяной насос
- cooling_fan — вентилятор охлаждения

### Трансмиссия, подвеска и тормоза
- clutch_assembly — сцепление в сборе
- gearbox — коробка передач
- cv_joint — ШРУС
- driveshaft — приводной вал
- control_arm — рычаг подвески
- ball_joint — шаровая опора
- stabilizer_link — стойка стабилизатора
- shock_absorber — амортизатор
- coil_spring — пружина подвески
- wheel_hub — ступица
- brake_disc — тормозной диск
- brake_caliper — суппорт
- brake_pad — тормозная колодка

### Электрика, кузов и салон
- ecu — электронный блок управления
- battery — аккумулятор
- fuse_box — монтажный блок предохранителей
- headlamp — фара
- tail_lamp — задний фонарь
- bumper — бампер
- hood — капот
- door — дверь
- mirror — зеркало

## Обязательные метаданные каждого изображения

- vehicle: kamaz | priora
- vehicle_model: точная модель/индекс, если известны
- engine_model: точная модель двигателя, если известна
- part_class: один класс из списка выше
- view: front | rear | side | top | installed | removed | detail
- source_url: исходная ссылка или internal_user_capture
- rights: license name / permission / user-owned
- annotation: путь к разметке bounding box или segmentation mask
- verified_by_user: true только после подтверждения названия

## Источники для справки и поиска материалов

- KAMAZ parts catalogue (OEM numbers and assembly groups): https://kamaz-parts.com/catalog/
- LADA Priora VAZ-2170 parts catalogue and illustrations: https://www.autoopt.ru/auto/catalog/car/vaz/vaz-2170%282109%29
- LADA Priora factory-style parts catalogue: https://vaz.catalogs-parts.com/
- Car-Parts-Seg annotated dataset (mostly exterior body parts; check its license before reuse): https://github.com/dsmlr/Car-Parts-Segmentation
- Carparts-Seg dataset documentation: https://docs.ultralytics.com/datasets/segment/carparts-seg

## Ограничения

Каталоги дают номенклатуру и схемы, но не обеспечивают автоматически обучающие фото. Общие наборы кузовных деталей не научат модель распознавать внутренние детали двигателя, КПП, тормозов и пневматики. Для таких классов нужны отдельные реальные изображения с корректной разметкой. До появления весов и тестовых метрик приложение не должно показывать выдуманные рамки или названия.


---

# Расширение: внутренние механические детали и агрегаты

Ниже — дополнительные классы для будущего распознавания снятых деталей и деталей, установленных на автомобиле. Это расширенная таксономия, а не готовые изображения или уже обученные классы. Перед разметкой нужно уточнять конкретную модификацию автомобиля и двигателя.

## КАМАЗ — двигатель, ГРМ и кривошипно-шатунный механизм
- crankshaft — коленчатый вал
- camshaft — распределительный вал
- connecting_rod — шатун
- piston — поршень
- piston_rings — поршневые кольца
- piston_pin — поршневой палец
- cylinder_liner — гильза цилиндра
- main_bearing — коренной вкладыш
- connecting_rod_bearing — шатунный вкладыш
- flywheel — маховик
- flywheel_housing — картер маховика
- timing_gear — шестерни привода ГРМ
- pushrod — штанга толкателя
- rocker_arm — коромысло
- valve — клапан
- valve_spring — пружина клапана
- valve_guide — направляющая клапана
- valve_seat — седло клапана
- oil_pump — масляный насос
- oil_sump — масляный поддон
- oil_pickup — маслоприёмник
- oil_cooler — масляный радиатор
- oil_pressure_sensor — датчик давления масла
- intake_manifold — впускной коллектор
- exhaust_manifold — выпускной коллектор
- crankcase_breather — сапун/вентиляция картера
- gasket_set — прокладки двигателя
- engine_mount — опора двигателя

## КАМАЗ — топливная аппаратура, наддув и выпуск
- injection_pump — топливный насос высокого давления (ТНВД)
- feed_pump — топливоподкачивающий насос
- injector_nozzle — распылитель форсунки
- injector_body — корпус форсунки
- fuel_rail_or_manifold — топливная рампа/коллектор (если применимо)
- fuel_lines — топливопроводы
- fuel_tank_sender — датчик уровня топлива
- turbocharger_turbine — турбинная часть турбокомпрессора
- turbocharger_compressor — компрессорная часть турбокомпрессора
- intercooler — охладитель наддувочного воздуха
- boost_pipe — патрубок наддува
- exhaust_pipe — выхлопная труба
- exhaust_brake — моторный тормоз/заслонка (по комплектации)

## КАМАЗ — охлаждение, пуск и привод навесных агрегатов
- thermostat — термостат
- thermostat_housing — корпус термостата
- coolant_pump_impeller — крыльчатка водяного насоса
- coolant_pipe — патрубок охлаждения
- expansion_tank — расширительный бачок
- viscous_coupling — гидромуфта вентилятора (если применима)
- belt_tensioner — натяжитель ремня
- belt_pulley — шкив
- starter_solenoid — втягивающее реле стартера
- starter_armature — якорь стартера
- alternator_regulator — регулятор генератора
- air_compressor_head — головка компрессора
- air_compressor_piston — поршень компрессора

## КАМАЗ — сцепление, КПП, кардан и мосты
- clutch_pressure_plate — нажимной диск/корзина сцепления
- clutch_disc — ведомый диск сцепления
- clutch_release_bearing — выжимной подшипник
- clutch_fork — вилка выключения сцепления
- clutch_master_cylinder — главный цилиндр сцепления (если применим)
- clutch_servo — ПГУ
- gearbox_case — картер коробки передач
- input_shaft — первичный вал КПП
- layshaft — промежуточный вал КПП
- output_shaft — вторичный вал КПП
- gear_wheel — шестерня КПП
- synchronizer — синхронизатор
- shift_fork — вилка переключения передач
- shift_rail — шток/рейка переключения
- gearbox_bearing — подшипник КПП
- gearbox_seal — сальник КПП
- transfer_case — раздаточная коробка (если установлена)
- pto — коробка отбора мощности (если установлена)
- propeller_shaft — карданный вал
- universal_joint — крестовина кардана
- center_support_bearing — подвесной подшипник кардана
- axle_reduction_gear — главная передача/редуктор моста
- differential_case — корпус дифференциала
- differential_gear — шестерни дифференциала
- axle_shaft — полуось
- kingpin — шкворень
- wheel_hub_bearing — подшипник ступицы

## КАМАЗ — рулевое управление, подвеска, тормоза и пневматика
- power_steering_pump — насос ГУР
- steering_box — рулевой механизм
- steering_linkage — рулевые тяги
- tie_rod_end — рулевой наконечник
- steering_knuckle — поворотный кулак
- kingpin_bushing — втулка шкворня
- spring_shackle — серьга рессоры
- spring_bushing — втулка рессоры
- shock_absorber_bushing — втулка амортизатора
- brake_shoe_lining — накладка тормозной колодки
- brake_camshaft — разжимной кулак
- slack_adjuster — тормозной рычаг/трещотка
- brake_chamber_diaphragm — диафрагма тормозной камеры
- abs_sensor — датчик ABS (если установлен)
- abs_modulator — модулятор ABS (если установлен)
- air_dryer_cartridge — картридж осушителя
- pressure_regulator — регулятор давления
- four_circuit_protection_valve — четырёхконтурный защитный клапан
- relay_valve — ускорительный/релейный клапан
- brake_control_valve — тормозной кран
- air_reservoir_drain — сливной клапан ресивера
- pneumatic_fitting — пневматический фитинг

## КАМАЗ — электрика и датчики
- engine_ecu — электронный блок управления двигателем (если установлен)
- crankshaft_position_sensor — датчик положения коленвала
- camshaft_position_sensor — датчик положения распредвала
- coolant_temperature_sensor — датчик температуры охлаждающей жидкости
- oil_pressure_sender — датчик/указатель давления масла
- boost_pressure_sensor — датчик давления наддува
- fuel_pressure_sensor — датчик давления топлива
- wiring_harness — жгут проводов
- fuse_relay_box — блок предохранителей и реле
- glow_plug_or_heater — свеча/элемент подогрева (по комплектации)
- battery_terminal — клемма аккумулятора

## LADA Priora — двигатель ВАЗ, ГРМ и внутренние детали
- crankshaft — коленчатый вал
- camshaft — распределительный вал
- connecting_rod — шатун
- piston — поршень
- piston_rings — поршневые кольца
- piston_pin — поршневой палец
- cylinder_block — блок цилиндров
- cylinder_head — головка блока
- main_bearing — коренной вкладыш
- connecting_rod_bearing — шатунный вкладыш
- flywheel — маховик
- timing_belt — ремень ГРМ
- timing_belt_tensioner — ролик/натяжитель ремня ГРМ
- timing_idler — опорный ролик ГРМ
- camshaft_pulley — шкив распредвала
- crankshaft_pulley — шкив коленвала
- intake_valve — впускной клапан
- exhaust_valve — выпускной клапан
- valve_spring — пружина клапана
- hydraulic_lifter — гидрокомпенсатор (если установлен на данной версии)
- oil_pump — масляный насос
- oil_sump — поддон картера
- oil_pickup — маслоприёмник
- oil_filter_housing — корпус/посадочное место фильтра
- intake_manifold — впускной коллектор
- exhaust_manifold — выпускной коллектор
- throttle_body — дроссельный узел
- fuel_rail — топливная рампа
- fuel_pressure_regulator — регулятор давления топлива (по версии системы)
- fuel_pump_module — модуль бензонасоса
- injector — форсунка
- ignition_coil — модуль/катушка зажигания
- spark_plug — свеча зажигания
- ignition_wire — высоковольтный провод (если применим)
- oxygen_sensor — датчик кислорода/лямбда-зонд
- crankshaft_position_sensor — датчик положения коленвала
- camshaft_position_sensor — датчик фаз
- mass_air_flow_sensor — ДМРВ
- throttle_position_sensor — датчик положения дросселя
- idle_air_control — регулятор холостого хода (если применим)
- ecu — ЭБУ двигателя

## LADA Priora — охлаждение, выпуск и привод
- thermostat — термостат
- thermostat_housing — корпус термостата
- water_pump — насос охлаждающей жидкости
- water_pump_pulley — шкив помпы
- radiator — радиатор
- radiator_fan — электровентилятор
- expansion_tank — расширительный бачок
- coolant_hose — патрубок охлаждения
- heater_core — радиатор отопителя
- heater_blower_motor — мотор вентилятора отопителя
- catalytic_converter — каталитический нейтрализатор
- exhaust_pipe — приёмная труба
- muffler — глушитель
- oxygen_sensor — датчик кислорода
- alternator — генератор
- starter — стартер
- starter_solenoid — втягивающее реле
- accessory_belt — ремень привода агрегатов
- belt_tensioner — натяжитель ремня

## LADA Priora — сцепление, КПП и приводы
- clutch_pressure_plate — корзина сцепления
- clutch_disc — ведомый диск сцепления
- clutch_release_bearing — выжимной подшипник
- clutch_fork — вилка сцепления
- clutch_cable_or_hydraulic_drive — привод сцепления (уточнить исполнение)
- gearbox_case — картер КПП
- input_shaft — первичный вал
- output_shaft — вторичный вал
- gear_wheel — шестерня КПП
- synchronizer — синхронизатор
- shift_fork — вилка переключения передач
- differential — дифференциал
- differential_bearing — подшипник дифференциала
- cv_joint_outer — наружный ШРУС
- cv_joint_inner — внутренний ШРУС
- driveshaft — приводной вал
- cv_boot — пыльник ШРУСа

## LADA Priora — подвеска, рулевое управление и тормоза
- strut_assembly — стойка подвески
- shock_absorber — амортизатор
- coil_spring — пружина
- strut_mount — опора стойки
- strut_bearing — опорный подшипник
- control_arm — рычаг подвески
- ball_joint — шаровая опора
- silent_block — сайлентблок
- stabilizer_bar — стабилизатор поперечной устойчивости
- stabilizer_link — стойка стабилизатора
- steering_rack — рулевая рейка
- steering_tie_rod — рулевая тяга
- tie_rod_end — рулевой наконечник
- power_steering_pump_or_eps — насос ГУР/электроусилитель (уточнить комплектацию)
- brake_master_cylinder — главный тормозной цилиндр
- brake_vacuum_booster — вакуумный усилитель тормозов
- brake_caliper — тормозной суппорт
- brake_piston — поршень суппорта
- brake_disc — тормозной диск
- brake_pad — тормозная колодка
- rear_brake_cylinder — задний тормозной цилиндр (для барабанной версии)
- rear_brake_drum — задний тормозной барабан (для барабанной версии)
- abs_sensor — датчик ABS (если установлен)
- abs_hydraulic_unit — гидроблок ABS (если установлен)

## LADA Priora — электрика и электроника
- battery — аккумулятор
- alternator — генератор
- starter — стартер
- ecu — ЭБУ
- fuse_relay_box — монтажный блок
- ignition_switch — замок зажигания
- crankshaft_position_sensor — ДПКВ
- camshaft_position_sensor — датчик фаз
- coolant_temperature_sensor — датчик температуры ОЖ
- knock_sensor — датчик детонации
- oxygen_sensor — лямбда-зонд
- vehicle_speed_sensor — датчик скорости (по версии)
- abs_control_unit — блок ABS (если установлен)
- wiring_harness — жгут проводов
- ground_strap — массовый провод
- window_regulator_motor — мотор стеклоподъёмника
- central_lock_actuator — актуатор центрального замка

## Важное для точности
- Названия вроде «датчик фаз», «ДМРВ», «РХХ», исполнение сцепления и наличие ABS зависят от года, двигателя и комплектации Priora.
- У КАМАЗа состав агрегатов зависит от модели шасси, двигателя (например, семейства КАМАЗ-740 или Cummins), КПП, экологического класса и комплектации.
- Если деталь слишком мала для надёжной локализации в общем видеокадре, нужна отдельная съёмка крупным планом.
- Сходные детали (например, разные датчики, клапаны, подшипники) должны быть разными классами только при наличии достаточного числа качественных примеров; иначе сначала распознавать их как группу и уточнять по маркировке/контексту.
- Для каждой позиции нужны фотографии реальных деталей с нескольких сторон, установленных и снятых, плюс точная разметка рамками или масками.

## Дополнительные каталоги с внутренними узлами и иллюстрациями
- КАМАЗ: https://kam.ru/catalog/brand/kamaz/ — группы двигателя, системы питания, смазки и охлаждения, трансмиссии, мостов, рулевого управления, тормозов, электрооборудования и датчиков.
- КАМАЗ: https://askamaz.kz/catalog/ — иллюстрированные каталоги нескольких моделей шасси и двигателей КАМАЗ-740 разных исполнений.
- КАМАЗ: https://www.ickamaz.ru/guide — официальный справочный портал с составом изделия, чертежами/3D-моделями и спецификациями по VIN/номеру детали; доступность может требовать регистрации.
- Приора: https://www.autoopt.ru/auto/catalog/car/vaz/vaz-2170 — каталог по системе питания, охлаждению, выпуску, КПП, подвеске и другим узлам.
- Приора: https://www.select-detail.ru/_upload/dc3c/catalogs_pdf/Catalog%20VAZ%20Priora%202007.pdf — иллюстрированный каталог деталей ВАЗ-2170; проверять соответствие года и комплектации.

