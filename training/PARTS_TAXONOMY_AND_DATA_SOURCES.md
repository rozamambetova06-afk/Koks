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
