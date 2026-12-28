# Module Map — L2SinglePlayer

> Сгенерировано из кода: `python tools/litany/module_map.py`. Руками не править.
> Актуальность — это зелёный `python tools/litany/module_map.py --check` на текущем коммите.
> Колонка «Назначение» — заголовочный комментарий самого файла (обрезан), а не пересказ.

## Области репозитория

| Путь | Файлов | Назначение |
|---|---:|---|
| `src/aibots/*.java` | 249 | модуль AI-ботов (пакет `org.l2jmobius.gameserver.aibots`) |
| `src/aibots/web/*` | 26 | веб-редактор карты дорог (страница, Leaflet) |
| `src/datapack/**/*` | 155 | оверлей датапака: NPC, мультиселлы, телепорты, скрипты |
| `kb/*.json` | 45 | база знаний ботов (генерируется скриптами `kb/tools`) |
| `kb/tools/**/*` | 38 | генераторы базы знаний и метрика прогона |
| `setup/*.ps1` | 48 | шаги установки и сборки (логика) |
| `setup/*.bat` | 47 | запускатели шагов установки |
| `tools/*_test/*` | 292 | харнессы: проверка механик без запуска игры |
| `tools/litany/*` | 11 | чеки слоя литании |
| `llm/*` | 6 | запуск локальных моделей (llama.cpp) |
| `docs/*` | 19 | документация автора: ARCHITECTURE (оглавление), STATUS, спеки |
| `docs/architecture/*` | 136 | разделы архитектуры, один раздел — один файл (номер — адрес) |
| `docs/status/*` | 4 | архив STATUS по месяцам и список незакрытого на решение |
| `docs/dev/*` | 4 | документация для разработчиков, указатель модулей |
| `docs/litany/*` | 8 | слой литании: триаж, долги, эта карта |

## Файлы модуля ботов

Файлов: 249, строк: 196996. Порог крупного файла: 800 строк (правило проекта); выше порога: 61 — помечены `!`.

