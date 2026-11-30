# Бой v2: наборы скиллов по классам (Core 19.11)

Сгенерировано `kb\tools\gen_class_combat.py` из датапака; файл `kb\class_combat.json` правится руками без сборки (сервер читает при старте и по `//aibot reload`).
Плюс правило силы в игре: урон-скилл слабее 45 % (магия) / 30 % (физика) самого сильного своего вида (на текущих уровнях скиллов бота) не используется.
Колонки: **Атаки** — основные одиночные (по силе); **В упор** — быстрые ближние маговские; **Контроль** — замедления, станы, корни, сон, страх, молчание, паралич; **Ослабление** — Surrender, проклятия, вортексы, ДоТ, снятие бафов; **Особое** — удар в спину, обманный, агро, рывки, заряды, тогглы, пет; **Не использует** — устаревшие слабые.

## Вторые профессии

| Класс | Роль | Атаки | В упор | Контроль | Ослабление | Особое | Не использует |
|---|---|---|---|---|---|---|---|
| Gladiator | воин | Triple Sonic Slash, Double Sonic Slash, Fatal Strike, Triple Slash, Sonic Blaster | — | Hammer Crush, Stun Attack | — | заряды: Sonic Focus | Power Strike, Mortal Blow, Power Shot, Power Smash |
| Warlord | воин | Mortal Blow, Power Shot, Power Smash | — | Stun Attack, Shock Stomp | — | — | Power Strike |
| Paladin | танк | Mortal Blow, Power Shot, Drain Health, Holy Strike | — | Shield Stun, Shackle, Mass Shackling | — | агро: Aggression, Aura of Hate, Tribunal | Power Strike |
| DarkAvenger | танк | Mortal Blow, Power Shot, Drain Health | — | Hamstring, Shield Stun, Shackle, Horror | — | агро: Aggression, Aura of Hate, Judgment | Power Strike |
| TreasureHunter | даггер/лучник (по оружию) | Deadly Blow, Critical Blow | — | Stunning Shot | Veil, Sand Bomb, Bleed | в спину: Backstab; рывок: Dash | Power Strike, Mortal Blow, Power Shot |
| Hawkeye | лучник | Double Shot | — | Stunning Shot | Bleed | рывок: Dash | Power Strike, Mortal Blow, Power Shot |
| Sorcerer | маг | Prominence, Aura Bolt, Elemental Assault, Aura Symphony, Inferno | Aura Flare | Slow, Sleep, Curse Fear, Sleeping Cloud | Curse: Weakness, Surrender To Fire, Curse Chaos, Surrender To Wind, Curse: Poison, Decay, Cancellation | — | Vampiric Touch, Aura Burn, Wind Strike, Ice Bolt, Blaze, Energy Bolt |
| Necromancer | маг | Vampiric Claw, Death Spike, Curse Death Link | — | Slow, Sleep, Curse Fear, Silence, Anchor, Mass Slow | Curse: Weakness, Surrender To Fire, Curse Chaos, Curse Discord, Curse Gloom, Curse Disease, Curse: Poison | в бою: Transfer Pain; пет: нежить | Vampiric Touch, Aura Burn, Wind Strike, Ice Bolt, Blaze, Energy Bolt |
| Warlock | саммонер | Blaze, Vampiric Touch, Energy Bolt, Wind Strike | Aura Burn | Slow, Sleep | Curse: Weakness, Surrender To Fire, Curse Chaos, Arcane Disruption, Betray, Curse: Poison | пет: главный (сам только дебафы) | Ice Bolt |
| Bishop | хил | Might of Heaven | — | Dryad Root, Sleep, Trance, Hold Undead | Curse: Weakness, Magical Backfire, Curse: Poison | — | Disrupt Undead, Vampiric Touch, Wind Strike, Ice Bolt |
| Prophet | баффер | Disrupt Undead, Vampiric Touch, Wind Strike | — | Dryad Root, Sleep, Word of Fear | Curse: Weakness, Curse: Poison | — | Ice Bolt |
| TempleKnight | танк | Mortal Blow, Power Shot | — | Entangle, Arrest, Holy Aura | — | агро: Aggression, Aura of Hate, Tribunal; рывок: Sprint | Power Strike |
| Swordsinger | воин | Mortal Blow, Power Shot, Sword Symphony | — | Entangle, Arrest | — | агро: Aggression; рывок: Sprint | Power Strike |
| PlainsWalker | даггер/лучник (по оружию) | Deadly Blow, Blinding Blow | — | Entangle, Stunning Shot | Sand Bomb, Bleed | в спину: Backstab; рывок: Sprint | Power Strike, Mortal Blow, Power Shot |
| SilverRanger | лучник | Double Shot | — | Entangle, Stunning Shot | Bleed | рывок: Sprint | Power Strike, Mortal Blow, Power Shot |
| Spellsinger | маг | Solar Flare, Hydro Blast, Solar Spark, Aura Bolt, Ice Dagger, Elemental Symphony, Aura Symphony, Blizzard | Aura Flare | Frost Bolt, Sleep, Curse Fear, Sleeping Cloud | Curse: Weakness, Wind Shackle, Surrender To Earth, Surrender To Water, Freezing Shackle, Cancellation | — | Aura Burn, Aqua Swirl, Wind Strike, Ice Bolt, Energy Bolt |
| ElementalSummoner | саммонер | Solar Spark, Aqua Swirl, Energy Bolt, Wind Strike | Aura Burn | Sleep | Curse: Weakness, Wind Shackle, Surrender To Earth, Betray | пет: главный (сам только дебафы) | Ice Bolt |
| ElvenElder | хил | Might of Heaven | — | Dryad Root, Sleep, Trance | Curse: Weakness, Wind Shackle | — | Disrupt Undead, Wind Strike, Ice Bolt |
| ShillienKnight | танк | Mortal Blow, Power Shot, Sting, Drain Health, Life Leech | — | Freezing Strike, Arrest, Lightning Strike | Power Break, Hex, Poison | агро: Aggression, Aura of Hate, Judgment | Power Strike |
| Bladedancer | воин | Mortal Blow, Power Shot, Sting, Drain Health | — | Freezing Strike, Arrest | Power Break, Hex, Poison | агро: Aggression | Power Strike |
| AbyssWalker | даггер/лучник (по оружию) | Deadly Blow, Drain Health, Blinding Blow | — | Freezing Strike, Stunning Shot | Power Break, Hex, Veil, Sand Bomb, Poison, Bleed | в спину: Backstab | Power Strike, Mortal Blow, Power Shot, Sting |
| PhantomRanger | лучник | Double Shot, Drain Health | — | Freezing Strike, Stunning Shot | Power Break, Hex, Poison, Bleed | — | Power Strike, Mortal Blow, Power Shot, Sting |
| Spellhowler | маг | Shadow Flare, Vampiric Claw, Hurricane, Death Spike, Curse Death Link, Shadow Spark, Elemental Storm, Aura Symphony, Demon Wind | — | Slow, Sleep, Curse Fear, Silence | Wind Shackle, Surrender To Poison, Curse Chaos, Surrender To Wind, Curse: Poison | — | Vampiric Touch, Aura Burn, Wind Strike, Twister, Ice Bolt |
| PhantomSummoner | саммонер | Shadow Spark, Twister, Vampiric Touch, Wind Strike | Aura Burn | Slow, Sleep | Wind Shackle, Surrender To Poison, Curse Chaos, Betray, Curse: Poison | пет: главный (сам только дебафы) | Ice Bolt |
| ShillienElder | хил | Disrupt Undead, Vampiric Touch, Wind Strike | — | Dryad Root, Sleep | Wind Shackle, Curse: Poison | — | Ice Bolt |
| Destroyer | воин | Crush of Doom, Fatal Strike | — | Hammer Crush, Stun Attack | — | — | Power Strike, Iron Punch, Power Smash |
| Tyrant | воин | Hurricane Assault, Force Blaster, Burning Fist | — | Cripple, Punch of Doom, Soul Breaker, Stunning Fist | — | заряды: Focused Force | Power Strike, Iron Punch |
| Overlord | баффер | Steal Essence | — | Hammer Crush, Stun Attack, Dreaming Spirit, Fear, Seal of Binding, Seal of Slow | Chill Flame, Venom, Frost Flame, Aura Sink | — | Life Drain |
| Warcryer | баффер | Steal Essence | — | Hammer Crush, Stun Attack, Dreaming Spirit, Fear, Seal of Binding, Seal of Slow | Chill Flame, Venom, Frost Flame, Aura Sink, Freezing Flame | — | Life Drain |
| BountyHunter | воин | — | — | Hammer Crush, Stun Attack | — | — | — |
| Warsmith | воин | — | — | Hammer Crush, Stun Attack | — | пет: голем | — |

