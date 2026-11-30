/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Behaviour skills (Core 06.11b, user): "New AI skill: pull mobs - hit monsters within 1000 of me, not by assist, and bring them to
 * me one by one" - the model turns the words into a small program of player actions, every bot can run it.
 * No core calls: getters of Player / Creature only; actions through AiAct, AiMove, AiSocial and AiBot.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Monster;

/**
 * A behaviour skill is a program: steps from the {@link #OPS} vocabulary (find a monster, walk to it, hit it once, walk back to the
 * leader, wait until the monster is on him...), optionally repeated. The model writes it from the player's words (the panel's
 * "New AI skill", {@link #composeRequest}); {@link AiSkills} keeps it for all bots ({@code learned_skills.json}, field
 * {@code program}); {@code do_skill} / the panel runs it ({@link Run}, ticked by AiGoals in mode BEHAVIOR). The code checks every
 * step (known op, sane numbers), the game checks every action (the same calls as a player's client).
 */
final class AiBehavior
{
	/** Ops and their arguments - this text is the model's vocabulary (kept short: the 4B model reads it whole). */
	static final Map<String, String> OPS = new LinkedHashMap<>();
	static
	{
		OPS.put("find_mob", "найти моба: around = me|leader (вокруг кого), radius (100-3000), filter = free (ни с кем не дерётся) | any | aggressive | attacking_leader (бьёт лидера) | attacking_me, name (часть имени моба или пусто). Найденный - это mob");
		OPS.put("find_player", "найти игрока: name (ник; пусто = ближайший другой игрок), radius (100-3000). Найденный - это target");
		OPS.put("go", "подойти: to = mob|leader|target, arrive (50-2000, на каком расстоянии остановиться)");
		OPS.put("hit", "ударить один раз, чтобы моб/игрок обратил внимание (агр): to = mob|target");
		OPS.put("attack", "бить до смерти: to = mob|target, sec (сколько максимум бить, 5-300)");
		OPS.put("wait", "ждать: sec (1-120), until = none | mob_dead | mob_on_leader (моб переключился на лидера) | mob_on_me | near_leader");
		OPS.put("assist", "помогать лидеру: бить того, кого бьёт он, sec (0 = пока не скажут иначе - тогда это последний шаг)");
		OPS.put("follow", "идти за лидером, не драться: sec (0 = пока не скажут иначе - последний шаг)");
		OPS.put("say", "сказать: texts = 1-3 варианта фразы (подставляются {leader}, {target}, {mob}), channel = near|shout|whisper|party, to = leader|target (для whisper)");
		OPS.put("emote", "эмоция: name = hello|bow|yes|no|laugh|dance|victory|charge|applause|sad|unaware|waiting");
		OPS.put("use_skill", "умение: name (как в игре), to = mob|target|leader|me");
		OPS.put("use_item", "использовать предмет из сумки: name");
		OPS.put("rest", "сесть и отдохнуть, пока HP >= hp и MP >= mp (проценты)");
		OPS.put("pickup", "поднять дроп рядом");
		OPS.put("stop_if", "закончить навык, если: hp_below (HP % ниже) или mp_below (MP % ниже) или no_mob (моба не нашли)");
		OPS.put("go_town", "в ближайший город (Scroll of Escape, без него /unstuck)");
	}

	static final int MAX_STEPS = 12;
	static final int MAX_LOOPS = 200;
	/** A running program gives up after this long (a loop the player forgot about). */
	private static final long MAX_RUN_MS = 45 * 60_000L;
	/** One step at most this long (a walk to a mob that runs away, a wait without an end). */
	private static final long STEP_MAX_MS = 150_000;
	private static final int LEADER_LOST = 4000;

	record Step(String op, Map<String, Object> args)
	{
		String s(String key, String def)
		{
			final Object v = args.get(key);
			return v instanceof String str ? str : def;
		}

		int i(String key, int def, int min, int max)
		{
			final Object v = args.get(key);
			final int n = v instanceof Double d ? d.intValue() : v instanceof String str && str.matches("-?\\d+") ? Integer.parseInt(str) : def;
			return Math.max(min, Math.min(max, n));
		}

