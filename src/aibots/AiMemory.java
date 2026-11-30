/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * What the bot knows about itself for the chat persona: a journal of recent real events and its current state in words.
 * Reads the bot's Player state (getters only), changes nothing in the game.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Attackable;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.zone.ZoneId;

/**
 * The LLM invents facts unless it is given real ones. AiMemory gives it:
 * <ul>
 * <li>a journal of the last {@value #JOURNAL_SIZE} events (bought, sold, killed N, reached a zone, could not walk somewhere...);</li>
 * <li>the state in words: what the bot is really doing (or that it is stuck), where it is, NPCs and players around, the bag.</li>
 * </ul>
 * Stage J (ARCHITECTURE 15) extends this file with long-term memory (relations, facts, lessons) saved to data/aibots/memory.
 */
final class AiMemory
{
	private static final int JOURNAL_SIZE = 8;
	
	private final AiBot _bot;
	private final Deque<String[]> _journal = new ArrayDeque<>();
	/** R4-fix P4: kills of the last hour by name (time, name) - the model may name only these (30.10: "убил Stone Golem"). */
	private final Deque<Object[]> _kills = new ArrayDeque<>();
	private static final long KILLS_WINDOW_MS = 60 * 60_000L;
	
	AiMemory(AiBot bot)
	{
		_bot = bot;
	}
	
	/**
	 * Remembers something that happened, for the chat persona. Lines of the same kind in a row replace each other
	 * ("killed 5 monsters" -> "killed 6 monsters").
	 * @param kind short key (kill, buy, zone, blocked...)
	 * @param text what happened, in Russian, past tense
	 */
	void event(String kind, String text)
	{
		synchronized (_journal)
		{
			final String[] last = _journal.peekLast();
			if ((last != null) && last[0].equals(kind))
			{
				_journal.removeLast();
			}
			else if (!"kill".equals(kind))
			{
				_bot.getHunt().resetKills();
			}
			_journal.addLast(new String[]
			{
				kind,
				text,
				String.valueOf(System.currentTimeMillis())
			});
			while (_journal.size() > JOURNAL_SIZE)
			{
				_journal.removeFirst();
			}
		}
	}
	
	/** Journal lines "N мин назад: ..." (oldest first), or an empty list. */
	List<String> journalForPrompt()
	{
		final List<String> lines = new ArrayList<>();
		final long now = System.currentTimeMillis();
		synchronized (_journal)
		{
			for (String[] e : _journal)
			{
				final long minutes = (now - Long.parseLong(e[2])) / 60_000;
				lines.add((minutes < 1 ? "только что" : minutes + " мин назад") + ": " + e[1]);
			}
		}
		return lines;
	}
	
	/**
	 * State for the LLM prompt, in plain Russian and only real facts: what the bot is doing right now (or that it is stuck),
	 * where it is and what NPCs / players are around, what it has in the bag. The model must answer from these facts.
	 */
	/** A monster this bot killed (AiReflex.onKill). */
	void recordKill(String name)
	{
		synchronized (_kills)
		{
			final long now = System.currentTimeMillis();
			_kills.addLast(new Object[]
			{
				now,
				name
			});
			while (!_kills.isEmpty() && (((now - (Long) _kills.peekFirst()[0]) > KILLS_WINDOW_MS) || (_kills.size() > 300)))
			{
				_kills.removeFirst();
			}
		}
	}

	/** "Werewolf x5, Orc Archer x2" for the last hour, most first; "никого" if none. */
	String killsText()
	{
		final java.util.Map<String, Integer> counts = new java.util.LinkedHashMap<>();
		synchronized (_kills)
		{
			final long now = System.currentTimeMillis();
			for (Object[] k : _kills)
			{
				if ((now - (Long) k[0]) <= KILLS_WINDOW_MS)
				{
					counts.merge((String) k[1], 1, Integer::sum);
				}
			}
		}
		if (counts.isEmpty())
		{
			return "никого";
		}
		final List<String> parts = new ArrayList<>();
		counts.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(8).forEach(e -> parts.add(e.getKey() + " x" + e.getValue()));
		return String.join(", ", parts);
	}

