# MineColonies Isometric Addon

**[Download the mod · Скачать мод (JAR, 0.8.2)](https://github.com/LEV1AF4N509/MineColonies-Isometric-Addon/raw/refs/heads/main/downloads/colonyplan-0.8.2.jar)**  ·  [All versions · Все версии](https://github.com/LEV1AF4N509/MineColonies-Isometric-Addon/tree/main/downloads)  ·  [Инструкция на русском](#установка)

Plan your town and direct its guards from an isometric map. This unofficial **Minecraft Java 1.21.1** addon appears in the mod list as **Colony Plan**. The map follows the day and night cycle while the game keeps running.

![Isometric town hall view in daylight](day.png)

## Install

1. Set up **NeoForge** and [MineColonies](https://www.curseforge.com/minecraft/mc-mods/minecolonies) with its dependencies, including [Structurize](https://www.curseforge.com/minecraft/mc-mods/structurize).
2. Put `colonyplan-0.8.2.jar` in your instance's `mods` folder. Remove older Colony Plan versions from that folder. For multiplayer, install the same version on both sides.
3. Press **I** inside your colony or right-click your town hall and choose **Изометрия** in the top left. You need colony membership and hut access. The shortcut centers the camera on your character, who can still take damage. Use **Центр** to return the view to the town hall. The planner currently uses Russian interface text. Camera key bindings have English and Russian labels.

| Tested setup | Version |
| --- | --- |
| Minecraft Java / Java runtime | 1.21.1 / 21 |
| NeoForge | 21.1.268 |
| MineColonies | 1.1.1420 |
| Structurize | 1.0.840 |
| Rival Colonies | Optional at runtime, tested with and without 0.9.0 |

**Single-player tested.** Dedicated servers have not been verified. Back up your world before trying the mod.

## Map and melee combat in 0.8.2

Press **I** to open the map. Loaded chunks stay in 3D at every zoom level. When a chunk unloads, the atlas shows its last known surface as a drawing. Blank parchment marks unexplored terrain. The client keeps up to 8,192 snapshots in memory and clears them when you leave the world.

In **0.8.2**, the colors of the 3D terrain blend into the atlas over roughly nine blocks. The transition works on land and water, removing the dark line that used to cut across lakes.

![Forest Outpost with 3D forest and water fading into the parchment atlas](atlas.png)

Lighting and shadows now account for the weather, nearby blocks and local light sources.

In **Стража**, select a guard and right-click an enemy. Give knights a suitable sword and huscarls an axe. A new attack order cancels the previous route, and armed knights close to striking distance. The target frame follows the enemy model.

## Building placement in 0.7.1

If a new blueprint overlaps a building, the planner moves it to the nearest available site within 32 blocks at the same height. Check the new position before confirming. If no site fits, click **Выбрать другое место** to try again.

The server rejects overlapping footprints even at different heights and keeps the hut block in your inventory. Both Shire warehouse designs can now be placed on open water.

## Patrols and clearing in 0.7.0

Guards patrol for 60 game seconds after arrival. A new order replaces the patrol.

Open **I → Строить → Расчистка участка**. Drag with the left mouse button to select up to 16×16 blocks. Choose 1–8 layers from the highest point, select materials and click **Расчистить** then **Подтвердить**. An idle builder uses tools and submits MineColonies requests for missing equipment. Digging stops at unselected materials and is limited to 12 blocks below the colony center. One task per colony. Logging out, changing dimensions or restarting the server cancels remaining work.

## Controls

| Action | Default |
| --- | --- |
| Open the map inside your colony | I (rebind in Minecraft controls) |
| Collapse or expand the side panel | ▶ / ◀ at the top of the panel |
| Rotate / reset | Q and E or middle mouse drag / Home |
| Pan / zoom | Right mouse drag / scroll wheel |
| Inspect or place a blueprint | Left click, then arrow keys and Y − / Y + to adjust |
| Select guards | Left click or drag a box in **Стража**. Shift toggles individual guards |
| Move / attack | Right-click clear ground inside the colony or a hostile unit |

In **Здания**, click **Порядок** to cycle between lowest level first, highest level first and the original order. The **Строить** tab lists huts in your inventory first.

Open **Строить** to preview a hut and check materials. In survival, carry the hut block. Confirming a placement can install the block even if MineColonies declines the work order. Camera controls can be rebound in Minecraft's controls menu.

| Night lighting | Guard orders |
| --- | --- |
| ![Torchlight in town](night.png) | ![Guards pursuing a zombie](guards.png) |

## Установка

1. Установите NeoForge для Minecraft 1.21.1, MineColonies и его зависимости, включая Structurize. Проверенные версии указаны выше. Rival Colonies для игры не обязателен.
2. Скачайте **JAR** по ссылке в начале страницы и положите в папку `mods` вашей сборки. Уберите старые версии Colony Plan. Для сетевой игры нужна одинаковая версия у игроков и на сервере. Проверка проводилась в одиночной игре.
3. Сделайте резервную копию мира. На территории своей колонии нажмите **I** (латинская клавиша). Можно также нажать ПКМ по ратуше и выбрать **«Изометрия»** слева сверху. Нужно состоять в колонии и иметь право доступа к хижинам. Камера откроется у персонажа. Кнопка **«Центр»** вернёт её к ратуше. Игра не останавливается, персонаж может получить урон.

### Карта и ближний бой в 0.8.2

Нажмите **I**, чтобы открыть карту. Загруженные чанки остаются объёмными при любом масштабе. Когда чанк выгружается, [атлас](atlas.png) показывает рисунок его последней известной поверхности. Неизведанные участки остаются пустыми. В памяти хранится до 8 192 снимков. При выходе из мира история очищается.

В **0.8.2** цвета объёмного ландшафта плавно переходят в рисунок атласа на протяжении примерно девяти блоков. Переход заметен и на суше, и на воде. На озёрах исчезла тёмная линия вдоль границы прорисовки.

Освещение и тени учитывают погоду, соседние блоки и местные источники света.

Во вкладке **«Стража»** выберите бойца и нажмите ПКМ по врагу. Рыцарю нужен подходящий меч, хускарлу — топор. Новый приказ на атаку отменяет прежний маршрут. Вооружённые рыцари подходят на расстояние удара, а рамка цели следует за моделью противника.

### Размещение зданий в 0.7.1

Если макет нового здания пересекается с другой постройкой, планировщик сдвинет его на ближайший подходящий участок в радиусе 32 блоков на той же высоте. Проверьте новое положение перед подтверждением. Если места нет, в окне ошибки нажмите **«Выбрать другое место»**.

Сервер проверяет границы зданий по X и Z даже при разной высоте. Если участки пересекаются, блок хижины останется в инвентаре. Оба варианта склада Shire теперь можно ставить на открытой воде.

### Патрули и расчистка в 0.7.0

После прибытия к точке сбора стражник патрулирует окрестности 60 игровых секунд. Новый приказ заменяет патруль.

Откройте **I → Строить → Расчистка участка**. Камера переключится на вид сверху. Зажмите ЛКМ и выделите до 16×16 блоков. Задайте от 1 до 8 слоёв от высшей точки без листвы, выберите типы блоков, нажмите **Расчистить** и **Подтвердить**. Невыбранный материал останавливает копку в своём столбце. Доступны обычные грунты, некоторые породы камня и ванильные брёвна. Участок не должен пересекать здания колонии. Нижняя граница проходит на 12 блоков ниже центра колонии и всегда остаётся минимум на 32 блока выше дна мира.

Нужны права на управление хижинами и разрушение блоков, свободный строитель и построенная хижина строителя. Инструменты изнашиваются. При нехватке строитель создаёт запрос MineColonies. Для доставки со склада нужен курьер. На колонию доступно одно задание. Его можно отменить в панели расчистки. При выходе инициатора из игры, смене измерения или перезапуске сервера задание прекращается. Уже снятые блоки не восстанавливаются.

### Что изменилось в 0.6.0

- Клавишу **I** можно заменить в настройках управления Minecraft. Найдите «Открыть изометрию в колонии».
- Нажмите **▶**, чтобы убрать боковую панель, и **◀**, чтобы вернуть её.
- Во вкладке **«Здания»** нажимайте **«Порядок»**, чтобы увидеть сначала низкие уровни, затем высокие и вернуться к исходному списку. Во вкладке **«Строить»** первыми идут хижины, блоки которых есть в инвентаре.
- Цветной контур помогает увидеть бойцов за деревьями и стенами. При движении отряда стражники сохраняют подходящие маршруты и по возможности занимают соседние свободные места.

### Строительство

Откройте **«Строить»**, выберите стиль и хижину. Наведите курсор на площадку и нажмите ЛКМ. Золотой контур отмечает опору, бирюзовый — блок хижины. Листва временно скрывается, красным подсвечены препятствия. Стрелки сдвигают проект, кнопки **Y −** и **Y +** меняют высоту.

Нажмите **«Показать ресурсы»** для оценки материалов. В выживании положите блок хижины в инвентарь. Если MineColonies отклонит заказ, установленный блок может остаться на месте. Проверьте сообщение в чате и повторите заказ через вкладку **«Здания»**.

![Привязка башни и подсветка препятствий](building.png)

### Оборона

На вкладке **«Стража»** выберите бойца ЛКМ или обведите отряд рамкой. Shift меняет состав группы. Короткий ПКМ по земле отдаёт приказ идти, по противнику — атаковать. Команды работают и вне рейда. Нужно право на сбор стражи. Союзников можно осматривать, командовать можно своей стражей.

Золотая линия ведёт к месту сбора, красная — к врагу. Пунктир показывает направление на участке, где путь ещё неизвестен. При приближении портреты сменяются моделями. Поворачивайте камеру клавишами **Q / E** или средней кнопкой мыши, перемещайте зажатой ПКМ, меняйте масштаб колесом. **Home** возвращает исходный угол.

---

[Build from source](BUILD.md) · [Report a bug](https://github.com/LEV1AF4N509/MineColonies-Isometric-Addon/issues)

[Downloads and SHA-256 checksums · Все версии и контрольные суммы](downloads/README.md)
