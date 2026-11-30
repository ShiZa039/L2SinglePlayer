# Step 17 (2026-11-28): a health report of the bots and the models from the logs - one click, the server may run.
#  Asks: hours back (Enter = 3) and a bot name (Enter = none; with a name all its lines go to a separate file).
#  Reads log\aibots\debug*.log, craftlab.log, siege_*.log, log\java*.log, llm\logs\llm_*.log. Writes log\aibots\report_<time>.txt and opens it.
param([double]$Hours = 0, [string]$Bot = $null)
$ErrorActionPreference = 'Continue'
$Root   = Split-Path -Parent $PSScriptRoot
$LogDir = Join-Path $Root 'server\game\log\aibots'
$JavaDir= Join-Path $Root 'server\game\log'
$LlmDir = Join-Path $Root 'llm\logs'
if ($Hours -le 0) { $h = Read-Host 'Сколько часов назад смотреть (Enter = 3)'; if ($h -match '^[0-9]+([.,][0-9]+)?$') { $Hours = [double]($h.Replace(',', '.')) } else { $Hours = 3 } }
if ($null -eq $Bot -or $Bot -eq '') { $Bot = (Read-Host 'Имя бота для отдельного файла (Enter = без)').Trim() }
$stamp = Get-Date -Format 'yyyyMMdd_HHmm'
$Out   = Join-Path $LogDir "report_$stamp.txt"
$BotOut= Join-Path $LogDir "report_bot_${Bot}_$stamp.txt"
$since = (Get-Date).AddHours(-$Hours).ToString('yyyy-MM-dd HH:mm:ss')
$sb = New-Object System.Text.StringBuilder
function W($s) { [void]$sb.AppendLine($s) }
$TD = 'System.Collections.Generic.Dictionary[string,int]'
function Inc($d, $k) { if ($d.ContainsKey($k)) { $d[$k] = $d[$k] + 1 } else { $d[$k] = 1 } }
function Top($d, $n, $title) { W ''; W "== $title"; if ($d.Count -eq 0) { W '  (нет)'; return }; $d.GetEnumerator() | Sort-Object Value -Descending | Select-Object -First $n | ForEach-Object { W ('  {0,7}  {1}' -f $_.Value, $_.Key) } }
function OpenShared($path) { $fs = New-Object IO.FileStream($path, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite); return New-Object IO.StreamReader($fs, [Text.Encoding]::UTF8) }

$cats = New-Object $TD; $deaths = New-Object $TD; $killers = New-Object $TD; $stuck = New-Object $TD
$life = New-Object $TD; $lifeMs = @{}; $problems = New-Object $TD; $quests = New-Object $TD
$bots = New-Object 'System.Collections.Generic.HashSet[string]'
$notQueued = 0; $echo = 0; $qfull = 0; $llmTimeout = 0; $lines = 0
$re     = New-Object regex '^(\S+ \S+) (\S+)\s+(\S+)\s+\| (.*)$', 'Compiled'
$reLife = New-Object regex '^([A-Z][A-Z ]*[A-Z]).*? -> (answer|NO ANSWER) in (\d+) ms \((.+)\)$', 'Compiled'
$reNum  = New-Object regex '[0-9]+', 'Compiled'
$botW = $null
if ($Bot -ne '') { $botW = New-Object IO.StreamWriter($BotOut, $false, (New-Object Text.UTF8Encoding($true))) }

