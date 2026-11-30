/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 27.11c (user quiz 27.11 "snipers": "the posts of single characters and of groups set by hand for every castle - for the test
 * sieges; if they prove well chosen, shared with the bots so they understand"): the siege posts drawn on the map.
 * Logic file: a file of posts, the choice of a post for a bot.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.entity.actor.Player;

/**
 * Hand-set siege posts (ARCHITECTURE 18zn), {@code data\aibots\siege_posts.json}:
 * <ul>
 * <li>a post: the castle, the point, the side (defence / attack), the kind of fighter it is for (ranged - archers and mages, melee, support
 * - healers and buffers, any), a bot's name (a single character's post) or empty (a group's post) and the group's size (1-9), a note;
 * <b>draft</b> - used only in the GM's test sieges; <b>shared</b> - in every siege of the castle;</li>
 * <li>a bot of the side takes its own named post first, else the nearest free group post of its kind (the places of a group spread round
 * the point 70 apart); the choice holds for the siege ({@link #reset} at its end); without a post the bot takes the automatic one.</li>
 * </ul>
 */
final class AiSiegePosts
{
	private static final Logger LOGGER = Logger.getLogger(AiSiegePosts.class.getName());
	private static final Path FILE = Path.of("data", "aibots", "siege_posts.json");

	record Post(String id, int castleId, int x, int y, int z, boolean defence, String kind, String who, int size, boolean shared, String note, String at)
	{
		String json(List<String> taken)
		{
			return "{\"id\":" + AiLlm.jsonString(id) + ",\"castle\":" + castleId + ",\"x\":" + x + ",\"y\":" + y + ",\"z\":" + z + ",\"side\":\"" + (defence ? "def" : "att") + "\",\"kind\":" + AiLlm.jsonString(kind) + ",\"who\":" + AiLlm.jsonString(who) + ",\"size\":" + size + ",\"shared\":" + shared + ",\"note\":" + AiLlm.jsonString(note) + ",\"at\":" + AiLlm.jsonString(at) + ",\"taken\":[" + String.join(",", taken.stream().map(AiLlm::jsonString).toList()) + "]}";
		}
	}

	private static final List<Post> POSTS = new CopyOnWriteArrayList<>();
	/** "castle:bot" -> post id (the choice of this siege). */
	private static final Map<String, String> TAKEN = new ConcurrentHashMap<>();
	private static volatile boolean _loaded;
	private static final java.util.concurrent.atomic.AtomicInteger SEQ = new java.util.concurrent.atomic.AtomicInteger();

	private AiSiegePosts()
	{
	}

	private static void ensure()
	{
		if (_loaded)
		{
			return;
		}
		synchronized (POSTS)
		{
			if (_loaded)
			{
				return;
			}
			try
			{
				if (Files.exists(FILE))
				{
					for (Object o : AiData.getList(AiData.parseJson(Files.readString(FILE, StandardCharsets.UTF_8)), "posts"))
					{
						POSTS.add(new Post(AiData.getString(o, "id", "p" + POSTS.size()), AiData.getInt(o, "castle"), AiData.getInt(o, "x"), AiData.getInt(o, "y"), AiData.getInt(o, "z"), !"att".equals(AiData.getString(o, "side", "def")), AiData.getString(o, "kind", "any"), AiData.getString(o, "who", ""), Math.max(1, Math.min(9, AiData.getInt(o, "size"))), AiData.getBoolean(o, "shared", false), AiData.getString(o, "note", ""), AiData.getString(o, "at", "")));
					}
				}
			}
			catch (Exception e)
			{
				LOGGER.warning("AiSiegePosts: cannot read " + FILE + ": " + e);
			}
			_loaded = true;
		}
	}

	private static void save()
	{
		try
		{
			Files.createDirectories(FILE.getParent());
			final StringBuilder sb = new StringBuilder("{\"posts\":[\n");
			boolean first = true;
			for (Post p : POSTS)
			{
				sb.append(first ? "" : ",\n").append(p.json(List.of()));
				first = false;
			}
			Files.writeString(FILE, sb.append("\n]}\n").toString(), StandardCharsets.UTF_8);
		}
		catch (IOException e)
		{
			LOGGER.warning("AiSiegePosts: cannot write " + FILE + ": " + e);
		}
	}

	// ---------------------------------------------------------------- the map's API (AiMap)

	/** {"posts":[...]} - every post, with the bots on it now. */
	static String json()
	{
		ensure();
		final StringBuilder sb = new StringBuilder("{\"posts\":[");
		boolean first = true;
		for (Post p : POSTS)
		{
			final List<String> taken = new ArrayList<>();
			for (Map.Entry<String, String> e : TAKEN.entrySet())
			{
				if (e.getValue().equals(p.id()))
				{
					taken.add(e.getKey().substring(e.getKey().indexOf(':') + 1));
				}
			}
			sb.append(first ? "" : ",").append(p.json(taken));
			first = false;
		}
		return sb.append("]}").toString();
	}

	/** Adds a post: {castle, x, y, [z], side def|att, kind ranged|melee|support|any, who, size, note}. */
	static String add(Object body)
	{
		ensure();
		final int castleId = AiData.getInt(body, "castle");
		int x = AiData.getInt(body, "x");
		int y = AiData.getInt(body, "y");
		int z = AiData.getInt(body, "z");
		final String at = AiData.getString(body, "at", "").trim();
		if (!at.isEmpty())
		{
			// Where a character stands now (a bot, the GM on a roof): its exact point and floor.
			Player p = org.l2jmobius.gameserver.entity.World.getPlayer(at);
			if ((p == null) && "gm".equalsIgnoreCase(at))
			{
				for (Player pl : org.l2jmobius.gameserver.entity.World.getPlayers())
				{
					if ((pl != null) && pl.isOnline() && pl.isGM() && !AiBotManager.getInstance().isBot(pl))
					{
						p = pl;
						break;
					}
				}
			}
			if (p == null)
			{
				return "{\"ok\":false,\"why\":" + AiLlm.jsonString("нет в игре: " + at) + "}";
			}
			x = p.getX();
			y = p.getY();
			z = p.getZ();
		}
		if ((castleId <= 0) || ((x == 0) && (y == 0)))
		{
			return "{\"ok\":false,\"why\":\"castle, x, y\"}";
		}
		final String kind = AiData.getString(body, "kind", "any");
		if (!List.of("ranged", "melee", "support", "any").contains(kind))
		{
			return "{\"ok\":false,\"why\":\"kind: ranged, melee, support or any\"}";
		}
		if (z == 0)
		{
			final org.l2jmobius.gameserver.mechanics.siege.Castle c = org.l2jmobius.gameserver.managers.CastleManager.getInstance().getCastleById(castleId);
			final AiSiegePlan.Plan plan = c == null ? null : AiSiegePlan.of(c);
			z = AiSiegePlan.ground(x, y, (plan != null) && (plan.art != null) ? plan.art.z() + 600 : 0);
		}
		final Post p = new Post("p" + Long.toString(System.currentTimeMillis(), 36) + Integer.toString(SEQ.incrementAndGet(), 36), castleId, x, y, z, !"att".equals(AiData.getString(body, "side", "def")), kind, AiData.getString(body, "who", "").trim(), Math.max(1, Math.min(9, AiData.getInt(body, "size") == 0 ? 1 : AiData.getInt(body, "size"))), false, AiData.getString(body, "note", ""), java.time.LocalDateTime.now().withNano(0).toString());
		POSTS.add(p);
		save();
		LOGGER.info("AiSiegePosts: post " + p.id() + " castle " + castleId + " " + p.kind() + (p.who().isEmpty() ? " x" + p.size() : " " + p.who()) + " at " + x + "," + y + "," + z + " (draft)");
		return "{\"ok\":true,\"post\":" + p.json(List.of()) + "}";
	}

	/** {"layers":[z...]} - the walkable floors at a point of the castle (the ground, a wall, a roof), top first. */
	static String layers(int castleId, int x, int y)
	{
		final org.l2jmobius.gameserver.geoengine.GeoEngine geo = org.l2jmobius.gameserver.geoengine.GeoEngine.getInstance();
		if (!geo.hasGeo(x, y))
		{
			return "{\"layers\":[]}";
		}
		final org.l2jmobius.gameserver.mechanics.siege.Castle c = org.l2jmobius.gameserver.managers.CastleManager.getInstance().getCastleById(castleId);
		final AiSiegePlan.Plan plan = c == null ? null : AiSiegePlan.of(c);
		final int base = (plan != null) && (plan.art != null) ? plan.art.z() : geo.getHeight(x, y, Short.MAX_VALUE);
		final List<Integer> out = new ArrayList<>();
		for (int probe = base + 1600; probe >= (base - 800); probe -= 60)
		{
			final int h = geo.getHeight(x, y, probe);
			if ((h <= probe) && out.stream().noneMatch(v -> Math.abs(v - h) < 40))
			{
				out.add(h);
			}
		}
		out.sort((a, b) -> Integer.compare(b, a));
		return "{\"layers\":" + out + "}";
	}

	static String delete(Object body)
	{
		ensure();
		final String id = AiData.getString(body, "id", "");
		final boolean gone = POSTS.removeIf(p -> p.id().equals(id));
		TAKEN.values().removeIf(v -> v.equals(id));
		save();
		return "{\"ok\":" + gone + "}";
	}

	/** Draft -> shared with the bots (every siege) or back. */
	static String share(Object body)
	{
		ensure();
		final String id = AiData.getString(body, "id", "");
		final boolean on = AiData.getBoolean(body, "shared", true);
		for (int i = 0; i < POSTS.size(); i++)
		{
			final Post p = POSTS.get(i);
			if (p.id().equals(id))
			{
				POSTS.set(i, new Post(p.id(), p.castleId(), p.x(), p.y(), p.z(), p.defence(), p.kind(), p.who(), p.size(), on, p.note(), p.at()));
				save();
				return "{\"ok\":true}";
			}
		}
		return "{\"ok\":false,\"why\":\"no such post\"}";
	}

	// ---------------------------------------------------------------- the bots

	/** The kind of fighter of a bot: ranged (archers, mages, summoners), support (healers, buffers), melee (tanks, warriors, daggers, Swordsinger). */
	static String kindOf(Player me)
	{
		return switch (AiSiegeDefence.line(me))
		{
			case RANGED -> "ranged";
			case SUPPORT -> "support";
			default -> "melee";
		};
	}

	/**
	 * The hand-set post of a bot in this siege: its named post, else the nearest free group post of its kind (shared ones always, drafts
	 * only in a GM's test). {@code null} - none.
	 */
	static AiSiegePlan.Pt postFor(AiBot bot, Player me, int castleId, boolean defence)
	{
		ensure();
		if (POSTS.isEmpty())
		{
			return null;
		}
		final boolean test = AiSiegeDebug.holds(castleId);
		final String name = bot.getName();
		final String key = castleId + ":" + name.toLowerCase();
		final String had = TAKEN.get(key);
		if (had != null)
		{
			for (Post p : POSTS)
			{
				if (p.id().equals(had) && (p.shared() || test))
				{
					return place(p, key);
				}
			}
			TAKEN.remove(key);
		}
		final String kind = kindOf(me);
		Post best = null;
		double bd = Double.MAX_VALUE;
		for (Post p : POSTS)
		{
			if ((p.castleId() != castleId) || (p.defence() != defence) || !(p.shared() || test))
			{
				continue;
			}
			if (!p.who().isEmpty())
			{
				if (p.who().equalsIgnoreCase(name))
				{
					best = p;
					break;
				}
				continue;
			}
			if (!p.kind().equals("any") && !p.kind().equals(kind))
			{
				continue;
			}
			final long on = TAKEN.values().stream().filter(v -> v.equals(p.id())).count();
			if (on >= p.size())
			{
				continue;
			}
			final double d = Math.hypot(me.getX() - p.x(), me.getY() - p.y());
			if (d < bd)
			{
				bd = d;
				best = p;
			}
		}
		if (best == null)
		{
			return null;
		}
		TAKEN.put(key, best.id());
		return place(best, key);
	}

	/** The bot's own spot of a group post: round the point, 70 apart by its place in the group. */
	private static AiSiegePlan.Pt place(Post p, String key)
	{
		if (p.size() <= 1)
		{
			return new AiSiegePlan.Pt(p.x(), p.y(), p.z());
		}
		final List<String> on = new ArrayList<>();
		for (Map.Entry<String, String> e : TAKEN.entrySet())
		{
			if (e.getValue().equals(p.id()))
			{
				on.add(e.getKey());
			}
		}
		on.sort(String::compareTo);
		final int i = Math.max(0, on.indexOf(key));
		if (i == 0)
		{
			return new AiSiegePlan.Pt(p.x(), p.y(), p.z());
		}
		final double a = (Math.PI * 2 * i) / Math.max(2, p.size() - 1);
		return new AiSiegePlan.Pt(p.x() + (int) (Math.cos(a) * 70), p.y() + (int) (Math.sin(a) * 70), p.z());
	}

	/** The siege ended: the choices are free again. */
	static void reset(int castleId)
	{
		TAKEN.keySet().removeIf(k -> k.startsWith(castleId + ":"));
	}
}
