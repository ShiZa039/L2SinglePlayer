# Step 10: server rules of the "living server" (configs + datapack overlay). Safe to run again (idempotent).
#  1. refuses to run while Login/Game server is running;
#  2. configs (server\game\config + repo dist copy): rates x25 (see docs\STATUS.md, server rules), auto-learn skills without books,
#     MaxFreeTeleportLevel = 0 (user 07.11: teleports cost the same at every level - towns free, other places 1000, datapack overlay);
#  3. copies src\datapack\* over server\game\data\ (GM Shop / Class / Event managers, 12 Giran crafters, multisells, event schedules,
#     teleporters\** with the fees of user 07.11 - kb\tools\teleport_fees.py)
#     and kb\*.json to server\game\data\aibots\kb (crafting / gear / travel / supplies data for the NPC scripts and bots);
#     originals that get overwritten are saved once to server\game\data_backup_l2bot\;
#  4. rule C1: Spoil + Sweeper for every class (added to the 9 starting class skill trees, grows with level like the dwarf spoiler);
#  5. events (TvT, CtF, Deathmatch): minimum level 76 -> 40;
#  6. Scroll of Escape (skill 2013): 20 s -> 10 s of casting (user 06.11; bots read it 10 s too, /unstuck stays 20 s);
#  7. buffs last 2 hours (user 06.11): Player.ini EnableModifySkillDuration + SkillDurationList = the 86 class buffs of 20 min
#     (generated from the datapack: A2, positive effects, abnormalTime 1200, learned in a class skill tree) -> 7200 s;
#     user 15.11 (evening): songs (Swordsinger) and dances (Bladedancer) too - 27 of them, Dance of Medusa (a debuff) not -, and every
#     other buff cast on others: Prophecy of Water / Fire / Wind, Chant of Victory, Magnus' Chant, Victories / Emblem / Fist of Pa'agrio,
#     Warrior / Wizard / Assassin / Final Servitor (5 min) -> 7200 s; 125 skills. Not: heals over time, seeds, invincibility
#     (Celestial Shield, Flames of Invincibility, Mystic Immunity), Salvation, short self skills (Ultimate Defense, Dash...);
#  8. bots' life.ini (user 06.11, phase 2b): PkPlayers = any - evil (predator) bots may PK any player, not only the hated ones
#     (DuelPerHour / PvpPerHour are added by the server itself on start); profession prices (user 07.11): players 50 000 /
#     500 000 / 1 000 000 000, bots 50 000 / 100 000 / 5 000 000 (keys a missing file gets from the server with these values);
#  9. admin command //aibot listed in AdminCommands.xml (access 100, no confirmDlg): Mobius auto-adds an unlisted admin command
#     WITH the "Are you sure?" popup - it came after every click in //aibot panel (user 06.11).
# 10. clans (user quizzes 18.11, Core 18.11c): levels 6/7/8 need 15/25/35 members; joining, leaving, creating a clan or an alliance
#     without waiting days; war from 7 members; 2 clans in an alliance at most; reputation x5 (war kill 5, castle defended 3750,
#     ballista 150, hero 5000, academy 950 / 3250, festival 1000, raid ranking x5; a castle taken 5000 - Aden and Goddard 25000 by
#     the bots' code); the clan quests 508 / 509 / 510 x5 come with the datapack overlay (src\datapack\scripts\quests);
# 11. the minor epics (Queen Ant, Core, Orfen, Zaken) and their retinue level 80 (user 18.11: the level only, the strength stays).
# Never touches Database.ini or the DB.
$ErrorActionPreference = 'Continue'
$Root    = Split-Path -Parent $PSScriptRoot
$Chron   = Join-Path $Root 'L2J_Mobius\L2J_Mobius_CT_0_Interlude'
$Server  = Join-Path $Root 'server'
$Data    = Join-Path $Server 'game\data'
$LogFile = Join-Path $PSScriptRoot 'logs\10_server_rules.log'
$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
function Log($m) { Write-Host $m; Add-Content -Path $LogFile -Value $m -Encoding UTF8 }
Set-Content -Path $LogFile -Value "10_server_rules $(Get-Date)" -Encoding UTF8
try {
  # 1. Server must be stopped
  $running = Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object { $_.CommandLine -match 'GameServer\.jar|LoginServer\.jar' }
  if ($running) { throw "Server is running (java pid $($running.ProcessId -join ', ')). Close the Login and Game server windows and run again." }
  if (-not (Test-Path $Data)) { throw "Server data folder not found: $Data" }

  # 2. Configs
  Log "`n== 2. Configs =="
  function Set-Ini($ini, $key, $value) {
    if (-not (Test-Path $ini)) { Log "  not found: $ini"; return }
    $c = [IO.File]::ReadAllText($ini)
    if ($c -notmatch "(?m)^$key\s*=") { throw "key $key not found in $ini (Mobius changed?) - tell Claude." }
    $c2 = [regex]::Replace($c, "(?m)^$key\s*=.*$", "$key = $value")
    if ($c2 -ne $c) { [IO.File]::WriteAllText($ini, $c2, $Utf8NoBom); Log "  $key = $value" } else { Log "  $key already $value" }
  }
  $epic = '6656,1;6657,1;6658,1;6659,1;6660,1;6661,1;6662,1;8191,1'   # epic boss jewels stay x1
  $rates = [ordered]@{
    'RateXp' = '25'; 'RateSp' = '25'; 'RatePartyXp' = '25'; 'RatePartySp' = '25'
    'DeathDropChanceMultiplier' = '3'; 'DeathDropAmountMultiplier' = '2'
    'SpoilDropChanceMultiplier' = '3'; 'SpoilDropAmountMultiplier' = '2'
    'RaidDropChanceMultiplier' = '2'; 'RaidDropAmountMultiplier' = '1'
    'HerbDropChanceMultiplier' = '1'; 'HerbDropAmountMultiplier' = '1'
    'DropAmountMultiplierByItemId' = "57,25;$epic"   # adena x25 (user 30.10: bots need money for gear and shots)
    'DropChanceMultiplierByItemId' = "57,1;$epic"
    'RateDropManor' = '3'
    'QuestItemDropAmountMultiplier' = '3'
    'RateQuestRewardXP' = '2'; 'RateQuestRewardSP' = '2'; 'RateQuestRewardAdena' = '2'; 'RateQuestReward' = '1'   # quest rates x2 (user 30.10)
    'PetXpRate' = '10'
  }
  foreach ($base in (Join-Path $Server 'game\config'), (Join-Path $Chron 'dist\game\config')) {
    if (-not (Test-Path $base)) { continue }
    Log " $base"
    foreach ($k in $rates.Keys) { Set-Ini (Join-Path $base 'Rates.ini') $k $rates[$k] }
    Set-Ini (Join-Path $base 'Player.ini') 'AutoLearnSkills' 'True'              # all class skills on level up / login
    Set-Ini (Join-Path $base 'Player.ini') 'AutoLearnSkillsWithoutItems' 'True'  # spellbooks not needed
    Set-Ini (Join-Path $base 'Player.ini') 'MaxFreeTeleportLevel' '0'            # user 07.11: the fees apply at every level (bots pay them too)
  }

  # 3. Datapack overlay
  Log "`n== 3. Datapack overlay (src\datapack -> server\game\data) =="
  $srcRoot = Join-Path $Root 'src\datapack'
  $bakRoot = Join-Path $Server 'game\data_backup_l2bot'
  $files = Get-ChildItem $srcRoot -Recurse -File
  foreach ($f in $files) {
    $rel = $f.FullName.Substring($srcRoot.Length + 1)
    $dst = Join-Path $Data $rel
    $bak = Join-Path $bakRoot $rel
    if ((Test-Path $dst) -and -not (Test-Path $bak)) {
      New-Item -ItemType Directory -Force -Path (Split-Path $bak) | Out-Null
      Copy-Item $dst $bak -Force; Log "  backup  $rel"
    }
    New-Item -ItemType Directory -Force -Path (Split-Path $dst) | Out-Null
    Copy-Item $f.FullName $dst -Force
  }
  Log "  copied $($files.Count) files"
  # KB used by the town NPC scripts and the bots (crafting.json, gear.json, travel.json, supplies.json, zones...)
  $kbDst = Join-Path $Data 'aibots\kb'
  New-Item -ItemType Directory -Force -Path $kbDst | Out-Null
  $kbFiles = Get-ChildItem (Join-Path $Root 'kb') -Filter *.json -File
  foreach ($f in $kbFiles) { Copy-Item $f.FullName $kbDst -Force }
  Log "  copied $($kbFiles.Count) KB files to $kbDst"

  # 4. Rule C1: Spoil (254) 1-11 + Sweeper (42) for everybody, levels as the dwarf spoiler (Scavenger/Bounty Hunter trees).
  Log "`n== 4. Rule C1: Spoil + Sweeper for all classes =="
  $c1 = "`t`t<!-- AIBOTS C1: Spoil + Sweeper for every class, same progression as the dwarf spoiler -->`r`n" +
        "`t`t<skill skillName=`"Sweeper`" skillId=`"42`" skillLevel=`"1`" getLevel=`"1`" autoGet=`"true`" />`r`n"
  $spoil = @(1,20,28,36,43,49,55,60,64,68,72)
  for ($i = 0; $i -lt $spoil.Count; $i++) {
    $c1 += "`t`t<skill skillName=`"Spoil`" skillId=`"254`" skillLevel=`"$($i+1)`" getLevel=`"$($spoil[$i])`" autoGet=`"true`" />`r`n"
  }
  $trees = Get-ChildItem (Join-Path $Data 'stats\players\skillTrees\StartingClass') -Filter *.xml
  if ($trees.Count -ne 9) { throw "expected 9 starting class skill trees, found $($trees.Count)" }
  foreach ($t in $trees) {
    $x = [IO.File]::ReadAllText($t.FullName)
    if ($x -match 'AIBOTS C1') { Log "  $($t.Name): already present"; continue }
    # Dwarven Fighter already has Spoil 1 / Sweeper at level 10 - replaced by the common block (from level 1).
    $x = [regex]::Replace($x, '(?m)^[ \t]*<skill [^>]*skillId="(254|42)" skillLevel="1"[^>]*/>[ \t]*\r?\n', '')
    $idx = $x.IndexOf('</skillTree>')
    if ($idx -lt 0) { throw "</skillTree> not found in $($t.Name)" }
    $x = $x.Substring(0, $idx).TrimEnd("`t") + $c1 + "`t" + $x.Substring($idx)
    [IO.File]::WriteAllText($t.FullName, $x, $Utf8NoBom)
    Log "  $($t.Name): added"
  }

  # 5. Events: minimum level 76 -> 40 (schedules come from the overlay config.xml files)
  Log "`n== 5. Events =="
  foreach ($ev in 'TeamVsTeam\TvT.java', 'CaptureTheFlag\CtF.java', 'Deathmatch\Deathmatch.java') {
    $file = Join-Path $Data "scripts\custom\events\$ev"
    if (-not (Test-Path $file)) { Log "  not found: $file"; continue }
    $x = [IO.File]::ReadAllText($file)
    $y = [regex]::Replace($x, 'MINIMUM_PARTICIPANT_LEVEL = \d+;', 'MINIMUM_PARTICIPANT_LEVEL = 40; // L2_Bot_Build (was 76)')
    $y = $y.Replace('// L2_Bot_Build (was 76) // L2_Bot_Build (was 76)', '// L2_Bot_Build (was 76)')
    if ($y -ne $x) { [IO.File]::WriteAllText($file, $y, $Utf8NoBom); Log "  $ev : min level 40" } else { Log "  $ev : unchanged" }
  }

  # 6. Scroll of Escape: 10 s instead of 20 s (user 06.11). Only the hitTime of skill 2013 changes.
  Log "`n== 6. Scroll of Escape 10 s =="
  $soe = Join-Path $Data 'stats\skills\02000-02099.xml'
  if (Test-Path $soe) {
    $x = [IO.File]::ReadAllText($soe)
    $y = [regex]::Replace($x, '(<skill id="2013" levels="1" name="Scroll of Escape">(?:(?!</skill>)[\s\S])*?<hitTime>)\d+(</hitTime>)', '${1}10000${2}')
    if ($y -ne $x) { [IO.File]::WriteAllText($soe, $y, $Utf8NoBom); Log "  skill 2013 hitTime = 10000" } else { Log "  skill 2013 already 10000 (or not found)" }
  } else { Log "  not found: $soe" }

  # 7. Buffs 2 hours (user 06.11; songs / dances / prophecies too - user 15.11): the core's own option - no skill XML is touched. Enchanted buffs: +7200 on top of the enchant.
  Log "`n== 7. Buffs 2 hours =="
  $durations = '72,7200;77,7200;86,7200;91,7200;99,7200;112,7200;123,7200;230,7200;264,7200;265,7200;266,7200;267,7200;268,7200;269,7200;270,7200;271,7200;272,7200;273,7200;274,7200;275,7200;276,7200;277,7200;303,7200;304,7200;305,7200;306,7200;307,7200;308,7200;309,7200;310,7200;311,7200;349,7200;363,7200;364,7200;365,7200;366,7200;415,7200;416,7200;1002,7200;1003,7200;1004,7200;1005,7200;1006,7200;1007,7200;1008,7200;1009,7200;1010,7200;1032,7200;1033,7200;1035,7200;1036,7200;1040,7200;1043,7200;1044,7200;1045,7200;1047,7200;1048,7200;1059,7200;1062,7200;1068,7200;1073,7200;1077,7200;1078,7200;1085,7200;1086,7200;1087,7200;1139,7200;1140,7200;1141,7200;1144,7200;1145,7200;1146,7200;1182,7200;1189,7200;1191,7200;1204,7200;1232,7200;1238,7200;1240,7200;1242,7200;1243,7200;1249,7200;1250,7200;1251,7200;1252,7200;1253,7200;1257,7200;1259,7200;1260,7200;1261,7200;1268,7200;1282,7200;1284,7200;1303,7200;1304,7200;1307,7200;1308,7200;1309,7200;1310,7200;1311,7200;1346,7200;1347,7200;1348,7200;1349,7200;1352,7200;1353,7200;1354,7200;1355,7200;1356,7200;1357,7200;1362,7200;1363,7200;1364,7200;1365,7200;1388,7200;1389,7200;1390,7200;1391,7200;1392,7200;1393,7200;1397,7200;1413,7200;1414,7200;1415,7200;1416,7200'
  foreach ($base in (Join-Path $Server 'game\config'), (Join-Path $Chron 'dist\game\config')) {
    $ini = Join-Path $base 'Player.ini'
    if (-not (Test-Path $ini)) { continue }
    Set-Ini $ini 'EnableModifySkillDuration' 'True'
    $c = [IO.File]::ReadAllText($ini)
    if ($c -notmatch '(?m)^SkillDurationList\s*=') { throw "key SkillDurationList not found in $ini (Mobius changed?) - tell Claude." }
    # The value may run over several lines ending with a backslash: all of them are replaced by one line.
    $c2 = [regex]::Replace($c, '(?m)^SkillDurationList\s*=(?:[^\r\n]*\\\r?\n)*[^\r\n]*', ('SkillDurationList = ' + $durations))
    if ($c2 -ne $c) { [IO.File]::WriteAllText($ini, $c2, $Utf8NoBom); Log "  $ini : SkillDurationList = 125 buffs, songs and dances x 7200 s" } else { Log "  $ini : SkillDurationList already set" }
  }

  # 8. life.ini of the bots: PkPlayers = any (the file is written by the server on its first start; missing = defaults, already "any").
  Log "`n== 8. Bots: PK of players =="
  $life = Join-Path $Data 'aibots\life.ini'
  if (Test-Path $life) {
    $c = [IO.File]::ReadAllText($life)
    $c2 = [regex]::Replace($c, '(?m)^PkPlayers\s*=[^\r\n]*', 'PkPlayers = any')
    if ($c2 -ne $c) { [IO.File]::WriteAllText($life, $c2, $Utf8NoBom); Log "  PkPlayers = any" } else { Log "  PkPlayers already any (or not set)" }
    # Profession prices (user 07.11). A key the file does not have yet is added by the server on start with the same value.
    $fees = [ordered]@{ 'ProfessionFee1' = '50000'; 'ProfessionFee2' = '500000'; 'ProfessionFee3' = '1000000000'; 'BotProfessionFee1' = '50000'; 'BotProfessionFee2' = '100000'; 'BotProfessionFee3' = '5000000' }
    $c = [IO.File]::ReadAllText($life)
    $c2 = $c
    foreach ($k in $fees.Keys) { $c2 = [regex]::Replace($c2, "(?m)^$k\s*=[^\r\n]*", "$k = $($fees[$k])") }
    if ($c2 -ne $c) { [IO.File]::WriteAllText($life, $c2, $Utf8NoBom); Log "  profession prices set (players 50000 / 500000 / 1000000000, bots 50000 / 100000 / 5000000)" } else { Log "  profession prices already set (or not in the file yet)" }
  } else { Log "  life.ini not there yet - the server writes it with PkPlayers = any and the profession prices of user 07.11" }

  # 9. //aibot without the confirmation popup (user 06.11): an admin command missing from AdminCommands.xml is auto-added by Mobius
  #    (AdminData.hasAccess) with confirmDlg = true - so every button of //aibot panel asked "Are you sure?".
  Log "`n== 9. Admin command aibot (no confirmation popup) =="
  foreach ($base in (Join-Path $Server 'game\config'), (Join-Path $Chron 'dist\game\config')) {
    $xml = Join-Path $base 'AdminCommands.xml'
    if (-not (Test-Path $xml)) { Log "  not found: $xml"; continue }
    $c = [IO.File]::ReadAllText($xml)
    if ($c -match 'command="aibot"') { Log "  $xml : aibot already listed"; continue }
    $idx = $c.LastIndexOf('</list>')
    if ($idx -lt 0) { throw "</list> not found in $xml (Mobius changed?) - tell Claude." }
    $line = "`t<!-- L2_Bot_Build: AI bots (//aibot panel, recall, roster...), no confirmation popup -->`r`n`t<admin command=`"aibot`" description=`"AI bots: GM panel and commands.`" accessLevel=`"100`" />`r`n"
    $c = $c.Substring(0, $idx) + $line + $c.Substring($idx)
    [IO.File]::WriteAllText($xml, $c, $Utf8NoBom)
    Log "  $xml : aibot added (no confirmDlg)"
  }

  # 10. Clans (user quizzes 18.11): member requirements, no waiting, war / alliance limits, reputation x5.
  Log "`n== 10. Clans =="
  $feature = [ordered]@{
    'ClanLevel6Requirement' = '15'; 'ClanLevel7Requirement' = '25'; 'ClanLevel8Requirement' = '35'
    'TakeCastlePoints' = '5000'; 'CastleDefendedPoints' = '3750'; 'KillBallistaPoints' = '150'; 'HeroPoints' = '5000'
    'CompleteAcademyMinPoints' = '950'; 'CompleteAcademyMaxPoints' = '3250'; 'FestivalOfDarknessWin' = '1000'; 'ReputationScorePerKill' = '5'
    '1stRaidRankingPoints' = '6250'; '2ndRaidRankingPoints' = '4500'; '3rdRaidRankingPoints' = '3500'; '4thRaidRankingPoints' = '3000'; '5thRaidRankingPoints' = '2250'
    '6thRaidRankingPoints' = '1750'; '7thRaidRankingPoints' = '1500'; '8thRaidRankingPoints' = '1000'; '9thRaidRankingPoints' = '750'; '10thRaidRankingPoints' = '500'
    'UpTo50thRaidRankingPoints' = '125'; 'UpTo100thRaidRankingPoints' = '60'
  }
  $player = [ordered]@{
    'DaysBeforeJoinAClan' = '0'; 'DaysBeforeCreateAClan' = '0'; 'DaysBeforeJoinAllyWhenLeaved' = '0'; 'DaysBeforeJoinAllyWhenDismissed' = '0'
    'DaysBeforeAcceptNewClanWhenDismissed' = '0'; 'DaysBeforeCreateNewAllyWhenDissolved' = '0'; 'AltMaxNumOfClansInAlly' = '2'; 'AltClanMembersForWar' = '7'
  }
  foreach ($base in (Join-Path $Server 'game\config'), (Join-Path $Chron 'dist\game\config')) {
    if (-not (Test-Path $base)) { continue }
    Log " $base"
    foreach ($k in $feature.Keys) { Set-Ini (Join-Path $base 'Feature.ini') $k $feature[$k] }
    foreach ($k in $player.Keys) { Set-Ini (Join-Path $base 'Player.ini') $k $player[$k] }
  }

  # 11. The minor epics and their retinue level 80 (user 18.11: only the level - no raid curse for 70-80, the strength stays).
  Log "`n== 11. Minor epics level 80 =="
  $epicIds = @(29001, 29002, 29003, 29004, 29005, 29006, 29007, 29008, 29009, 29010, 29011, 29012, 29013, 29014, 29015, 29016, 29017, 29018, 29022, 29023, 29024, 29026, 29027)
  $npcXml = Join-Path $Data 'stats\npcs\29000-29099.xml'
  if (Test-Path $npcXml) {
    $c = [IO.File]::ReadAllText($npcXml)
    $c2 = $c
    foreach ($id in $epicIds) { $c2 = [regex]::Replace($c2, "(<npc id=`"$id`" level=`")\d+`"", ('${1}' + '80"')) }
    if ($c2 -ne $c) {
      $bak = Join-Path $Server 'game\data_backup_l2bot\stats\npcs\29000-29099.xml'
      if (-not (Test-Path $bak)) { New-Item -ItemType Directory -Force -Path (Split-Path $bak) | Out-Null; Copy-Item $npcXml $bak }
      [IO.File]::WriteAllText($npcXml, $c2, $Utf8NoBom); Log "  $npcXml : $($epicIds.Count) NPC -> level 80"
    } else { Log "  minor epics already level 80" }
  } else { Log "  not found: $npcXml" }

  Log "`nSETUP 10 FINISHED - start the server; GameServer log must contain 'LiveServer: spawned 48 service NPCs' and 'GiranCrafters: spawned 12 crafters'."
} catch {
  Log "`nSETUP 10 FAILED: $($_.Exception.Message)"
}