	String stateForPrompt()
	{
		final Player player = _bot.getPlayer();
		if (player == null)
		{
			return "не в игре";
		}
		final StringBuilder sb = new StringBuilder();
		sb.append("уровень ").append(player.getLevel()).append(", класс ").append(player.getPlayerClass()).append(", HP ").append((int) player.getCurrentHp()).append('/').append(player.getMaxHp()).append(", MP ").append((int) player.getCurrentMp()).append('/').append(player.getMaxMp()).append(", адена ").append(player.getAdena());
		if (player.isInParty())
		{
			sb.append(", в группе с ").append(player.getParty().getMembers().stream().filter(m -> m != player).map(Player::getName).toList());
		}
		sb.append(".\nСейчас ты: ").append(_bot.getGoals().activityForPrompt());
		final String stuck = _bot.getMove().stuckText();
		if (!stuck.isEmpty())
		{
			sb.append(". ВНИМАНИЕ: ").append(stuck);
		}
		sb.append(".\nГде ты: ").append(player.isInsideZone(ZoneId.PEACE) ? "в городе (мирная зона)" : "в поле");
		final List<String> npcs = new ArrayList<>();
		for (Npc npc : World.getVisibleObjectsInRange(player, Npc.class, 900, n -> !(n instanceof Attackable)))
		{
			if (npcs.size() < 5)
			{
				final String title = npc.getTitle();
				npcs.add(npc.getName() + ((title != null) && !title.isBlank() ? " (" + title + ")" : "") + " в " + (int) player.calculateDistance2D(npc) + " шагах");
			}
		}
		if (!npcs.isEmpty())
		{
			sb.append("; рядом NPC: ").append(String.join(", ", npcs));
		}
		final List<String> players = new ArrayList<>();
		for (Player other : World.getVisibleObjectsInRange(player, Player.class, 900))
		{
			if (players.size() < 5)
			{
				players.add(other.getName());
			}
		}
		if (!players.isEmpty())
		{
			sb.append("; рядом игроки: ").append(String.join(", ", players));
		}
		sb.append(".\nВ сумке: ").append(countText(player, 1060)).append(", ").append(countText(player, 1061)).append(", ").append(countText(player, AiBrain.SOE)).append(", ").append(countText(player, 1835)).append(", ").append(countText(player, 2509));
		sb.append(tradeForPrompt(player));
		sb.append(".\nУбито за час: ").append(killsText());
		final List<String> journal = journalForPrompt();
		sb.append(".\nЖурнал (что было на самом деле, старое сверху): ").append(journal.isEmpty() ? "ничего заметного" : String.join("; ", journal));
		return sb.toString();
	}
	
	/** Full bag / equipment / warehouse for the "status" tool (names and counts, adena first). */
	String inventoryForPrompt()
	{
		final Player player = _bot.getPlayer();
		if (player == null)
		{
			return "не в игре";
		}
		final List<String> worn = new ArrayList<>();
		final List<String> bag = new ArrayList<>();
		for (org.l2jmobius.gameserver.entity.item.instance.Item item : player.getInventory().getItems())
		{
			final String text = item.getTemplate().getName() + (item.getEnchantLevel() > 0 ? " +" + item.getEnchantLevel() : "") + (item.getCount() > 1 ? " x" + item.getCount() : "");
			if (item.isEquipped())
			{
				worn.add(text);
			}
			else if (item.getId() != 57)
			{
				bag.add(text);
			}
		}
		final List<String> wh = new ArrayList<>();
		for (org.l2jmobius.gameserver.entity.item.instance.Item item : player.getWarehouse().getItems())
		{
			wh.add(item.getTemplate().getName() + (item.getCount() > 1 ? " x" + item.getCount() : ""));
		}
		return "Адена: " + player.getAdena() + ". Вес: " + ((100 * player.getCurrentLoad()) / Math.max(1, player.getMaxLoad())) + "%.\nНадето: " + (worn.isEmpty() ? "ничего" : String.join(", ", worn)) //
			+ ".\nВ сумке (" + bag.size() + "): " + (bag.isEmpty() ? "пусто" : String.join(", ", bag.subList(0, Math.min(25, bag.size()))) + (bag.size() > 25 ? " и ещё " + (bag.size() - 25) : "")) //
			+ ".\nНа складе (" + wh.size() + "): " + (wh.isEmpty() ? "пусто" : String.join(", ", wh.subList(0, Math.min(15, wh.size()))) + (wh.size() > 15 ? " и ещё " + (wh.size() - 15) : "")) + ".";
	}
	
	private static String countText(Player player, int itemId)
	{
		final AiData.Good good = AiData.getGood(itemId);
		final AiData.Supply supply = AiData.getSupply(itemId);
		final String name = supply != null ? supply.name() : good != null ? good.name() : "item " + itemId;
		return name + " " + player.getInventory().getInventoryItemCount(itemId, -1, false) + " шт.";
	}
	
	/** What the bot crafts towards / sells, so it can talk business in chat (prices are its own ask/bid). */
	private String tradeForPrompt(Player player)
	{
		final StringBuilder sb = new StringBuilder();
		final AiBrain.Wish wish = _bot.getGoals().getWish();
		if (!wish.targets().isEmpty())
		{
			sb.append(".\nЦель крафта: ").append(String.join(" + ", wish.targets()));
			final List<String> need = new ArrayList<>();
			for (java.util.Map.Entry<Integer, Integer> e : wish.missing().entrySet())
			{
				final AiData.Good g = AiData.getGood(e.getKey());
				if ((g != null) && (need.size() < 5))
				{
					need.add(g.name() + " x" + e.getValue() + " (дам до " + AiBrain.maxBuyPrice(e.getKey()) + ")");
				}
			}
			if (!need.isEmpty())
			{
				sb.append(", ищу: ").append(String.join(", ", need));
			}
		}
		if (AiSocial.isSelling(player))
		{
			sb.append(", сижу на продаже в Гиране");
		}
		return sb.toString();
	}
}
