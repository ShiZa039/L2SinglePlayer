## 18zzzzg. Лаборатория подземелий (25.12, ADR-0143)

Тестовые персонажи для катакомб и некрополей, которых создаёт и ведёт только страница `http://127.0.0.1:8787/dlab.html`;
ничего само не запускается. Семья с фасадом: вне неё зовётся только `AiDungeonLab.*` (вход страницы и чата —
`AiDungeonLabApi.handle / heard`).

**Файлы.**
- `AiDungeonLab.java` (тело) — `is`, `init` (чтение записи, пульс 500 мс), `tick` (держит бота вместо его жизни), `onDeath`,
  `create` → `make` (персонаж, класс, уровень, `dress`), `give`, `remove`, `start` (единственное место, где группа становится
  запущенной), `stop`, `reset` («на старт»: воскресить, HP / MP / CP, место, пати), `fact`, `stateJson`, `metaJson`.
- `AiDungeonLabDrive.java` (тело) — `order` / `pump` (ручные команды: `AiAgentRun` с правом `LAB`), `botTick` (раз в 3 с:
  `stand` / `room` / `train`), `groupTick` → `sweep` / `trainTick` (фазы `REST → PULL → BACK → FIGHT`, `DOWN`).
- `AiDungeonLabOwner.java` (тело) — живой ГМ: `gm`, `showcase` + `keep`, `roomHere`, `mobsAround`, `nearestDungeon`, `bring`,
  `placeOf`, `mark`, `say`.
- `AiDungeonLabState.java` (логика) — `Spec` (бот), `Group` (подземелье, старт, режим, комнаты, параметры, тягач), `Room`,
  `Instruction`; пределы `MAX_BOTS` 27, `MAX_GROUPS` 9, `GROUP_SIZE` 9, `MAX_ROOMS` 400; таблица `PARAMS`.
- `AiDungeonLabLog.java` (логика, только JDK) — лента: `add`, `since`, `tail`, `flush`; `KEEP` 30 000, страница 2 000.
- `AiDungeonLabApi.java` (логика) — пути `READS` / `WRITES`, `handle`, мост чата `heard`, слова `word` / `roomWords`.
- Страница `src\aibots\web\dlab.html`, `dlab.js`; ссылка «Катакомбы» в шапке карты.

**Данные.** `data\aibots\dungeon_lab.json` (боты, группы, инструкции; часть мира «учёт»), `data\aibots\dungeon_rooms.json`
(комнаты владельца; «дороги»), `log\aibots\dungeon_lab.log` (лента). Запущенные группы, режим показа и ручные команды —
только в памяти: после перезапуска все стоят.

**Врезки в модуль.**
- `AiBot.tick` — `AiDungeonLab.tick` сразу после `AiAgent.tick`; медленные дела мира и окно припасов бот лаборатории не
  ведёт; `AiBot.onDeath` — `AiDungeonLab.onDeath` раньше ожидания воскрешения.
- `AiHunt` — рычаг комнаты: `labRoom(имя, x, y, z, поводок, строго)`, `labStay`, `labRoomOff`, `labDeath`, фильтр `labOk` в
  `findTarget` и в `autoPlayTarget` (обёртка над `autoPlayPick`); `panicDue` / `panic` молчат при `labStay`; `onDeath` бота
  лаборатории в `AiCoach` не идёт.
- `AiDebugLog.log` — строки бота лаборатории идут в ленту (`INTENT`); `on(who)` для него всегда истина.
- `AiCraftLab.isLab` включает ботов лаборатории; `AiSocial.labApart` — пати лабораторного с рядовым ботом нет;
  `AiSocial.labLine` — шёпот ГМу от имени «Claude».
- `AiBotManager.init` — `AiDungeonLab.init()`; `heard` — мост чата раньше остальных слушателей; `AiMap` — первым в разборе
  путей.
- `AiQuestLab.kitFor(profile, level, grade)` — комплект заданного грейда; `forgetMemory` — для удаления.

**Лента.** Виды: `INTENT` (что бот собирался), `FACT` (что замерено в мире), `MARK` и `OWNER` (слова владельца), `CLAUDE`,
`CMD` (ручные команды и итоги), `SYS` (фазы групп, режим показа). `GET /api/dlab/log?since=N&kinds=…&who=…`;
`/api/dlab/inbox` — только `MARK` и `OWNER` (их ждёт Claude).

**Мост чата** (строка живого ГМа, разбор по исходной строке): `-текст` → `OWNER`; `=текст` → `MARK`; `=room имя | слова`
(«комната», «komnata») → комната на его месте. После знака — буква, цифра или пробел.

**Ручки** (`/api/dlab/…`; запись — только POST с `X-AiMap: 1`): чтение — `state`, `meta`, `log`, `inbox`; запись — `create`,
`remove`, `give`, `regroup`, `group`, `start`, `stop`, `reset`, `showcase`, `room`, `room/delete`, `bring`, `command`, `say`,
`mark`, `owner`, `instruction`, `instruction/settle`.

**Инструменты.** `tools\dungeon_lab\dlab.ps1` — клиент ручек (`-Get`, `-Post`, `-Wait -Since N -Seconds S`: ждать слов
владельца; код 3 — нового нет). `tools\hotswap\run.ps1 -Classes "A,B" | -Classes ALL | -SelfTest` — подмена тел методов в
работающем сервере (Attach API, `Instrumentation.redefineClasses`); новое поле, метод, класс, лямбда — только шаг 09.

**Проверка без игры.** `tools\dungeon_lab_test\run.ps1` (+ `tools\map_page_test\dlab_check.js`),
`tools\hotswap\run.ps1 -SelfTest`.