| Файл | Строк | Назначение (из заголовка файла) |
|---|---:|---|
| `AiAct.java` | 918 `!` | The bot's hands (R5-S): NPC dialogs as a player's click (hook H5), equip / use items / skills / attack / pickup / emotes. Body file: calls the Mobius core. R5-S … |
| `AiAfterRes.java` | 543 | User 25.12 (the run of 25.12): what a bot does right after a resurrection. Logic only: no core calls (getters of Player); the actions go through AiBot / AiHunt / AiMove … |
| `AiAgent.java` | 798 | ADR-0095 (owner 21.12: "an agent that helps to solve every problem ... it must really play, not choose a script"): the cloud agent - it is given a work and characters, … |
| `AiAgentEyes.java` | 204 | ADR-0095: what the cloud agent sees and looks up - places, the bag, monsters, the quest as the server keeps it. A body file: getters only. The answers of the looking … |
| `AiAgentFiles.java` | 202 | ADR-0095 (owner quiz 21.12: "reading the sources"): what the cloud agent may read - the scripts of the quests and monsters, the datapack, the knowledge base, the core … |
| `AiAgentGm.java` | 101 | ADR-0095: the GM commands of the cloud agent - by the owner in the powers mode, or by the test character of the lab about itself. A body file. The two rights of {@link … |
| `AiAgentGuides.java` | 844 `!` | ADR-0095 (owner quiz 21.12: "a test character finds the way, a live bot walks it honestly, the others get it after my approval"): what the cloud agent has found out - … |
| `AiAgentQuests.java` | 405 | ADR-0095 (owner quiz 21.12: "a test character first, then a live one"; "for the others - after my approval"): the quests no bot passes - the agent takes a test character … |
| `AiAgentRaid.java` | 496 | ADR-0095 (owner 21.12: "take the nine of the group at once and kill the raid boss, then write how to do it"): the commander of a raid and the rules of a fight with a … |
| `AiAgentRun.java` | 896 `!` | ADR-0095 (owner 21.12: "do not give it 11 actions, untie its hands"; quiz 21.12: "commands without code"): the body of the cloud agent - one character that does a line … |
| `AiApproach.java` | 204 | ADR-0123 (user 25.12: "the first line as before, but once they answer each other - let them come up to 300, so that one sees who talks to whom"; after the first run: … |
| `AiAssist.java` | 663 | ADR-0089 (owner report and quiz 20.12): the assist of a live leader is a mode that his words switch on and off; a player in his target is never struck through the … |
| `AiBag.java` | 790 | Core 28.11b (user quiz 28.11, after the craft lab of 28.11: "spellbooks to the NPC; life stones into the own weapon, try to catch a useful skill, the extra ones to the … |
| `AiBanter.java` | 709 | Banter of the companions (ADR-0038, section 3; owner quiz 09.12: "once in 3-6 minutes, the player's line is more important"): the companions of a live player, his … |
| `AiBanterTalk.java` | 605 | Banter of the companions (ADR-0038, section 3): the pure part of the family AiBanter - the numbers of the rules, who may speak, the topics, the quarrel by the tempers, … |
| `AiBazaar.java` | 2608 `!` | Core 15.11e - the Market (user 15.11: "let's make an NPC Market where the bots put their offers to buy and to sell, and the player and the bots look at them and buy … |
| `AiBazaarBoard.java` | 2776 `!` | Core 15.11e - the Market on the Community Board. Core 15.11g - the pages made again after the user's mockup (docs\market_mockup.html, 15.11 late evening: "look how awful … |
| `AiBazaarBot.java` | 2065 `!` | Core 15.11e - a bot on the Market (user 15.11: "I don't like them wasting time sitting in stores; they can trade in the chat, buying and selling now and then; several … |
| `AiBehavior.java` | 649 | Behaviour skills (Core 06.11b, user): "New AI skill: pull mobs - hit monsters within 1000 of me, not by assist, and bring them to me one by one" - the model turns the … |
| `AiBot.java` | 3542 `!` | This file is the bot "body": the only place (together with AiSocial) that talks to the Mobius core API. Every core call used here is listed in docs/STATUS.md -> … |
| `AiBotManager.java` | 3836 `!` | Entry point of the bot system: registry, admin command //aibot, event listeners, restore after restart. Bot registry and control. &lt;ul> &lt;li>Started from GameServer (one … |
| `AiBrain.java` | 1929 `!` | Decisions without side effects: which profession to take, gear scores, the town trip (supplies, gear, crafts). Zones and ways live in AiRoutes (R1). No Mobius core API … |
| `AiBuffs.java` | 6277 `!` | Phase 2 (user 06.11): the buff market. Decision file - getters of the core and body methods of the module only (casts go through {@link AiCombat#castBuff}, money through … |
| `AiBuffsWhy.java` | 154 | ADR-0086 (owner quiz 19.12, "I shout and shout and they do not react"): no bot can answer a live player's buff shout - one bot tells him in private why. Logic only: no … |
| `AiCareer.java` | 777 | Calling and career of a bot: target profession, long goals with progress, and the strategy the LLM picks from real options. Reads the bot's Player state (getters only), … |
| `AiChronicle.java` | 684 | The world canon (kb\world_lore.json) and the endless world chronicle written by the LLM (data\aibots\chronicle.json). No Mobius core API here. One story for the whole … |
| `AiClan.java` | 1959 `!` | Core 18.11c (clans, user quizzes 18.11): the clans of the bots - their state (character, officers, merits, discontent, the treasury's goal, loans, the log), the clans … |
| `AiClanBoard.java` | 549 | Core 18.11c (user quiz 18.11): the clan pages of the board - for players (Alt+B: top PvP, top PK, clans, castles) and the GM's "Clans" tab (treasury, goal, officers, … |
| `AiClanBring.java` | 358 | ADR-0088 (package P2 of docs\craft_spec_2026-12-19.md, owner quizzes 19.12 "a live player stands in the common queue" and 20.12 "an officer brings it by trade"): a chief … |
| `AiClanCore.java` | 1314 `!` | Core 18.11c (clans): every Mobius call of the clan system in one body file - creation, members, ranks, the clan warehouse, clan levels and clan skills, titles, crests, … |
| `AiClanDuty.java` | 282 | Core 18.11c (clans): a clan duty of one bot - go to a person (a war enemy, an offender, the victim of pressure, a clanmate who called for help) anywhere in the world and … |
| `AiClanFund.java` | 363 | ADR-0088 (package P2 of docs\craft_spec_2026-12-19.md): the clan's treasury dresses its members by the queue - a D piece of a town merchant, the clan's own: worn and … |
| `AiClanHall.java` | 351 | Core 18.11c, stage 6 (user quiz 18.11: auction + rent): bot clans of level 2+ save for a clan hall, bid at the core's auction (the bid comes from the clan warehouse - … |
| `AiClanLife.java` | 764 | Core 18.11c (clans, user quizzes 18.11): the clan in a bot's own day - its share into the treasury, gear for clanmates (gift or "to wear until you get your own"), loans, … |
| `AiClanNames.java` | 244 | Core 18.11c (user quiz 18.11: "English names in the spirit of the lore"): clan names, mottos (Russian) and titles. Data only. Names of the bots' clans: an English word … |
| `AiClanNeeds.java` | 333 | ADR-0088 (package P2 of docs\craft_spec_2026-12-19.md, owner quizzes 19.12 and 20.12): the clan's book of needs and the dressing queue - the rules. No core calls: class … |
| `AiClanRecruit.java` | 1100 `!` | Core 18.11c, stage 2 (user 17.11 / 18.11): who joins whom - a clanless bot asking a clan, a live player inviting a bot (weight + talk + a 10 % trial), recruiters … |
| `AiClanStock.java` | 656 | ADR-0088 (package P2 of docs\craft_spec_2026-12-19.md, owner quizzes 19.12 and 20.12): the clan warehouse as the common stock - pieces, recipes and materials by the book … |
| `AiClanTalk.java` | 566 | Core 18.11c (user quiz 18.11 "a live clan chat"): the clan and alliance chat of the bots - lines on events (a new member, a goal, a skill, a vote, a war), idle talk of … |
| `AiClanTrial.java` | 795 | Core 10.12 (owner quiz 10.12): a live player joins any bot clan after a trial - 30 kills of members of the clans at mutual war with it, or a fight with its leader on the … |
| `AiClanTrialWords.java` | 227 | Core 10.12 (owner quiz 10.12): the words of the clan trial (AiClanTrial) - what a live player's line asks (a trial of the clan, to be taken into the clan, the answer to … |
| `AiClanWar.java` | 1339 `!` | Core 18.11c, stages 3-4 (user quizzes 18.11): clan wars (grievances, votes, the fight on sight, help, hunters in exceptional cases, the count and boasting), peace talks … |
| `AiClassMix.java` | 233 | ADR-0108 (owner quiz 24.12): which profession a new bot of //aibot roster and //aibot dynamic grows into - by the shares of the role groups in life.ini Mix* (the … |
| `AiClosedPlace.java` | 279 | ADR-0091 (run 21.12: 89 of 701 bots stood in places no walk leads out of and planned that walk every 3 s - a third of the server's CPU): the way out of a closed place - … |
| `AiCloud.java` | 790 | Companion (09.12, ADR-0037 section 6): the cloud lane - one synchronous request to a cloud model (kind anthropic or openai), its readiness, the key and the strong model. … |
| `AiCloudKey.java` | 279 | Companion (09.12, ADR-0037 section 6): the key of the cloud model, encrypted by Windows for the current user (DPAPI). No Mobius core API here (JDK only). The key of the … |
| `AiCloudSchema.java` | 328 | Companion (09.12, ADR-0037 section 6): the schema side of the cloud lane - the schema cleaned for the cloud, the answer checked by the code against the original schema, … |
| `AiCloudSettings.java` | 544 | Companion (09.12, ADR-0037 section 6): the settings of the cloud lane - the Cloud* keys of life.ini (AiLife reads the file and hands them here), their checks, and the … |
| `AiCloudUsage.java` | 562 | Companion (09.12, ADR-0037 section 6): the money side of the cloud lane - the usage file, the limits of tokens and dollars, the prices, the pauses after errors, the last … |
| `AiCoach.java` | 628 | R4-fix2b: the bot's own analysis of its failures (deaths and escapes) and what it changes because of them. Decisions only: no core calls (the facts come from AiHunt, the … |
| `AiCombat.java` | 2397 `!` | Fights with players like a player: fight back, call friends, help friends, heal allies, debuffs and skills, sometimes PK, hunt red names. Calls the Mobius core (body … |
| `AiCompanion.java` | 798 | Companions (09.12, owner quiz; ADR-0036, ADR-0037): the facade - who serves whom, the code phrases (service and modes), the hooks the other files of the module call. The … |
| `AiCompanionBody.java` | 403 | Companion (09.12, owner quiz): the body of the player's companion - the character is created / spawned as a usual bot, its level follows its owner's (never down, every … |
| `AiCompanionCall.java` | 794 | Companion (09.12, owner quiz rounds 2-3): coming to the call - to the owner (a player) or back to a fixed spot (the waiting spot). Close by she walks; far away, in a … |
| `AiCompanionFit.java` | 358 | ADR-0090 (owner report and quiz 20.12, round 2): the companion Claude fits every owner - his level (down too) and a class that complements his, or the class he asked for … |
| `AiCompanionKit.java` | 619 | ADR-0089 (owner report and quiz 20.12: "she stands in Giran at level 1; called by a player - then she takes the level, the profession and the equipment of the player's … |
| `AiCompanionOrders.java` | 494 | Companions (ADR-0039): the owner's orders answered by code, before the model - the quick order of a power («Призови 5 волков», «Сотвори мне Sword of Miracles»: {@link … |
| `AiCompanionService.java` | 800 | Companions (ADR-0037, section 3): the run of every companion (memory only - the call, the buffer trip, the jump limiter, the owner's absence, the clocks of the tick, the … |
| `AiCompanionState.java` | 523 | Companions (ADR-0037, section 4): the state file {@code data\aibots\companion.json}, {@code "format": 2} - the flag {@code cloud} and an array of records, one per … |
| `AiCompanionWords.java` | 191 | Companions (ADR-0036, ADR-0037): the words - the code phrases with their roots and their match (service, release, the modes of powers and of the cloud, the strong cloud … |
| `AiConflict.java` | 620 | Core 30.11 (user quiz 30.11; bug report 29.11 item 5): is a conflict with other players worth going on. Decision file - getters of the core and World.getPlayer only; the … |
| `AiConsole.java` | 799 | Companion (09.12, ADR-0037 section 3, the second note, item 1): the console of the settings page "AI and companions" (ai.html) - the paths /api/ai/* of the map editor's … |
| `AiConsoleSigns.java` | 132 | ADR-0086 (owner quiz 19.12): the path POST /api/ai/signs/open of the settings page (settings.html, the tab "server") - the button "open the Seven Signs registration" - … |
| `AiConsoleTraders.java` | 153 | T2 (owner quiz 14.12): the path POST /api/ai/traders of the settings page (settings.html, the tab "Traders") - the goods of the Luxury Shop while the GM shop is closed. … |
| `AiCraft.java` | 1229 `!` | Core 14.11 (user 14.11: "What did I add the crafters in Giran for? Let them craft the sets their profession needs and the weapons. Add every level and colour of SA to … |
| `AiCraftChain.java` | 603 | Core 06.12c (owner quiz 06.12: "a little less selling of the resources, a little more crafting"): what a craft is made of and where the bot gets it - the whole tree of … |
| `AiCraftGrade.java` | 550 | G1b (owner 14.12: "the D and C grade must craft too"): the phase of the bot's craft goal - which grade it crafts now for the armor, the weapon and the jewels, the set it … |
| `AiCraftLab.java` | 1252 `!` | Core 26.11b (user quiz 26.11: "how do we debug the craft quickly - B, A, S by level, trading the surplus; a server hour and every check is ready"): the craft lab - one … |
| `AiCrest.java` | 1004 `!` | Core 18.11c (user 18.11 "crests and mottos"): a clan crest drawn from the clan's name and nature. Core 18.11d (user quiz 18.11 #2: "draw the crests exactly in the format … |
| `AiCrystal.java` | 576 | ADR-0101, ADR-0103 (owner quiz 24.12): what the bots break into crystals by themselves - only the pieces of the owner's list. The list is edited on the page … |
| `AiCrystalAsk.java` | 152 | ADR-0103 (owner quiz 24.12: "if the owner has no better weapon by grade or by strength - ask again whether he really wants to break this piece, there is no spare; and … |
| `AiCrystalDeal.java` | 867 `!` | ADR-0101 (owner quiz 23.12: "by order - the bots and the player"): the orders to a crystallizer bot (the Artisan line - Crystallize 248). A bot hands its piece of the … |
| `AiCursed.java` | 1097 `!` | Core 04.12 (user quiz 04.12): the cursed weapons (Demonic Sword Zariche, Blood Sword Akamanah) - their holder, the hunt on him, the sword on the ground. Body: core calls … |
| `AiData.java` | 1413 `!` | Data access for the bot module: a dependency-free JSON reader (server\libs has no JSON library) and the KB parts used at runtime (kb\*.json, generated from the datapack … |
| `AiDeathMemory.java` | 480 | User 25.12 (the run of 25.12): what a bot remembers about the monsters that killed it and where. Logic only: no core calls (getters of Player); what it does after a … |
| `AiDebugLog.java` | 438 | Detailed debug log of the bots (separate file, switchable). No Mobius core API here: callers pass ready strings. Debug journal of everything the bots do: state every … |
| `AiDirector.java` | 147 | ADR-0097 (owner quiz 22.12: "a live creator, a director - whatever I ask, she can do"): the director - the owner's request to his companion in the powers mode goes to … |
| `AiDisputed.java` | 444 | Core 07.12 (user quiz 07.12): disputed traps and dead ends - written while the world was sick (AiWorldHealth), kept apart for the user. No Mobius core API here: the … |
| `AiDoorPacket.java` | 126 | Core 27.11d (user 27.11: "no attack animation on the gates - for people, bots and machines"; quiz 27.11: "the core hook H13"): the gates go to the client as gates … |
| `AiDossier.java` | 793 | Core 18.11 «живые разговоры» (квиз 18.11: «я пишу основу», «вспоминают по кускам», «часть ботов — родня», «тайна — только близким», «цель — перевес, а не приказ», … |
| `AiDungeonLab.java` | 971 `!` | ADR-0143 (owner quiz 25.12): the dungeon lab - test characters for the catacombs and necropolises, made and led only by the buttons of its page (nothing starts by … |
| `AiDungeonLabApi.java` | 612 | ADR-0143 (owner quiz 25.12): the doors of the dungeon lab - the paths of its page (and of Claude, who reads the timeline and leads the bots over the same paths from the … |
| `AiDungeonLabDrive.java` | 808 `!` | ADR-0143 (owner quiz 25.12): what a bot of the dungeon lab does - stands, obeys commands given by hand (Claude or the owner), hunts a room, clears room after room, pulls … |
| `AiDungeonLabLog.java` | 223 | ADR-0143 (owner quiz 25.12: "a full log of every lab bot in the browser in real time ... but do not trust the log alone"): the timeline of the dungeon lab - what a bot … |
| `AiDungeonLabOwner.java` | 198 | ADR-0143 (owner quiz 25.12): the owner's side of the dungeon lab - the live GM: the showcase mode (monsters do not see him), a room where he stands, "take me there", his … |
| `AiDungeonLabState.java` | 802 `!` | ADR-0143 (owner quiz 25.12): the state of the dungeon lab - its bots, their groups and behaviours, the rooms the owner showed, his instructions. Two files: … |
| `AiDynamic.java` | 598 | //aibot dynamic: new bots come into the world gradually by a plan that survives a restart (owner quiz 14.12 evening). The plan of {@code //aibot dynamic &lt;total> &lt;max per … |
| `AiEcho.java` | 158 | ADR-0090: the echo guard of a bot's memory and the plain line of an outcome (logic, JDK only). &lt;p> Run 20.12: every note of the companion about her owner was one phrase … |
| `AiEconomy.java` | 389 | ADR-0085 (owner quiz 19.12, package P6 of docs\craft_spec_2026-12-19.md): the meter of the economy - one ECONOMY line in debug.log every 10 minutes: how the bots of … |
| `AiEnchant.java` | 766 | Core 28.11b (user quiz 28.11): "enchant the weapon up to +6 when a scroll comes; the armor and the jewels to +6 too, not more. A burnt weapon - buy one, ask for another, … |
| `AiEnchantLadder.java` | 165 | A3 (owner quiz 14.12 evening): "the weapon up to +16, the armor and the jewels up to +10; up to +3 at once, for everything. Above +3 - only with the same item (the same … |
| `AiEnchantSpare.java` | 195 | A3 (owner quiz 14.12 evening): the enchant spare - "he has one more goal: craft or buy the same item and enchant it to the needed level". Moved out of AiEnchant (file … |
| `AiErrand.java` | 678 | One commanded errand with arguments (buy an item, warehouse, walk to an NPC / town / player), executed tick by tick. Uses only AiBot / AiSocial / AiBrain / AiData / AiKb … |
| `AiFarm.java` | 676 | 14.12 (owner quiz 14.12: "the D and C grade craft too, and they go to spoil or knock out the recipes and the pieces they need"): the farm session - an hour on the … |
| `AiFarmAsk.java` | 682 | 14.12 (owner quiz 14.12: "if it can no longer spoil, knock out or quest the item at its level - it does not come back to it, it asks someone of a more fitting level (for … |
| `AiFatMobs.java` | 180 | ADR-0116 (user 25.12: "is there a way to give the bots a priority on the x2-x4 monsters in general, when they are fighters and hold no bow", "not to stand in groups on … |
| `AiFestival.java` | 631 | Core 19.11b (user 19.11 quiz: "the Festival of Darkness in this block - the bot parties gather themselves, their own level, the fee in stones, a live player may be … |
| `AiFeud.java` | 457 | Core 04.12 (user quiz 04.12, round 3-4: "the fights over a place became too blunt"): the rounds of a fight over a place, the fallen the end of the feud (the fallen … |
| `AiFeudMuster.java` | 425 | Core 04.12 (user quiz 04.12, round 3: "killed by a group - first it calls its party, they buff and fly together to kill that group"): the fallen of a fight over a place … |
| `AiFirstSet.java` | 150 | ADR-0112 (the user of a participant 25.12: "all the healers, buffers and mages must wear the Devotion set before a D set, whatever way the D set comes"): the first armor … |
| `AiFrail.java` | 736 | ADR-0117 (owner 25.12): the vulnerable supports - Cleric, Bishop, Cardinal, Prophet, Hierophant, Elven Oracle, Elven Elder, Eva's Saint, Shillien Oracle, Shillien Elder, … |
| `AiGearDeal.java` | 987 `!` | G1b (owner 14.12: "depending on the GM shop on or off they craft the gear or buy it in the GM shop; some D / C sets are sold by the NPCs; when the GM shop has no such … |
| `AiGearGift.java` | 347 | Core 27.11j (user 27.11 20:00 + quiz round 10, "once, every bot 61+ now"): the siege test needs the attackers strong - every bot of the server at level 61-75 gets the A … |
| `AiGmShop.java` | 183 | G1a (owner 14.12): the switch of the GM shop - life.ini GmShop (true / false, default true). Off - the whole GM shop is closed, for the bots and for the live players: … |
| `AiGmShopBody.java` | 160 | G1a (owner 14.12): the GM shop in the world by life.ini GmShop. Closed - every NPC of the GM shop leaves the world (its place is remembered by AiGmShop), every live … |
| `AiGoalRoads.java` | 657 | E10 (piercing a road to every goal): the goal roads - checked walking roads from a node of the road graph to a quest NPC, a quest hunting spot or a raid boss … |
| `AiGoalRoadsFile.java` | 416 | E10 (piercing a road to every goal): the files of the goal roads - kb\goal_roads.json (offline tool, in git; on the server in data\aibots\kb; read only) and … |
| `AiGoalRoadsPierce.java` | 793 | E10, step 5 (piercing a road to every goal - by the server): the goals the bots could not reach and that have no goal road are queued (in memory); one low-priority … |
| `AiGoals.java` | 1860 `!` | What the bot is doing right now: behaviour mode + a short plan of commanded steps. Uses only AiBot primitives. Behaviour of one bot. &lt;ul> &lt;li>&lt;b>Mode&lt;/b> - standing … |
| `AiGroup.java` | 2550 `!` | Phase 2 (user 06.11): from level {@value #MIN_LEVEL} bots group up by themselves. Decision file - getters of the core and body methods of the module only (party changes … |
| `AiHands.java` | 786 | ADR-0093 (owner 21.12: "I do not want a script for her, I want the neural net itself to do whatever I ask"; "if there is no fitting action, may she look herself how to … |
| `AiHandsBody.java` | 422 | ADR-0093 (owner 21.12: "I want the neural net itself to do whatever I ask"): the body of AiHands - what a bot sees around it and the simple movements of a player's … |
| `AiHotspots.java` | 667 | ADR-0059 (owner quiz 13.12): hot spots of walking - where the bots bounce, freeze, get stuck again or jitter on the spot. A hint on the map for the user (he puts a wall … |
| `AiHunt.java` | 5853 `!` | Bot hunting: zone by level, the way there (road / gatekeeper), hunting spots, monsters of a fitting level, autoplay. Spoil / sweep, newbie buffs and level-ups are … |
| `AiHuntPick.java` | 399 | ADR-0108 (owner quiz 24.12: "every bot near runs at the same monster"; "a free one, by chance out of the fitting ones, not always the nearest"; "some may assist, the … |
| `AiHuntSkills.java` | 733 | ADR-0132 (user 26.12): the skills of the hunt - fighters only strike, mages cast the main nuke, the over-hit blow is kept for the end. Body file (CLAUDE.md 2.3): core … |
| `AiIntent.java` | 277 | Core (06.11): "one goal at a time" for a bot. No core calls - only data; AiMove reports every new walking goal, the errands claim the body before they walk. &lt;ul> … |
| `AiJourney.java` | 1536 `!` | World journeys (R5-W): every teleporter of kb\teleports.json + the road graph -> chains of walks, teleports and SoE from any point A to B within the bot's adena. No … |
| `AiKarma.java` | 317 | Core 03.12 (user quiz 03.12): the life of a red name - which monsters wash the karma, no town, potions and shots brought by its own. Logic only: no core calls besides … |
| `AiKb.java` | 1251 `!` | Searchable knowledge base for the LLM tools (kb lookup, item names, who sells what). Pure data: no Mobius core calls. What the bots "know" about the game, built from the … |
| `AiLearned.java` | 912 `!` | What all bots learned about the ways of the world (R4-fix): learned routes, shared bans of unreachable places, dead-end reports. No Mobius core API here: positions come … |
| `AiLearnedJunk.java` | 156 | ADR-0059 (owner quiz 13.12): "potential junk" among the learned routes - a mark for the map editor's filter, computed, never stored. No Mobius core API here: the … |
| `AiLearnedProblems.java` | 194 | Dead ends of the bots (R4-fix U3): data\aibots\route_problems.json - moved out of AiLearned by the file size limit (ADR-0059). No Mobius core API here: the module's data … |
| `AiLegacy.java` | 475 | N1c: the memory of past generations. When the bots are wiped ({@code //aibot wipe confirm}) each one becomes an {@link Ancestor} in {@code data/aibots/legacy.json}: who … |
| `AiLife.java` | 1745 `!` | The background "life" of the bots: biographies, memories of conversations, chronicle chapters, legends, career strategy and spontaneous talks - one low-priority LLM job … |
| `AiLimits.java` | 757 | Core 26.11c (user quiz 26.11 "свои": "if a Destroyer asks to be drained under the limits - that is the exception; bots drain a Destroyer who asks too, a bot or a human; … |
| `AiLlm.java` | 2316 `!` | Talk to the local llama.cpp servers (llm\start_llm.bat): chat model on :8080, background model on :8081 (R4-fix). No Mobius core API here. Chat replies through the local … |
| `AiLlmSlots.java` | 199 | The slots of the chat llama-server (llm\run_4b.bat, llm\slots_4b.txt) and the rule of its second slot (owner quiz 14.12 evening). No Mobius core API here (JDK and the … |
| `AiLoot.java` | 676 | ADR-0129 (user quiz 25.12): the fast hunt - from a dead monster to its drop and to the next monster without waiting for a tick. Body: core calls allowed (World, Item, … |
| `AiLootRules.java` | 249 | ADR-0129 (user quiz 25.12): the rules of the fast hunt - what a bot does the moment its monster is dead: the next monster or the drop, who of a party picks up what, how … |
| `AiLore.java` | 664 | Game knowledge beyond the datapack: slang dictionary, client encyclopedia, quest journal, skill descriptions, class guides. Pure data: no Mobius core calls. What a … |
| `AiMana.java` | 464 | Core 07.12b (user quiz 07.12): the mana of the mystics - no hits by hand on a hunt, a rest at 15 % MP up to a random 50-70 %, the fight finished by a cast / a mana … |
| `AiManor.java` | 615 | Core 19.11b (user 19.11 quiz "manor"): the castles' manor lives - a castle of a bot lord gets its seeds and its crop purchase from the lord (by character: a greedy one … |
| `AiManorTown.java` | 470 | ADR-0058: the town job of the manor, split out of AiManor by the module's line limit (CLAUDE.md 3.3). Body file (CLAUDE.md 2.3): core calls allowed - manor, items, NPC … |
| `AiMap.java` | 1060 `!` | U4: the route map editor - a small web server inside the game server, on this computer only (127.0.0.1, life.ini MapPort). Part of the bot body: reads the world (bots, … |
| `AiMapApi.java` | 288 | ADR-0059 (iteration 2 of plan 12.12e, section 8): the paths of the new parts of the map editor - the quest journal, the quest lab, the hot spots, the reports of the … |
| `AiMapRank.java` | 548 | The page "Rating" (/api/rank, /api/rank/history, /api/rank/items): all the characters with race and role, the clans, the totals of every day, the things of one character … |
| `AiMapTiles.java` | 325 | U4 (map editor): map tiles drawn from the server geodata - what the bots walk on. Part of the bot body: reads the GeoEngine. Tiles of the map editor (Leaflet, … |
| `AiMapZones.java` | 109 | 11.12 (owner quiz 11.12b): world data for the route map editor - the named areas of the world and the town peace zones. Part of the bot body: reads the live ZoneManager. … |
| `AiMarket.java` | 544 | Core 14.11 (user 14.11: "they can also buy and sell resources among themselves - like the buffs or by a separate mechanic, think what is better and do it"). The 08.11 … |
| `AiMeet.java` | 714 | Two bots meet to hand something over (06.11, user: "Peros agreed to help Iska with adena and just stood waiting; Iska ran to him through aggressive monsters, did not … |
| `AiMemory.java` | 257 | What the bot knows about itself for the chat persona: a journal of recent real events and its current state in words. Reads the bot's Player state (getters only), … |
| `AiMobInfo.java` | 155 | ADR-0108 (owner quiz 24.12, round 3): what a player sees of a monster - its level and the marks [A] / [G] over its name ("Lv 25 [A] [G]"), the window with its drop and … |
| `AiModels.java` | 469 | ADR-0092 (owner 21.12: "give every bot the local model or the cloud one, with a search by the name"; quiz: the talk, the decisions and the help; by a player's word the … |
| `AiMove.java` | 3747 `!` | Bot navigation: walking to a point around obstacles (geodata pathfinding), progress watchdog, "stuck" reports. Part of the bot body: like AiBot and AiSocial it may call … |
| `AiMultisell.java` | 507 | Core 19.11b (user 19.11: "the bots use the Merchant / Blacksmith of Mammon fully - unseal the gear, use everything they offer"): a multisell exchange of a bot the way a … |
| `AiNameMatch.java` | 383 | ADR-0089 (owner report and quiz 20.12): which bots a chat line names - by the exact name, by its sound, by one wrong letter. No core calls: only the JDK. ADR-0089 (owner … |
| `AiNames.java` | 286 | Core 30.11c (bug report 29.11 item 9, user quiz 30.11): names of the bots by their people and sex. Data and logic only - no core calls; whether a name is free is checked … |
| `AiNpcNames.java` | 455 | The name of a creature as the owner says it (ADR-0039): the exact English name, the Russian name by the hand-written dictionary kb\npc_aliases.json, a name heard by ear … |
| `AiOutfit.java` | 768 | Core 08.12 (owner quiz 08.12): the gear plan of a class from the class table of kb\class_gear.json ("class_plan", "sets", "piece_type", "jewels_common", "epic_order"). … |
| `AiOutfitAsk.java` | 193 | Core 08.12 (owner quiz 08.12): the model chooses the kit of a new grade from the code's list - once a grade, before the first part of the pick is bought or worn; an … |
| `AiOutfitFit.java` | 820 `!` | Core 08.12 (owner quiz 08.12): whole armor sets, no "soup" of armor types. The bot wears a FULL set when it has one - the best one by grade (not above the grade of its … |
| `AiPanel.java` | 1593 `!` | In-game GM window for the bots (Core 06.11b, user): the list with teleports and places, and for each bot - inventory (wear, take off, add, delete), quests and steps, … |
| `AiPartyMix.java` | 331 | ADR-0114 (user 25.12: "2 mages and a cleric, 2 mages and a warrior - what for?"): who levels with whom on the hunting spots. The make-up of a party that levels on a … |
| `AiPartyPairs.java` | 330 | ADR-0108 (owner quiz 24.12, round 3: "a party of bots splits into pairs - a tank or a melee one with a mage or an archer, every pair its own monster near the leader; … |
| `AiPartyStats.java` | 313 | ADR-0114 (user 25.12: "the AI must take the data of such parties, look at their kill rate with the same gear and weapons, who is more productive an hour"): what a party … |
| `AiPath.java` | 1560 `!` | Geodata path search without the core's length limit (Core 06.11b, user: "they must always find the way"). Part of the bot body: like AiMove it may call the Mobius core … |
| `AiPersona.java` | 1389 `!` | Who the bot is: character traits, race, calling, a fantasy biography that grows chapter by chapter, relations with every person it met and memories. Saved to … |
| `AiPet.java` | 845 `!` | Core 15.11e (user 15.11: "do the bots use their summons - cats, unicorns, the necromancer his skeleton - do they use shots, buff the pet, buy buffs for it, heal it and … |
| `AiPetBuffs.java` | 994 `!` | Core 07.12b (user quiz 07.12): the main summon of a summoner is always a fighter; the buffer summons (Feline Queen 1331, Unicorn Seraphim 1332) are called only to put … |
| `AiPkDrop.java` | 853 `!` | Core 03.12 (bug report 29.11 item 3, user quiz 03.12): what falls out of a player at his death (a red name's karma drop) - who picks it up, who gets it back, how long it … |
| `AiPkDropRally.java` | 459 | User 25.12 ("a weapon, a ready piece of gear - ask the clanmates, ten of them if need be"): the call for help to take back a dear thing that lies under monsters too … |
| `AiPkDropWeigh.java` | 401 | User 25.12 (run 25.12: Fenril, Elder 51, went back for its things 12 times in 30 minutes and died every time): is it worth going for what fell out at a death. The family … |
| `AiPopular.java` | 402 | ADR-0109 (user 24.12: "Execution Grounds is a popular place on the real servers, I found almost nobody there"): the popular hunting places. The choice of a zone by level … |
| `AiPowers.java` | 785 | Storyteller powers of a companion (ADR-0037, section 7): the catalog kb\powers.json, the cards for the model, the check of the arguments against the KB, the "yes" wait … |
| `AiPowersBody.java` | 742 | Storyteller powers (ADR-0037, section 7), the body: a checked call (AiPowers.Call) is executed by the companion - a GM command handler called directly with her as the … |
| `AiPowersCheck.java` | 739 | Storyteller powers (ADR-0037, section 7): the check of the model's arguments of a power against the KB - items, NPCs, places, classes, counts, who; the words "yes" / … |
| `AiPowersQuick.java` | 305 | Storyteller powers (ADR-0039): the owner's quick order without the model - «Призови 5 волков», «Сотвори мне Sword of Miracles», «prizovi volka» - parsed by the roots … |
| `AiPowersWorld.java` | 566 | Storyteller powers (ADR-0037, section 7), the builtin powers: adena, the buffer's set, teleport, summon / unsummon, remove, kill and kill around (a death without a … |
| `AiPull.java` | 379 | Core 18.11e (user 18.11 quiz): pulls to the camp while part of a bot-led party sits restoring HP / MP. Core 18.11e - pulls to the camp (user 18.11: "part of the party … |
| `AiPuppet.java` | 659 | Animated NPCs, monsters and raid bosses (ADR-0037, section 9; the second note of the architect, item 2): in the mode of powers a live player's "Valar Morghulis" with an … |
| `AiPuppetActs.java` | 304 | Animated NPCs, the acts (ADR-0038, sections 3 and 5): the closed list of what a puppet can do, the answer of the model (a line and an act), its parse, the refusal of an … |
| `AiPuppetBrain.java` | 577 | Animated NPCs (ADR-0037, section 9; the second note of the architect, item 2; ADR-0038, section 5): the brain of a puppet for the time of its service - two heirs of the … |
| `AiPuppetChat.java` | 753 | Animated NPCs, the chat (ADR-0037, section 9; ADR-0038, sections 3 and 5): the lines of the owner to his puppets - "Valar Morghulis" (an epic boss targeted - its … |
| `AiPuppetEpic.java` | 277 | Animated NPCs, the incarnations of the epic bosses (ADR-0038, sections 2-5): "Valar Morghulis" with an epic boss targeted makes its double appear by the owner - an NPC … |
| `AiPuppetScene.java` | 185 | ADR-0097: the actors of the director's scene - the owner's puppets led by the commands of the cloud agent. A body file of the AiPuppet family (called through … |
| `AiPuppetSkills.java` | 567 | Animated NPCs, the skills (ADR-0038, sections 3 and 5): a puppet in a fight casts the skills of its template - a strike on its one target, a heal or a buff on itself; … |
| `AiPuppetTalk.java` | 710 | Animated NPCs (ADR-0037, section 9; the second note of the architect, item 2; ADR-0038, section 5): the words and the rules of a puppet - the commands of the owner by … |
| `AiPvp.java` | 547 | Phase 2b (user 06.11): duels and PvP between the bots and with players - "meeting a man or a bot within talk range, a bot may start a PvP by flag, throw a duel, or, if … |
| `AiQuest.java` | 3257 `!` | Quests and professions (R3): the bot takes quests like a player, walks the NPC dialogs itself, hunts quest monsters, brings the items back, and changes its class at the … |
| `AiQuestLab.java` | 611 | ADR-0059 (plan 12.12e, iteration 2, owner quiz 13.12: "a quick honest bot - the race / class / level the quest needs, the gear and consumables of the level, a teleport … |
| `AiQuestLabCast.java` | 201 | ADR-0059 (plan 12.12e, iteration 2, owner quiz 13.12): the cast of a quest lab's test character - its race, class and level by the quest plan. Logic of the family … |
| `AiQuestLabFile.java` | 408 | ADR-0059 (plan 12.12e, iteration 2, owner quiz 13.12): data\aibots\questlab.json, the page /api/questlab and the GM's status and report of the quest lab. Logic of the … |
| `AiQuestLabRun.java` | 841 `!` | ADR-0059 (plan 12.12e, iteration 2, owner quiz 13.12): the quest lab's matrix - the queue, batches of 10, the 40 minute clock, the verdicts and their codes, the cast of … |
| `AiQuestLog.java` | 603 | ADR-0059 (plan 12.12e, iteration 2): the journal of the live bots' quests - events, counters per quest, data\aibots\quest_log.json, the JSON of the map editor's "Quests" … |
| `AiQuestMates.java` | 921 `!` | Part of the L2 AI bots module. Logic only: no calls of the core besides getters of Player / Party; deeds go through AiBot / AiGroup. ADR-0122 (user 25.12: "let it fight … |
| `AiQuestPlan.java` | 372 | Quest plan data (R3): kb\quest_plan.json (generated by kb\tools\kb_quest_plan.py) - quests by cond and village master class changes. Read-only data, no core calls; the … |
| `AiQuestQueue.java` | 317 | Part of the L2 AI bots module. Logic only: no calls of the core besides getters of Player / Party / Monster; deeds go through AiHunt. ADR-0131 (user 26.12, run 25.12 … |
| `AiQuestWork.java` | 632 | Quest work rules (ADR-0056, owner quiz 12.12): why a quest step is given up and what the bot does instead. Logic only, no core calls: numbers and ids come from AiQuest … |
| `AiRaid.java` | 3878 `!` | Core 18.11c, stage 5 (user quiz 18.11): clan raids on raid bosses - choosing a boss by the squad's levels (the raid curse at +8), a full party (tank, Destroyers, mages, … |
| `AiRaidGather.java` | 780 | ADR-0089 (owner report and quiz 20.12): the gathering of a clan raid - how long it waits and with how many it goes, who is out of the count, the parties at the rally, a … |
| `AiRaidGuards.java` | 435 | ADR-0101 (owner quiz 23.12: "the healers of the guards first, then the most dangerous by damage - a mage or a guard; when the guards respawn, turn from the raid boss to … |
| `AiRaidLab.java` | 575 | Raid lab (owner quiz 27.12): a tool to debug a raid fight by hand - a test copy of any raid boss next to the GM (drop and experience as the real one gives, no respawn), … |
| `AiRaidLabApi.java` | 193 | Raid lab (owner quiz 27.12): the doors of the raid lab - the paths of its page (and of Claude, who writes the fight plans and leads the squad over the same paths from … |
| `AiRaidLabState.java` | 369 | Raid lab (owner quiz 27.12): what the raid lab remembers - the fight plans (steps "who - does what - what must become true - what to do if not") and the rules of raid … |
| `AiRaidReview.java` | 836 `!` | ADR-0091 (owner 21.12: "let them analyse the fight with the raid boss itself, discuss what went wrong and what to improve, not just die and come back"): the record of a … |
| `AiReflex.java` | 1216 `!` | Bot reflexes (R1, split from AiHunt): spoil first / sweep, newbie buffs, level-up (skills, paid profession), auto skills. Part of the bot body (core calls allowed, like … |
| `AiRescue.java` | 664 | Core (06.11, user: "the bot must try to finish a quest, not drop it; when it is stuck the model helps"): the rescue ladder of a stuck quest. 06.11 log: 10 quests given … |
| `AiRevive.java` | 857 `!` | Core 19.11 (user 19.11): a dead bot waits for a resurrection, the allies resurrect it (skill or scroll), resurrection scrolls and the consumables before a siege / a raid … |
| `AiRival.java` | 798 | Core 17.11c (user quiz 17.11): fights over monsters. Decision file - getters of the core; the fight itself goes through AiCombat (engage, heals, debuffs), parties … |
| `AiRouteDebug.java` | 666 | In-game debugger of learned routes (U4a): shows the trails as ground markers for one GM and lets him re-walk a part of a route. Route debugger, {@code //aibot rdbg}. … |
| `AiRouteEdits.java` | 172 | ADR-0059: the new road edits of the map editor - a node moved, a road closed in one direction, the roads cut by walls. Pure functions over the freshly loaded road graph … |
| `AiRoutes.java` | 2703 `!` | Roads and ways (R1): the road graph kb\routes.json (generated from the server geodata by kb\tools\kb_routes.py + RouteGen), walking costs over it, gatekeeper ways, … |
| `AiShotKit.java` | 489 | S (owner quiz 14.12: the GM shop is closed for everybody - "spoil, get the recipe and the parts, craft"; the ready shots are not sold in the Luxury Shop, only crafted): … |
| `AiShots.java` | 374 | Core 15.11 (user 15.11: "soulshots and blessed spiritshots of every grade are free for the bots in the GM shop; the player cannot buy them there - let him buy them from … |
| `AiSiege.java` | 1811 `!` | Core 18.11c, stage 7 (user quiz 18.11): castle sieges every day, one castle in turn (each every 9 days) at life.ini SiegeHour, 2 hours; bot clans register by vote … |
| `AiSiegeClimb.java` | 191 | Core 27.11d (user 27.11 with a screenshot: "the leaders don't find the place to cast and stand under it - they don't go up the stairs; teach them to climb"): a walk by a … |
| `AiSiegeDebug.java` | 921 `!` | Core 18.11e (user 18.11: "I want to debug a siege, both against the NPC and clan against clan - organize it"; quiz: start now, the owner by choice, the sides by choice, … |
| `AiSiegeDefence.java` | 957 `!` | Core 27.11c (user 27.11: "the bots inside run about the hall in chaos, no snipers on the roofs; mages, archers and the long-range supports always keep the distance and … |
| `AiSiegeDoors.java` | 610 | Core 27.11c (user 27.11: "the owner's leader and officers may open and close the doors between the halls - not without need: only when there is no enemy in the next hall … |
| `AiSiegePlan.java` | 1048 `!` | Core 26.11 (user quiz 26.11 "осады"): the plan of a castle for the bots - the way from the attackers' camp to the artifact and the gates on it in order (outer -> inner … |
| `AiSiegePosts.java` | 347 | Core 27.11c (user quiz 27.11 "snipers": "the posts of single characters and of groups set by hand for every castle - for the test sieges; if they prove well chosen, … |
| `AiSiegeSeal.java` | 519 | Core 27.11e (user 27.11 12:11 with screenshots: "they still cannot go up the small stairs to the place of the cast - they stand under the dais; kill the defenders there, … |
| `AiSiegeSmith.java` | 365 | Core 27.11 (user quiz 27.11: "a Warsmith of 76 to every clan, now, fully geared by the guide - and set the LLM to write his biography like the others"; the test siege of … |
| `AiSiegeWar.java` | 4452 `!` | Core 26.11 (user quiz 26.11 "осады", 4 rounds): the siege as a war of squads - parties of up to 9 with roles (tank, healer, buffer, damage) and a command channel under … |
| `AiSigns.java` | 789 | Core 19.11b (user 19.11 quiz "Seven Signs"): the bots live the Seven Signs - every bot of level 20+ registers with a priest (the side by its character, leaning to the … |
| `AiSignsCrew.java` | 546 | ADR-0101 (owner 23.12: "the bots of a fitting level gather a pack themselves - from 5, a healer and a tank for sure; everybody buffed before the entrance; inside they … |
| `AiSignsDungeon.java` | 848 `!` | Core 01.12b (user quiz 01.12, round 3; the architect's note, variant D2): the Seven Signs dungeon outings, out of AiSigns - the roll of a town visit, the profession set … |
| `AiSignsMammon.java` | 364 | ADR-0101 (owner quiz 23.12: "the whole range of the Merchant of Mammon for the bot's plan; the Black Marketeer when it pays, not only when the adena is short"): what a … |
| `AiSignsParty.java` | 644 | 14.12 (owner: "open the catacombs and necropolises to them, and let them go there to farm in groups too"; the architect's note E, the minimal variant): a party of bots … |
| `AiSignsRules.java` | 245 | Core 19.11b (user 19.11 quiz "Seven Signs"): the rules shared by the datapack NPCs (scripts/custom/SevenSignsGuides) and the bots - the 14 dungeons of the Seven Signs … |
| `AiSignsTrade.java` | 665 | Core 19.11b (user 19.11 quiz): what the bots do with the Ancient Adena - in this order: 1) the sealed A armor / jewels unsealed at the Blacksmith of Mammon; 2) enchant … |
| `AiSkills.java` | 517 | Skills as files (R5-S): kb\actions.json (index + cards for the model) and learned skills data\aibots\learned_skills.json. No Mobius core API here. R5-S (ARCHITECTURE … |
| `AiSocial.java` | 3638 `!` | Social actions of bots: chat output, party membership and the economy primitives shared by bots and the town NPCs (Giran crafters, crystallization, NPC buy/sell). Second … |
| `AiSpeech.java` | 487 | Core 17.11d (user quiz 17.11): the bots speak the language of the world, not the players' slang, in the manner of their people and their craft. One place for every line … |
| `AiSpoilRule.java` | 209 | ADR-0108 (owner quiz 24.12): Spoil and Sweeper only for the dwarves - life.ini SpoilDwarvesOnly (true / false, default true), for the bots and for the live players. The … |
| `AiSupply.java` | 930 `!` | Core 05.12 (user quiz 05.12, rounds 1-3): rational restock of the consumables. Nothing is free and nobody has a discount any more - the GM shop sells the consumables at … |
| `AiSupplyShare.java` | 640 | Core 06.12 - the consumables between the bots (Core 05.12, split out of AiSupply on Core 06.12 - the file limit, CLAUDE.md 3.3): a bot short of a consumable asks its … |
| `AiTactics.java` | 977 `!` | Core 19.11 (user 18-19.11 quiz): combat v2 - the skills of the class by use (kb\class_combat.json), no obsolete "newbie" skills, distance and kiting, gap closers, … |
| `AiTacticsFight.java` | 927 `!` | Core 19.11 (user 18-19.11 quiz): combat v2 - the fight tick (positioning, the skill by the role, the party's focus) and the hunting tick. Body file (CLAUDE.md 2.3): core … |
| `AiTacticsKite.java` | 306 | Core 19.11c (user 19.11 quiz, "кайт наше всё"): ranged bots keep the distance by their reach and their speed against the enemy's, step back after every cast / shot, Dash … |
| `AiTacticsOdds.java` | 318 | Core 19.11c (user 19.11 quiz): combat by the guides - will a skill land / hit at all (the core's own formulas), how many tries a fight, the sleeping target nobody hits, … |
| `AiTacticsPlan.java` | 374 | Core 19.11c (user 19.11 quiz: "файл + исполнитель"): the play of each class from the Interlude guides - kb\class_tactics.json (written by kb\tools\gen_class_tactics.py, … |
| `AiTacticsPos.java` | 528 | Core 27.11j (user 27.11 20:00 with two screenshots + quiz round 10, "max range, sight, apart"): in a group PvP fight and in a siege the archers, mages and summoners … |
| `AiTacticsSupport.java` | 426 | Core 19.11c (user 19.11 quiz): healers and buffers in a fight by the guides - to their own and behind a fighter, the one who stood up for them healed, own heal the fast … |
| `AiTemper.java` | 502 | Tempers of companions (ADR-0038, section 3): the library kb\tempers.json, the random pick per "who + owner", the memory of the pick (in memory only), the block for the … |
| `AiTools.java` | 411 | Information tools the LLM may call before answering (kb / shop / status / web) and the check of its plan arguments. Read-only: runs on the LLM worker thread, changes … |
| `AiTraders.java` | 779 | T1 (owner quiz 14.12): the goods of the Luxury Shop of Giran (Trader Alexandria, NPC 30098) while the GM shop is closed - Mana Potion, Greater CP Potion, the crystals D … |
| `AiTranslit.java` | 573 | Translit of a live player into Cyrillic (09.12, ADR-0038 sections 3, 5, 7): the client shows no Cyrillic, a Russian player writes in Latin letters, the local model reads … |
| `AiTrip.java` | 2915 `!` | Town trips of one bot (economy): shops, GM shop, gatekeepers to Giran, market, warehouse, crystallize, craft, private store. Uses only AiBot / AiSocial / AiBrain / … |
| `AiTripGear.java` | 463 | G1b (owner 14.12: "some D / C sets are sold by the NPCs"): the gear of a town trip (AiBrain.TripPlan.gmGear, chosen by AiGearDeal) is bought in the GM shop (the step … |
| `AiTutor.java` | 578 | ADR-0091 (owner quiz 21.12: "a cloud model by an API key that takes the problems apart in real time, makes point changes of the behaviour and teaches the bots; from a … |
| `AiTutorDrive.java` | 657 | ADR-0091 (owner quiz 21.12: "it may take a bot under control when needed, to help and do it right and teach it something; thriftily"): a bot under the control of the … |
| `AiVoice.java` | 726 | Voice (ADR-0037, section 8): the server side of the voice helper (src\voice). Paths in the map editor's web server (127.0.0.1 only; POST with the header X-AiMap - … |
| `AiWalkStyle.java` | 349 | ADR-0108 (owner quiz 24.12): the gait of a bot - its own line along a road, its own turns, short stops, short dashes in a town, its own side of an NPC. Pure functions of … |
| `AiWalls.java` | 387 | ADR-0059 (owner quiz 13.12, answer 5): walls of the map editor - a wall is a road edit of type "wall" on top of the geodata (the geodata itself is never changed). Logic … |
| `AiWeb.java` | 792 | Agent settings (data/aibots/agent.ini) and the quiet web search of the LLM tools, with a local cache. No Mobius core API here. Companion (09.12, ADR-0037): "the elders" … |
| `AiWitness.java` | 311 | Companion (09.12, ADR-0037 section 10): the world notices a miracle. Bots within 300 of the companion who used a power remember it, one of them may say a short line, a … |
| `AiWorldHealth.java` | 237 | Core 07.12 (user quiz 07.12): is the world sick (a deadlock of the core's threads, many bots frozen at once, the server going down)? No Mobius core API here: JDK … |

## Где искать

| Вопрос | Источник |
|---|---|
| Какие файлы вправе вызывать ядро Mobius («тело») | `CLAUDE.md`, раздел 2, правило 3 |
| Крючки в ядре H1… | `setup/09_build_bots.ps1` (функция `Apply-Hook`), раздел 7 архитектуры (`docs/architecture/07-*.md`) |
| Где описан файл модуля, чем он проверяется | `docs/dev/module-index.md` (собирает `tools/dev_docs_test/dev_docs.py`) |
| Проверенные API ядра и ID | `docs/STATUS.md`, разделы «Проверенные API», «Проверенные ID» |
| Что делать дальше | `docs/STATUS.md`, раздел «Следующая сессия» |
| Правила HTML для клиента | `CLAUDE.md`, раздел 4б |
| Решения и долги слоя литании | `docs/litany/README.md`, `docs/litany/ADR-0001-litany-triage.md` |