		List<String> texts()
		{
			final List<String> out = new ArrayList<>();
			final Object v = args.get("texts");
			if (v instanceof List<?> list)
			{
				for (Object o : list)
				{
					if ((o instanceof String str) && !str.isBlank())
					{
						out.add(str.trim());
					}
				}
			}
			final String one = s("text", "");
			if (!one.isBlank())
			{
				out.add(one.trim());
			}
			return out;
		}

		String describe()
		{
			final StringBuilder sb = new StringBuilder(op);
			for (Map.Entry<String, Object> e : args.entrySet())
			{
				final Object v = e.getValue();
				sb.append(' ').append(e.getKey()).append('=').append(v instanceof Double d ? String.valueOf(d.intValue()) : String.valueOf(v));
			}
			return sb.toString();
		}
	}

	record Program(boolean loop, int maxLoops, List<Step> steps)
	{
		String describe()
		{
			final List<String> parts = new ArrayList<>();
			for (int i = 0; i < steps.size(); i++)
			{
				parts.add((i + 1) + ") " + steps.get(i).describe());
			}
			return String.join("; ", parts) + (loop ? "; повторять (до " + maxLoops + " раз)" : "");
		}

		/** The program as plain JSON values (for learned_skills.json). */
		Map<String, Object> toJson()
		{
			final Map<String, Object> m = new LinkedHashMap<>();
			m.put("loop", loop);
			m.put("max_loops", (double) maxLoops);
			final List<Object> list = new ArrayList<>();
			for (Step s : steps)
			{
				final Map<String, Object> o = new LinkedHashMap<>();
				o.put("op", s.op());
				o.putAll(s.args());
				list.add(o);
			}
			m.put("steps", list);
			return m;
		}
	}

	private AiBehavior()
	{
	}

	/**
	 * A program from parsed JSON ({"loop", "max_loops", "steps": [{"op": ..., args}]}): unknown ops are dropped, at most
	 * {@value #MAX_STEPS} steps.
	 * @return the program, or {@code null} if no step is left
	 */
	static Program parse(Object json)
	{
		if (json == null)
		{
			return null;
		}
		final List<Step> steps = new ArrayList<>();
		for (Object o : AiData.getList(json, "steps"))
		{
			if (!(o instanceof Map<?, ?> map))
			{
				continue;
			}
			final String op = String.valueOf(map.get("op")).trim().toLowerCase(Locale.ROOT);
			if (!OPS.containsKey(op) || (steps.size() >= MAX_STEPS))
			{
				continue;
			}
			final Map<String, Object> args = new LinkedHashMap<>();
			for (Map.Entry<?, ?> e : map.entrySet())
			{
				final String key = String.valueOf(e.getKey());
				if (!"op".equals(key) && (e.getValue() != null) && !"".equals(e.getValue()))
				{
					args.put(key, e.getValue());
				}
			}
			steps.add(new Step(op, args));
		}
		if (steps.isEmpty())
		{
			return null;
		}
		final boolean loop = AiData.getBoolean(json, "loop", false);
		final int max = AiData.getInt(json, "max_loops");
		return new Program(loop, loop ? Math.max(1, Math.min(MAX_LOOPS, max <= 0 ? 30 : max)) : 1, List.copyOf(steps));
	}

	/** Plain JSON writer for maps, lists, strings, numbers and booleans. */
	static String toJson(Object v)
	{
		if (v == null)
		{
			return "null";
		}
		if (v instanceof String s)
		{
			return AiLlm.jsonString(s);
		}
		if (v instanceof Double d)
		{
			return d == Math.rint(d) ? String.valueOf(d.longValue()) : String.valueOf(d);
		}
		if ((v instanceof Number) || (v instanceof Boolean))
		{
			return String.valueOf(v);
		}
		if (v instanceof Map<?, ?> map)
		{
			final StringBuilder sb = new StringBuilder("{");
			boolean first = true;
			for (Map.Entry<?, ?> e : map.entrySet())
			{
				sb.append(first ? "" : ",").append(AiLlm.jsonString(String.valueOf(e.getKey()))).append(':').append(toJson(e.getValue()));
				first = false;
			}
			return sb.append('}').toString();
		}
		if (v instanceof List<?> list)
		{
			final StringBuilder sb = new StringBuilder("[");
			for (int i = 0; i < list.size(); i++)
			{
				sb.append(i > 0 ? "," : "").append(toJson(list.get(i)));
			}
			return sb.append(']').toString();
		}
		return AiLlm.jsonString(String.valueOf(v));
	}

