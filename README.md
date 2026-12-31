# MineColonies Isometric Addon

**[Download the mod · Скачать мод (JAR, 0.8.6)](https://github.com/LEV1AF4N509/MineColonies-Isometric-Addon/raw/refs/heads/main/downloads/colonyplan-0.8.6.jar)**  ·  [All versions · Все версии](https://github.com/LEV1AF4N509/MineColonies-Isometric-Addon/tree/main/downloads)  ·  [Инструкция на русском](#установка)

Plan your town and direct its guards from an isometric map. This unofficial **Minecraft Java 1.21.1** addon appears in the mod list as **Colony Plan**. The map follows the day and night cycle while the game keeps running.

![Green arrows mark upgrade candidates on the Nord map and building list](v086-upgrades.png)

## Install

1. Set up **NeoForge** and [MineColonies](https://www.curseforge.com/minecraft/mc-mods/minecolonies) with its dependencies, including [Structurize](https://www.curseforge.com/minecraft/mc-mods/structurize).
2. Put `colonyplan-0.8.6.jar` in your instance's `mods` folder. Remove older Colony Plan versions from that folder. **Multiplayer requires 0.8.6 on the client and server (protocol 10).**
3. Press **I** inside your colony or right-click your town hall and choose **Изометрия** in the top left. You need colony membership and hut access. The shortcut centers the camera on your character, who can still take damage. Use **Центр** to return the view to the town hall. The planner currently uses Russian interface text. Camera key bindings have English and Russian labels.

| Tested setup | Version |
| --- | --- |
| Minecraft Java / Java runtime | 1.21.1 / 21 |
| NeoForge | 21.1.268 |
| MineColonies | 1.1.1420 |
| Structurize | 1.0.840 |
| Rival Colonies | Optional at runtime, tested with and without 0.9.0 |

**Single-player tested.** Dedicated servers have not been verified. Back up your world before trying the mod.

## Preview building upgrades in 0.8.6

1. Open **Здания → Улучшить**. Green arrows mark upgrade candidates in the list and on the map. Click **Порядок** to sort by level or **Улучшить** again to show all buildings.
2. Select a row to fit the next-level blueprint on screen. **Скрыть макет** hides it for comparison. **К улучшениям** restores the camera, filter and list page.
3. Previewing a building does not place an order. To request an upgrade, click **Улучшить до ур. …** and then **Подтвердить**.

The filter checks existing orders, level limits, access, research, parent buildings, builder levels and distance, and whether the next blueprint exists. Blueprint availability can take up to 10 seconds to refresh. The server checks the blueprint and plot boundaries on confirmation. MineColonies decides whether to accept the order.

| Next-level preview | Building catalog |
| --- | --- |
| ![Level 2 builder’s hut preview](v086-next.png) | ![Shire building catalog with icons and inventory counts](v086-catalog.png) |

## Citizens and building icons in 0.8.5

Hover over a building icon to see its name. Left-click to open its details. The icon shows the building type and the number in the corner shows its level. A green border marks an active work order. The **Стража** tab hides building icons so you can select guards.

The overview shows citizens and guards in loaded chunks. Blue outlines mark citizens and green outlines mark guards. Portraits show the profession above and health below. Zoom in to see outlined character models. On a crowded map or at low zoom, hover for details. Character markers disappear during blueprint previews and land clearing.

![Outlined citizens and a guard in Forest Outpost with a builder’s health and profession shown on hover](v085-citizens.png)

## Citizen escorts in 0.8.4

Open **Стража**, select one or more guards and right-click a citizen of your colony. The guard panel shows the citizen’s name next to **Охрана**. Guards follow the citizen and defend them against nearby attackers. Equip each guard with a suitable weapon for combat.

| Following the citizen | Defending against a zombie |
| --- | --- |
| ![Knight following a citizen](v084-escort.png) | ![Knight fighting a zombie near the citizen](v084-defense.png) |

Right-click the ground or an enemy to replace the escort order. The citizen must stay inside the colony, both the citizen and guards must remain available, and you must stay in the same world with guard permissions. Reissue the order after a restart.

The [night map](v084-night.png) now hides bright spots that used to show through leaves.

## Map and guard orders

Press **I** and zoom out. Distant chunks automatically turn into a drawing around a 7×7 or 9×9 area of 3D terrain. Zoom in, place a building or open the clearing tool to see all loaded terrain in 3D again. Minecraft’s render distance stays unchanged.

![The colony in 3D surrounded by the illustrated atlas](v083-map.png)

The atlas can also show the last known surface of unloaded chunks. The client keeps up to 8,192 snapshots until you leave the world. Blank parchment marks unexplored terrain.

In **Стража**, select a guard and right-click an enemy. Give knights a suitable sword and huscarls an axe. A new move order cancels the previous route. If a path ends far from the target, a dotted line shows the direction only. The destination may be unreachable.

## Building placement in 0.7.1

If a new blueprint overlaps a building, the planner moves it to the nearest available site within 32 blocks at the same height. Check the new position before confirming. If no site fits, click **Выбрать другое место** to try again.

The server rejects overlapping footprints even at different heights and keeps the hut block in your inventory. Both Shire warehouse designs can now be placed on open water.

## Patrols and clearing

Guards patrol for 60 game seconds after arrival. A new order replaces the patrol.

1. Open **I → Строить → Расчистка участка**. Left-click once to set the top-left corner. The selection extends right and down.
2. Enter **X** and **Z** from 1 to 16. The default is **10×10**. Tab switches fields.
3. Check the materials and Y range. The builder removes selected blocks from the top down, including the anchor block’s Y level. Leaves do not set the anchor height. Use **+** for up to seven extra layers below it.
4. Click **Расчистить** and then **Подтвердить**. All available materials are selected by default. Deselect anything you want to keep.

![A 3×2 clearing preview with 13 blocks selected and gravel excluded](v083-dig.png)

An idle builder clears leaves, logs, soil and stone on slopes. Tree canopies require an axe. Liquids, unsupported blocks and excluded materials stop work in that column. The clearing area cannot overlap buildings or extend more than 12 blocks below the colony center. Only one task can run per colony. Logging out, changing dimensions or restarting the server cancels remaining work. Removed blocks stay removed.

## Controls

| Action | Default |
| --- | --- |
| Open the map inside your colony | I (rebind in Minecraft controls) |
| Collapse or expand the side panel | ▶ / ◀ at the top of the panel |
| Rotate / reset | Q and E or middle mouse drag / Home |
| Pan / zoom | Right mouse drag / scroll wheel |
| Inspect or place a blueprint | Left click, then arrow keys and Y − / Y + to adjust |
| Select guards | Left click or drag a box in **Стража**. Shift toggles individual guards |
| Escort | Right-click a citizen of your colony with guards selected |
| Move / attack | Right-click clear ground inside the colony or a hostile unit |

In **Здания**, click **Порядок** to cycle between lowest level first, highest level first and the original order. The **Строить** tab lists huts in your inventory first.

Open **Строить** to preview a hut and check materials. In survival, carry the hut block. Confirming a placement can install the block even if MineColonies declines the work order. Camera controls can be rebound in Minecraft's controls menu.

| Night lighting | Guard orders |
| --- | --- |
| ![Torchlight in town](night.png) | ![Guards pursuing a zombie](guards.png) |

## Установка

1. Установите NeoForge для Minecraft 1.21.1, MineColonies и его зависимости, включая Structurize. Проверенные версии указаны выше. Rival Colonies для игры не обязателен.
2. Скачайте **JAR** по ссылке в начале страницы и положите в папку `mods` вашей сборки. Уберите старые версии Colony Plan. **Для сетевой игры обновите клиент и сервер до 0.8.6 (протокол 10).** Проверка проводилась в одиночной игре.
3. Сделайте резервную копию мира. На территории своей колонии нажмите **I** (латинская клавиша). Можно также нажать ПКМ по ратуше и выбрать **«Изометрия»** слева сверху. Нужно состоять в колонии и иметь право доступа к хижинам. Камера откроется у персонажа. Кнопка **«Центр»** вернёт её к ратуше. Игра не останавливается, персонаж может получить урон.

### Улучшение зданий в 0.8.6

1. Откройте **«Здания → Улучшить»**. Зелёные стрелки отмечают [подходящие здания в списке и на карте](v086-upgrades.png). Нажмите **«Порядок»** для сортировки по уровню. Повторное нажатие **«Улучшить»** вернёт полный список.
2. Выберите строку. Камера подстроится под [макет следующего уровня](v086-next.png). Нажмите **«Скрыть макет»**, чтобы сравнить его с текущей постройкой. **«К улучшениям»** вернёт камеру, фильтр и страницу списка.
3. Просмотр макета не создаёт заказ. Чтобы отправить его, нажмите **«Улучшить до ур. …»**, затем **«Подтвердить»**.

Фильтр учитывает текущие заказы, предел уровня, права доступа, исследования, уровень родительского здания, уровень и расположение хижин строителей, наличие схемы. Сведения о наличии схемы обновляются с задержкой до 10 секунд. При подтверждении сервер проверяет схему и границы участка. Решение о приёме заказа принимает MineColonies.

Значки зданий теперь есть и в [каталоге строительства](v086-catalog.png).

### Жители и значки зданий в 0.8.5

На [общем плане колонии](v085-map.png) значок показывает назначение здания, а цифра в углу — его уровень. Зелёная рамка означает, что у здания есть активный заказ. Наведите курсор на значок, чтобы увидеть название, или нажмите ЛКМ, чтобы открыть карточку. Во вкладке **«Стража»** значки зданий скрываются.

На карте видны жители и стражники своей колонии в загруженных чанках. Над портретом указана профессия, под ним — здоровье. При приближении появляются [модели с обводкой](v085-citizens.png). Голубая обводка отмечает жителей, зелёная — стражников. Если персонажей много или камера далеко, наведите курсор на персонажа, чтобы увидеть подпись. При просмотре макета и расчистке маркеры персонажей скрываются.

### Охрана жителя в 0.8.4

Откройте вкладку **«Стража»**, выберите бойца или отряд и нажмите ПКМ по жителю своей колонии. В карточке стражника рядом со словом **«Охрана»** появится имя жителя. Стражник [следует за ним](v084-escort.png) и [защищает от нападающих](v084-defense.png). Для боя выдайте стражнику подходящее оружие.

Чтобы заменить сопровождение новым приказом, нажмите ПКМ по земле или противнику. Приказ действует, пока житель остаётся в колонии, он и стражники доступны, а вы находитесь в том же мире и сохраняете право командовать стражей. После перезапуска отдайте приказ заново.

На ночной карте больше не видны яркие точки за полупрозрачной листвой.

![Ночной вид Лесной заставы после исправления освещения листвы](v084-night.png)

### Карта и приказы стражникам

Нажмите **I** и отдалите камеру. [Дальние чанки превратятся в рисунок](v083-map.png), а в центре останется объёмная область 7×7 или 9×9 чанков. Приблизьте карту, выберите место для постройки или откройте расчистку, чтобы снова увидеть всю загруженную местность в объёме. Настройки дальности прорисовки Minecraft не меняются.

После выгрузки чанка атлас показывает его последнюю известную поверхность. В памяти хранится до 8 192 снимков. При выходе из мира история очищается. Неизведанные участки остаются пустыми.

Рыцарю нужен подходящий меч, хускарлу — топор. Новый приказ на перемещение отменяет старый маршрут. Если рассчитанный путь заканчивается далеко от цели, на карте остаётся только пунктир направления. По нему нельзя судить о проходимости.

### Размещение зданий в 0.7.1

Если макет нового здания пересекается с другой постройкой, планировщик сдвинет его на ближайший подходящий участок в радиусе 32 блоков на той же высоте. Проверьте новое положение перед подтверждением. Если места нет, в окне ошибки нажмите **«Выбрать другое место»**.

Сервер проверяет границы зданий по X и Z даже при разной высоте. Если участки пересекаются, блок хижины останется в инвентаре. Оба варианта склада Shire теперь можно ставить на открытой воде.

### Патрули и расчистка

После прибытия к точке сбора стражник патрулирует окрестности 60 игровых секунд. Новый приказ заменяет патруль.

1. Откройте **I → Строить → Расчистка участка**. Одним щелчком ЛКМ укажите верхний левый угол. Рамка идёт вправо и вниз.
2. Введите размеры **X** и **Z** от 1 до 16 блоков. По умолчанию выбран участок **10×10**. Клавиша Tab переключает поля.
3. Проверьте [список материалов и диапазон Y](v083-dig.png). Строитель снимает блоки сверху до высоты опоры включительно. Листва не меняет высоту опоры. Кнопка **+** добавляет до семи слоёв ниже неё.
4. По умолчанию включены все доступные материалы. Снимите отметки с тех, которые хотите сохранить. Нажмите **Расчистить**, затем **Подтвердить**.

Строитель убирает листву, брёвна, траву, грунт и обычные горные породы на склоне. Для кроны нужен топор. Жидкости, недоступные и исключённые материалы останавливают работу в своём столбце. Участок не должен пересекать здания. Нижняя граница проходит не глубже 12 блоков под центром колонии и минимум на 32 блока выше дна мира.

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