Write-Host "Читаю debug*.log за $Hours ч..."
$files = Get-ChildItem $LogDir -Filter 'debug*.log' | Where-Object { $_.LastWriteTime -ge (Get-Date).AddHours(-$Hours) } | Sort-Object LastWriteTime
foreach ($f in $files) {
  $sr = OpenShared $f.FullName
  while ($null -ne ($line = $sr.ReadLine())) {
    if ($line.Length -lt 19 -or [string]::CompareOrdinal($line, 0, $since, 0, 19) -lt 0) { continue }
    $m = $re.Match($line); if (-not $m.Success) { continue }
    $lines++
    $cat = $m.Groups[2].Value; $b = $m.Groups[3].Value; $msg = $m.Groups[4].Value
    if ($null -ne $botW -and $b -eq $Bot) { $botW.WriteLine($line) }
    Inc $cats $cat
    if ($cat -eq 'STATE') { [void]$bots.Add($b); continue }
    if ($cat -eq 'DEATH' -and $msg.StartsWith('killed by ')) { Inc $deaths $b; $k = $msg.Substring(10); $i = $k.IndexOf(' at '); if ($i -gt 0) { $k = $k.Substring(0, $i) }; Inc $killers $k }
    elseif ($cat -eq 'STUCK') { Inc $stuck $b }
    elseif ($cat -eq 'LIFE') { $lm = $reLife.Match($msg); if ($lm.Success) { $key = $lm.Groups[1].Value + ' (' + $lm.Groups[4].Value + ')'; if ($lm.Groups[2].Value -eq 'NO ANSWER') { $key = 'NO ANSWER ' + $key }; Inc $life $key; $lifeMs[$key] = [long]$lifeMs[$key] + [long]$lm.Groups[3].Value } }
    elseif ($cat -eq 'COACH' -and $msg.Contains('not queued')) { $notQueued++ }
    elseif ($cat -eq 'LLM') { if ($msg.StartsWith('ECHO')) { $echo++ } elseif ($msg.StartsWith('QUEUE FULL')) { $qfull++ } elseif ($msg.StartsWith('TIMEOUT')) { $llmTimeout++ } }
    elseif ($cat -eq 'QUEST' -and ($msg.Contains('TIMEOUT') -or $msg.Contains('timeout') -or $msg.Contains('dropped') -or $msg.Contains('abandon'))) { $q = $reNum.Replace($msg, '#'); if ($q.Length -gt 100) { $q = $q.Substring(0, 100) }; Inc $quests $q }
    if ($msg.Contains('REFUSED') -or $msg.Contains('ERROR') -or $msg.Contains('Exception') -or $msg.Contains('NO WAY') -or $msg.Contains('FAILED')) { $p = $reNum.Replace($msg, '#'); if ($p.Length -gt 110) { $p = $p.Substring(0, 110) }; Inc $problems ($cat + ' | ' + $p) }
  }
  $sr.Close()
}
if ($null -ne $botW) { $botW.Close() }

# Models (llama-server logs)
$llm = @()
foreach ($name in 'llm_4b.log', 'llm_8b.log') {
  $p = Join-Path $LlmDir $name; if (-not (Test-Path $p)) { continue }
  $sr = OpenShared $p; $n = 0; $pt = 0; $pms = 0.0; $et = 0; $ems = 0.0; $first = $null; $last = $null
  while ($null -ne ($l = $sr.ReadLine())) {
    $l = $l -replace '\x1b\[[0-9;]*m', ''
    if ($l -match '^(\d+)\.(\d+)\.(\d+)\.') { $t = [int]$Matches[1] * 60 + [int]$Matches[2]; if ($null -eq $first) { $first = $t }; $last = $t }
    if ($l -match 'prompt eval time =\s+([\d.]+) ms /\s+(\d+) tokens') { $n++; $pms += [double]$Matches[1]; $pt += [int]$Matches[2] }
    elseif ($l -match '\beval time =\s+([\d.]+) ms /\s+(\d+) tokens') { $ems += [double]$Matches[1]; $et += [int]$Matches[2] }
  }
  $sr.Close()
  $span = [math]::Max(1, $last - $first)
  $llm += ('  {0}: запросов {1} за {2:N1} ч ({3:N0}/ч); чтение {4:N0} т/с, генерация {5:N1} т/с; занята {6:N0} % времени; промпт в среднем {7:N0} ток.' -f $name, $n, ($span / 3600), ($n * 3600 / $span), ($pt / [math]::Max(0.001, $pms / 1000)), ($et / [math]::Max(0.001, $ems / 1000)), (100 * ($pms + $ems) / 1000 / $span), ($pt / [math]::Max(1, $n)))
}

# Java errors
$javaErr = @()
$jf = Get-ChildItem $JavaDir -Filter 'java*.log' -ErrorAction SilentlyContinue | Sort-Object LastWriteTime | Select-Object -Last 1
if ($jf) { $javaErr = Get-Content $jf.FullName -Tail 20000 -ErrorAction SilentlyContinue | Where-Object { $_ -match 'SEVERE|Exception|Error:' } }