	// ---------------------------------------------------------------- composing (the model writes the program)

	/** JSON schema of the model's answer. */
	static String schema()
	{
		final StringBuilder ops = new StringBuilder();
		for (String op : OPS.keySet())
		{
			ops.append(ops.length() == 0 ? "" : ",").append('"').append(op).append('"');
		}
		return "{\"type\":\"object\",\"properties\":{" //
			+ "\"name\":{\"type\":\"string\",\"maxLength\":40}," //
			+ "\"keys\":{\"type\":\"array\",\"items\":{\"type\":\"string\",\"maxLength\":40},\"maxItems\":4}," //
			+ "\"loop\":{\"type\":\"boolean\"}," //
			+ "\"max_loops\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":" + MAX_LOOPS + "}," //
			+ "\"steps\":{\"type\":\"array\",\"maxItems\":" + MAX_STEPS + ",\"items\":{\"type\":\"object\",\"properties\":{" //
			+ "\"op\":{\"type\":\"string\",\"enum\":[" + ops + "]}," //
			+ "\"around\":{\"type\":\"string\"},\"radius\":{\"type\":\"integer\"},\"filter\":{\"type\":\"string\"},\"name\":{\"type\":\"string\"}," //
			+ "\"to\":{\"type\":\"string\"},\"arrive\":{\"type\":\"integer\"},\"sec\":{\"type\":\"integer\"},\"until\":{\"type\":\"string\"}," //
			+ "\"texts\":{\"type\":\"array\",\"items\":{\"type\":\"string\",\"maxLength\":160},\"maxItems\":3},\"channel\":{\"type\":\"string\"}," //
			+ "\"hp\":{\"type\":\"integer\"},\"mp\":{\"type\":\"integer\"},\"hp_below\":{\"type\":\"integer\"},\"mp_below\":{\"type\":\"integer\"},\"no_mob\":{\"type\":\"boolean\"}" //
			+ "},\"required\":[\"op\"]}}," //
			+ "\"explain\":{\"type\":\"string\",\"maxLength\":300}" //
			+ "},\"required\":[\"name\",\"steps\",\"loop\",\"explain\"]}";
	}

	/** System prompt for composing: the vocabulary, the rules, three examples. */
	static String composeSystem()
	{
		final StringBuilder sb = new StringBuilder(3000);
		sb.append("Ты пишешь программу поведения для бота-игрока Lineage 2 по описанию игрока. Программа - список шагов из словаря ниже; бот выполняет их по порядку, ");
		sb.append("loop=true - повторять весь список (max_loops раз). leader - игрок, который запустил навык (обычно тот, кто учит). mob - моб, найденный шагом find_mob; target - игрок из find_player.\n");
		sb.append("Словарь шагов (op: аргументы):\n");
		for (Map.Entry<String, String> e : OPS.entrySet())
		{
			sb.append("- ").append(e.getKey()).append(": ").append(e.getValue()).append('\n');
		}
		sb.append("Правила: только шаги из словаря; числа - разумные; name - короткое название навыка по-русски (2-4 слова); keys - 1-3 фразы, которыми игрок попросит этот навык; ");
		sb.append("explain - одна-две фразы по-русски, что бот будет делать. Если в описании ругань или подколка - тексты say пиши сам, в духе просьбы (мат допустим).\n");
		sb.append("Пример 1. «собрать пачку: бей мобов в радиусе 1000 от меня, не по ассисту, и подводи ко мне по одному» -> ");
		sb.append("{\"name\":\"собрать пачку\",\"keys\":[\"собери пачку\",\"пачку\"],\"loop\":true,\"max_loops\":20,\"steps\":[");
		sb.append("{\"op\":\"find_mob\",\"around\":\"leader\",\"radius\":1000,\"filter\":\"free\"},{\"op\":\"go\",\"to\":\"mob\",\"arrive\":150},{\"op\":\"hit\",\"to\":\"mob\"},");
		sb.append("{\"op\":\"go\",\"to\":\"leader\",\"arrive\":150},{\"op\":\"wait\",\"sec\":25,\"until\":\"mob_on_leader\"}],");
		sb.append("\"explain\":\"Нахожу свободного моба в 1000 от тебя, бью один раз, бегу к тебе и жду, пока он переключится на тебя; потом следующий.\"}\n");
		sb.append("Пример 2. «бей по ассисту» -> {\"name\":\"бить по ассисту\",\"keys\":[\"бей по ассисту\",\"ассист\"],\"loop\":false,\"steps\":[{\"op\":\"assist\",\"sec\":0}],\"explain\":\"Бью того, кого бьёшь ты.\"}\n");
		sb.append("Пример 3. «подойди к Vasya и обматери его» -> {\"name\":\"обматерить игрока\",\"keys\":[\"обматери\"],\"loop\":false,\"steps\":[{\"op\":\"find_player\",\"name\":\"Vasya\",\"radius\":3000},");
		sb.append("{\"op\":\"go\",\"to\":\"target\",\"arrive\":200},{\"op\":\"say\",\"channel\":\"near\",\"texts\":[\"{target}, ты чё, самый умный тут?\",\"Эй, {target}, вали отсюда!\"]},{\"op\":\"emote\",\"name\":\"no\"}],");
		sb.append("\"explain\":\"Нахожу Vasya, подхожу и высказываю ему всё.\"}\n");
		return sb.toString();
	}

	/** The player's words for composing ("New AI skill" text box). */
	static String composeUser(String text, String leader)
	{
		return "Игрок " + leader + " учит новому навыку: «" + text.trim() + "».\nНапиши программу (JSON по схеме).";
	}

	// ---------------------------------------------------------------- running

	/** One program running for one bot (AiGoals mode BEHAVIOR); {@link #tick} every 3 s tick and every movement pump. */
	static final class Run
	{
		final AiBot bot;
		final String name;
		final Program program;
		final String leader;
		final long started = System.currentTimeMillis();
		int index;
		int loops;
		long stepSince = System.currentTimeMillis();
		boolean stepBegun;
		Creature mob;
		Player target;
		final Set<Integer> usedMobs = new HashSet<>();
		volatile String status = "начинаю";
		String endReason = "";
		long holdUntil; // A follow / assist step with a time: the mode runs, the program waits.

		Run(AiBot bot, String name, Program program, String leader)
		{
			this.bot = bot;
			this.name = name;
			this.program = program;
			this.leader = leader;
		}

		private void dbg(String message)
		{
			if (AiDebugLog.on(bot.getName()))
			{
				AiDebugLog.log(bot.getName(), "PLAN", "BEHAVIOUR «" + name + "» step " + (index + 1) + "/" + program.steps().size() + " (loop " + (loops + 1) + "): " + message);
			}
		}

		/** @return {@code false} when the program is over (done, stopped or failed - {@link #endReason}) */
		boolean tick()
		{
			final Player me = bot.getPlayer();
			final long now = System.currentTimeMillis();
			if ((me == null) || me.isDead())
			{
				return end("я погиб" + (me == null ? "" : bot.getPersona().g("", "ла")));
			}
			if ((now - started) > MAX_RUN_MS)
			{
				return end("прошло " + (MAX_RUN_MS / 60_000) + " минут - хватит");
			}
			final Player lead = bot.findPlayer(leader);
			if ((lead == null) || (me.calculateDistance2D(lead) > LEADER_LOST))
			{
				return end(leader + " ушёл далеко или вышел из игры");
			}
			if (me.getCurrentHpPercent() < 20)
			{
				return end("HP " + (int) me.getCurrentHpPercent() + "% - спасаюсь");
			}
			if (index >= program.steps().size())
			{
				loops++;
				if (!program.loop() || (loops >= program.maxLoops()))
				{
					return end("готово" + (program.loop() ? " (" + loops + " раз)" : ""));
				}
				index = 0;
				mob = null;
				beginStep(now);
			}
			final Step step = program.steps().get(index);
			if (!stepBegun)
			{
				beginStep(now);
			}
			if ((now - stepSince) > STEP_MAX_MS)
			{
				dbg("too long (" + (STEP_MAX_MS / 1000) + " s) - next");
				next(now);
				return true;
			}
			final Boolean done = run(step, me, lead, now);
			if (done == null)
			{
				return false; // run() ended the program.
			}
			if (done)
			{
				next(now);
			}
			return true;
		}

		private void beginStep(long now)
		{
			stepBegun = true;
			stepSince = now;
			holdUntil = 0;
		}

		private void next(long now)
		{
			index++;
			stepBegun = false;
			stepSince = now;
		}

		private boolean end(String why)
		{
			endReason = why;
			status = "закончил: " + why;
			dbg("END: " + why);
			return false;
		}

		/** One step: {@code true} = done (next step), {@code false} = still at it, {@code null} = the program ends. */
		private Boolean run(Step step, Player me, Player lead, long now)
		{
			final long inStep = now - stepSince;
			switch (step.op())
			{
				case "find_mob":
				{
					final Player center = "me".equals(step.s("around", "leader")) ? me : lead;
					final Monster m = AiAct.findMonster(me, center, step.i("radius", 1000, 100, 3000), step.s("filter", "free"), step.s("name", ""), usedMobs);
					if (m != null)
					{
						mob = m;
						usedMobs.add(m.getObjectId());
						if (usedMobs.size() > 60)
						{
							usedMobs.clear();
						}
						status = "нашёл " + m.getName();
						dbg("found " + m.getName() + " Lv" + m.getLevel() + " at " + AiBot.pos(m));
						return true;
					}
					status = "ищу моба рядом с " + (center == me ? "собой" : leader);
					if (inStep > 20_000)
					{
						return program.loop() || step.args().containsKey("no_mob") ? end("мобов рядом больше нет") : Boolean.TRUE;
					}
					return false;
				}
				case "find_player":
				{
					final String who = step.s("name", "");
					final Player p = AiAct.findPlayer(me, who, step.i("radius", 1500, 100, 3000), leader);
					if (p != null)
					{
						target = p;
						status = "нашёл " + p.getName();
						return true;
					}
					if (inStep > 15_000)
					{
						return end("не нашёл " + (who.isEmpty() ? "никого рядом" : who));
					}
					return false;
				}
				case "go":
				{
					final WorldObject to = object(step.s("to", "leader"), me, lead);
					if (to == null)
					{
						return Boolean.TRUE;
					}
					final int arrive = step.i("arrive", 150, 50, 2000);
					bot.setHunting(false);
					final AiMove.Result r = bot.getMove().go(to.getX(), to.getY(), to.getZ(), arrive, "навык «" + name + "»: иду к " + to.getName());
					status = "иду к " + to.getName();
					if (r == AiMove.Result.ARRIVED)
					{
						return true;
					}
					if (r == AiMove.Result.BLOCKED)
					{
						dbg("cannot walk to " + to.getName() + " - next");
						return true;
					}
					return false;
				}
				case "hit":
				{
					final Creature c = creature(step.s("to", "mob"), me, lead);
					if ((c == null) || c.isDead())
					{
						return true;
					}
					if (AiBot.onMe(c, me) || (inStep > 8000))
					{
						dbg(c.getName() + (AiBot.onMe(c, me) ? " is on me now" : " - 8 s, moving on"));
						bot.getMove().reset();
						me.setTarget(null);
						me.getAI().setIntentionActive();
						return true;
					}
					if (!stepBeganAttack(me, c))
					{
						AiAct.attackCreature(bot, c);
					}
					status = "бью " + c.getName() + ", чтобы агрился";
					return false;
				}
				case "attack":
				{
					final Creature c = creature(step.s("to", "mob"), me, lead);
					if ((c == null) || c.isDead())
					{
						return true;
					}
					if (inStep > (step.i("sec", 60, 5, 300) * 1000L))
					{
						return true;
					}
					if (!stepBeganAttack(me, c))
					{
						AiAct.attackCreature(bot, c);
					}
					status = "бью " + c.getName();
					return false;
				}
				case "wait":
				{
					final String until = step.s("until", "none");
					final boolean reached = switch (until)
					{
						case "mob_dead" -> (mob == null) || mob.isDead();
						case "mob_on_leader" -> (mob == null) || mob.isDead() || AiBot.onMe(mob, lead);
						case "mob_on_me" -> (mob == null) || mob.isDead() || AiBot.onMe(mob, me);
						case "near_leader" -> me.calculateDistance2D(lead) <= 200;
						default -> false;
					};
					status = "жду" + ("none".equals(until) ? "" : " (" + until + ")");
					return reached || (inStep >= (step.i("sec", 5, 1, 120) * 1000L));
				}
				case "assist":
				case "follow":
				{
					final int sec = step.i("sec", 0, 0, 3600);
					if (holdUntil == 0)
					{
						bot.getGoals().runMode("assist".equals(step.op()) ? AiGoals.Mode.ASSIST : AiGoals.Mode.FOLLOW, leader);
						if (sec == 0)
						{
							return end("assist".equals(step.op()) ? "помогаю " + leader + " - бью его цели" : "иду за " + leader);
						}
						holdUntil = now + (sec * 1000L);
					}
					bot.getGoals().modeTick();
					status = ("assist".equals(step.op()) ? "помогаю " : "иду за ") + leader;
					return now >= holdUntil;
				}
				case "say":
				{
					final List<String> texts = step.texts();
					if (!texts.isEmpty())
					{
						final String text = texts.get(Rnd.get(texts.size())).replace("{leader}", leader).replace("{target}", target == null ? "" : target.getName()).replace("{mob}", mob == null ? "" : mob.getName());
						final String channel = step.s("channel", "near");
						final Player to = "target".equals(step.s("to", "")) ? target : lead;
						AiAct.speak(me, channel, to, text);
					}
					return true;
				}
				case "emote":
				{
					AiAct.emote(bot, step.s("name", "hello"));
					return true;
				}
				case "use_skill":
				{
					final String to = step.s("to", "");
					final Creature c = to.isEmpty() ? null : creature(to, me, lead);
					dbg(AiAct.useSkill(bot, step.s("name", ""), c == null ? "" : c == me ? "me" : c.getName()));
					return true;
				}
				case "use_item":
				{
					dbg(AiAct.useItem(bot, step.s("name", "")));
					return true;
				}
				case "rest":
				{
					final int hp = step.i("hp", 80, 10, 100);
					final int mp = step.i("mp", 70, 0, 100);
					if ((me.getCurrentHpPercent() >= hp) && (me.getCurrentMpPercent() >= mp))
					{
						bot.stand();
						return true;
					}
					if (me.isInCombat() && (inStep < 3000))
					{
						return false;
					}
					bot.sit();
					status = "отдыхаю";
					return inStep > 120_000;
				}
				case "pickup":
				{
					dbg(AiAct.pickup(bot));
					return true;
				}
				case "stop_if":
				{
					final int hpBelow = step.i("hp_below", 0, 0, 100);
					final int mpBelow = step.i("mp_below", 0, 0, 100);
					if ((hpBelow > 0) && (me.getCurrentHpPercent() < hpBelow))
					{
						return end("HP ниже " + hpBelow + "%");
					}
					if ((mpBelow > 0) && (me.getCurrentMpPercent() < mpBelow))
					{
						return end("MP ниже " + mpBelow + "%");
					}
					return true;
				}
				case "go_town":
				{
					if (!bot.useEscapeScroll("behaviour «" + name + "»"))
					{
						bot.teleportToTown("behaviour «" + name + "»: no Scroll of Escape");
					}
					return end("ушёл в город");
				}
				default:
				{
					return true;
				}
			}
		}

		/** The bot already hits {@code c} (no new attack order every tick). */
		private static boolean stepBeganAttack(Player me, Creature c)
		{
			return (me.getTarget() == c) && (me.isAttackingNow() || (me.getAI().getIntention() == org.l2jmobius.gameserver.ai.Intention.ATTACK));
		}

		private WorldObject object(String what, Player me, Player lead)
		{
			return switch (what)
			{
				case "mob" -> (mob != null) && !mob.isDead() ? mob : null;
				case "target" -> target;
				case "me" -> me;
				default -> lead;
			};
		}

		private Creature creature(String what, Player me, Player lead)
		{
			final WorldObject o = object(what, me, lead);
			return o instanceof Creature c ? c : null;
		}

		String describe()
		{
			return "«" + name + "» для " + leader + ": шаг " + Math.min(index + 1, program.steps().size()) + "/" + program.steps().size() + (program.loop() ? ", круг " + (loops + 1) + "/" + program.maxLoops() : "") + " - " + status;
		}
	}
}
