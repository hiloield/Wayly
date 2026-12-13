# Умная карта Уральска

Android-приложение для приезжих. Первый этап включает карту всего Уральска, пять категорий, поиск и карточки мест. Каталог хранится в Room и доступен без сети. Для загрузки карты на первом этапе нужен интернет.

## Запуск

Откройте папку проекта в Android Studio, выберите встроенную JDK и проверьте наличие Android SDK 37. Выберите конфигурацию `app` и запустите её на эмуляторе или Android-устройстве версии 8.0 и выше.

Для сборки APK из терминала в Windows выполните `.\gradlew.bat :app:assembleDebug`. Если инструмент сборки не принимает кириллицу в пути, откройте копию проекта в папке с латинскими символами в пути.

## Данные

Карта отображается через MapLibre Native. Картографическая подложка использует [OpenFreeMap](https://openfreemap.org/) и [OpenMapTiles](https://openmaptiles.org/).

Каталог получен из OpenStreetMap в пределах [муниципальной границы Уральска](https://www.openstreetmap.org/relation/3767383). Точки отражают наполнение OpenStreetMap. Каталог обновляется командой `python tools/import_osm_places.py`.

Данные каталога © [OpenStreetMap и его участники](https://www.openstreetmap.org/copyright), лицензия [ODbL 1.0](https://opendatacommons.org/licenses/odbl/1-0/).