# Hints
$perH = [math]::Max(0.1, $Hours)
W "ОТЧЁТ L2 боты  $(Get-Date -Format 'yyyy-MM-dd HH:mm')  за $Hours ч (с $since)"
W "Строк лога: $lines, файлов: $($files.Count), ботов в мире: $($bots.Count)"
W ''
W '== ЧТО НЕ ТАК (подсказки)'
$hint = 0
$noAns = ($life.GetEnumerator() | Where-Object { $_.Key.StartsWith('NO ANSWER') } | Measure-Object Value -Sum).Sum
if ($noAns -gt 0) { W "  ! Модель не ответила $noAns раз - проверь окна моделей (L2 LLM chat 4B / background 8B) и llm\logs."; $hint++ }
if ($llmTimeout -gt 0) { W "  ! Тайм-аутов модели: $llmTimeout - модель не успевает (ЦП / потоки)."; $hint++ }
if ($qfull -gt 0) { W "  ! Очередь модели переполнялась $qfull раз - реплики терялись."; $hint++ }
if (($notQueued / $perH) -gt 30) { W ("  ! Разбор смертей не поставлен {0} раз ({1:N0}/ч) - фон занят; life.ini ChatLaneJobs / ChatJobsPerMinute." -f $notQueued, ($notQueued / $perH)); $hint++ }
$ts = $stuck.GetEnumerator() | Sort-Object Value -Descending | Select-Object -First 1
if ($ts -and ($ts.Value / $perH) -gt 150) { W ("  ! {0} застревает ({1} строк STUCK) - смотри его файл и карту http://127.0.0.1:8787/ (дороги)." -f $ts.Key, $ts.Value); $hint++ }
$td = $deaths.GetEnumerator() | Sort-Object Value -Descending | Select-Object -First 1
if ($td -and ($td.Value / $perH) -gt 6) { W ("  ! {0} умирает {1:N1} раз/ч - зона / шмот / заряды (смотри его файл)." -f $td.Key, ($td.Value / $perH)); $hint++ }
if ($javaErr.Count -gt 0) { W "  ! Ошибки Java: $($javaErr.Count) строк - раздел ниже."; $hint++ }
if ($hint -eq 0) { W '  явных проблем нет' }
W ''
W '== МОДЕЛИ (llm\logs, с запуска моделей)'
$llm | ForEach-Object { W $_ }
W ("  эхо (бот повторил реплику, не сказано): {0}; разбор смертей не поставлен: {1}" -f $echo, $notQueued)
Top $life 20 'Задачи модели (что -> сколько; полоса)'
W '  среднее время:'; $lifeMs.Keys | Sort-Object | ForEach-Object { W ('    {0}: {1:N1} с' -f $_, ($lifeMs[$_] / 1000.0 / [math]::Max(1, $life[$_]))) }
Top $cats 20 'Категории лога'
Top $deaths 10 'Больше всех смертей (бот)'
Top $killers 10 'Кто убивает'
Top $stuck 10 'Больше всех STUCK (бот)'
Top $quests 10 'Квесты: тайм-ауты / брошены'
Top $problems 20 'Отказы и ошибки в логе (цифры заменены на #)'
W ''; W '== Ошибки Java (последние 15)'
if ($javaErr.Count -eq 0) { W '  (нет)' } else { $javaErr | Select-Object -Last 15 | ForEach-Object { W ('  ' + $(if ($_.Length -gt 220) { $_.Substring(0, 220) } else { $_ })) } }

$cl = Join-Path $LogDir 'craftlab.log'
if (Test-Path $cl) {
  $ev = New-Object $TD; $craft = @()
  $sr = OpenShared $cl
  while ($null -ne ($l = $sr.ReadLine())) {
    if ($l.Length -lt 19 -or [string]::CompareOrdinal($l, 0, $since, 0, 19) -lt 0) { continue }
    if ($l -match '^\S+ \S+ \S+ \S+ (?:Lv \d+ )?([A-Z_]{4,})') { Inc $ev $Matches[1]; if ($Matches[1] -like 'CRAFT*' -or $Matches[1] -eq 'WEAR') { $craft += $l } }
  }
  $sr.Close()
  Top $ev 12 'Лаборатория крафта (craftlab.log): события'
  W '  последние крафты:'; $craft | Select-Object -Last 8 | ForEach-Object { W ('    ' + $_) }
}
$sl = Get-ChildItem $LogDir -Filter 'siege_*.log' -ErrorAction SilentlyContinue | Sort-Object LastWriteTime | Select-Object -Last 1
if ($sl) { W ''; W "== Последняя осада: $($sl.Name) (последние 15 строк)"; Get-Content $sl.FullName -Tail 15 | ForEach-Object { W ('  ' + $_) } }
W ''
W '== КАК ЧИНИТЬ САМОМУ'
W '  life.ini (server\game\data\aibots) - частоты ЛЛМ, стратегии, ПК, чаты; применить: //aibot reload (без сборки).'
W '  kb\class_combat.json, kb\class_tactics.json - бой по классам (без сборки, после рестарта).'
W '  Дороги: карта http://127.0.0.1:8787/ ; рейты: setup\16_rates.bat ; лаборатория: //aibot craftlab status | report | end confirm.'
W '  Модели: окна L2 LLM; потоки llm\threads_8b.txt / threads_4b.txt; перезапуск - закрыть окна и llm\start_llm.bat.'
[IO.File]::WriteAllText($Out, $sb.ToString(), (New-Object Text.UTF8Encoding($true)))
Write-Host "Готово: $Out"
if ($null -ne $botW) { Write-Host "Бот ${Bot}: $BotOut" }
Start-Process notepad.exe $Out
if ($null -ne $botW) { Start-Process notepad.exe $BotOut }