## Третьи профессии (добавки к второй)

| Класс | Роль | Атаки | В упор | Контроль | Ослабление | Особое | Не использует |
|---|---|---|---|---|---|---|---|
| Duelist | воин | Sonic Rage | — | — | — | — | — |
| Dreadnought | воин | — | — | — | — | — | — |
| PhoenixKnight | танк | — | — | Shield Slam | — | — | — |
| HellKnight | танк | — | — | Shield Slam | Touch of Death | — | — |
| Sagittarius | лучник | Lethal Shot | — | Hamstring Shot | — | — | — |
| Adventurer | даггер/лучник (по оружию) | Lethal Blow | — | — | — | обманный: Bluff | — |
| Archmage | маг | — | — | — | Fire Vortex, Arcane Chaos | — | — |
| Soultaker | маг | — | — | Curse of Doom | Curse of Abyss, Dark Vortex | — | — |
| ArcanaLord | саммонер | — | — | — | — | — | — |
| Cardinal | хил | — | — | — | Cleanse | — | — |
| Hierophant | баффер | — | — | — | Block Shield, Block Wind Walk | — | — |
| Eva'sTemplar | танк | — | — | Shield Bash | — | — | — |
| Swordmuse | воин | — | — | — | — | — | — |
| WindRider | даггер/лучник (по оружию) | Lethal Blow | — | — | — | обманный: Bluff | — |
| MoonlightSentinel | лучник | Lethal Shot, Evade Shot | — | Hamstring Shot | — | — | — |
| MysticMuse | маг | — | — | — | Ice Vortex, Light Vortex, Arcane Chaos | — | — |
| ElementalMaster | саммонер | — | — | — | — | — | — |
| Eva'sSaint | хил | — | — | — | Block Wind Walk | — | — |
| ShillienTemplar | танк | — | — | Shield Bash | Touch of Death | — | — |
| SpectralDancer | воин | — | — | — | — | — | — |
| GhostHunter | даггер/лучник (по оружию) | Lethal Blow | — | — | — | обманный: Bluff | — |
| GhostSentinel | лучник | Lethal Shot, Evade Shot | — | Hamstring Shot | — | — | — |
| StormScreamer | маг | — | — | — | Wind Vortex, Dark Vortex, Arcane Chaos | — | — |
| SpectralMaster | саммонер | — | — | — | — | — | — |
| ShillienSaint | хил | — | — | — | Block Shield | — | — |
| Titan | воин | — | — | Armor Crush | — | — | — |
| GrandKhavatari | воин | Raging Force | — | — | — | — | — |
| Dominator | баффер | — | — | — | — | — | — |
| Doomcryer | баффер | — | — | — | — | — | — |
| FortuneSeeker | воин | — | — | Armor Crush | — | — | — |
| Maestro | воин | — | — | Armor Crush | — | — | — |
