/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * T3 (owner quiz 14.12): the window of the live player for the Luxury Shop goods sold for adena while the GM shop is closed (Trader
 * Alexandria, NPC 30098; the link "Buy supplies for adena." is in the overlay html\merchant\30098.htm). The goods, their prices and the
 * purchase are the bot module's (AiTraders - the same price and the same way to buy for the bots and the players); this script only
 * draws the pages. Events: "list [offset]", "item <id>", "buy <id> <count>".
 */
package custom.LuxuryGoods;

import java.util.List;
import java.util.Locale;

import org.l2jmobius.gameserver.aibots.AiTraders;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.mechanics.script.Script;

public class LuxuryGoods extends Script
{
	private static final int PER_PAGE = 14;

	private LuxuryGoods()
	{
	}

	@Override
	public String onEvent(String event, Npc npc, Player player)
	{
		if ((npc == null) || (player == null) || (npc.getId() != AiTraders.LUXURY_NPC))
		{
			return null;
		}
		if (!AiTraders.open())
		{
			return page(npc, "These goods are sold by the GM Shop now.<br><br><a action=\"bypass -h npc_" + npc.getObjectId() + "_Chat 0\">Back</a>");
		}
		final String[] args = event.trim().split(" ");
		try
		{
			switch (args[0])
			{
				case "item":
				{
					return itemPage(npc, player, Integer.parseInt(args[1]), null);
				}
				case "buy":
				{
					final int id = Integer.parseInt(args[1]);
					final int count;
					try
					{
						count = Integer.parseInt(args.length > 2 ? args[2].trim() : "");
					}
					catch (NumberFormatException e)
					{
						return itemPage(npc, player, id, "<font color=\"FF6666\">Type how many pieces: 1 to " + adena(AiTraders.MAX_COUNT) + ".</font>");
					}
					final String refused = AiTraders.buy(player, npc, id, count);
					if (refused != null)
					{
						return itemPage(npc, player, id, "<font color=\"FF6666\">" + refused + "</font>");
					}
					final String done = "You bought " + adena(count) + " x " + nameOf(id) + ".";
					player.sendMessage(done);
					return itemPage(npc, player, id, "<font color=\"00FF00\">" + done + "</font>");
				}
				default:
				{
					return listPage(npc, args.length > 1 ? Integer.parseInt(args[1]) : 0);
				}
			}
		}
		catch (RuntimeException e)
		{
			return listPage(npc, 0);
		}
	}

	private static String listPage(Npc npc, int offset)
	{
		final List<AiTraders.Offer> offers = AiTraders.offers();
		final StringBuilder sb = new StringBuilder();
		sb.append("<font color=\"LEVEL\">Supplies for adena</font><br1>");
		sb.append("<font color=\"808080\">Sold here only while the GM Shop is closed. Prices are per piece.</font><br><br>");
		if (offers.isEmpty())
		{
			sb.append("Nothing is for sale now.<br>");
		}
		final int start = Math.max(0, Math.min(offset, offers.size()));
		final int end = Math.min(offers.size(), start + PER_PAGE);
		for (int i = start; i < end; i++)
		{
			final AiTraders.Offer o = offers.get(i);
			sb.append("<a action=\"bypass -h Script LuxuryGoods item ").append(o.id()).append("\">").append(o.name()).append("</a>");
			sb.append(" <font color=\"808080\">").append(adena(o.price())).append(" adena</font><br1>");
		}
		sb.append("<br>");
		if (start > 0)
		{
			sb.append("<a action=\"bypass -h Script LuxuryGoods list ").append(Math.max(0, start - PER_PAGE)).append("\">&lt;&lt; Prev</a> ");
		}
		if (end < offers.size())
		{
			sb.append("<a action=\"bypass -h Script LuxuryGoods list ").append(end).append("\">Next &gt;&gt;</a> ");
		}
		sb.append("<br><a action=\"bypass -h npc_").append(npc.getObjectId()).append("_Chat 0\">Back</a>");
		return page(npc, sb.toString());
	}

	private static String itemPage(Npc npc, Player player, int itemId, String message)
	{
		final StringBuilder sb = new StringBuilder();
		if (message != null)
		{
			sb.append(message).append("<br><br>");
		}
		final int price = AiTraders.price(itemId);
		if (price < 1)
		{
			sb.append("This item is not sold now.<br><br><a action=\"bypass -h Script LuxuryGoods list\">Back</a>");
			return page(npc, sb.toString());
		}
		sb.append("<font color=\"LEVEL\">").append(nameOf(itemId)).append("</font><br1>");
		sb.append("Price: ").append(adena(price)).append(" adena a piece.<br1>");
		sb.append("You have: ").append(adena(player.getAdena())).append(" adena.<br><br>");
		sb.append("How many (1 - ").append(adena(AiTraders.MAX_COUNT)).append("):<br1>");
		sb.append("<edit var=\"n\" width=80 height=17><br>");
		sb.append("<button value=\"Buy\" action=\"bypass -h Script LuxuryGoods buy ").append(itemId).append(" $n\"").append(face("Buy")).append("><br>");
		sb.append("<a action=\"bypass -h Script LuxuryGoods list\">Back</a>");
		return page(npc, sb.toString());
	}

	/** The name of a good on sale (the module's KB name), or "item N". */
	private static String nameOf(int itemId)
	{
		for (AiTraders.Offer o : AiTraders.offers())
		{
			if (o.id() == itemId)
			{
				return o.name();
			}
		}
		return "item " + itemId;
	}

	/**
	 * Core 30.11b: a button in the size its texture is drawn in (the client never stretches it) - by the length of the label.
	 * The sizes are measured in the client's L2UI_CH3.utx; the same rule as AiPanel.face of the bot module.
	 */
	private static String face(String label)
	{
		final int letters = label == null ? 0 : label.trim().length();
		if (letters <= 3)
		{
			return " width=49 height=23 back=\"L2UI_ch3.smallbutton1_over\" fore=\"L2UI_ch3.smallbutton1\"";
		}
		if (letters <= 10)
		{
			return " width=66 height=21 back=\"L2UI_ch3.smallbutton2_over\" fore=\"L2UI_ch3.smallbutton2\"";
		}
		if (letters <= 15)
		{
			return " width=96 height=23 back=\"L2UI_ch3.bigbutton_over\" fore=\"L2UI_ch3.bigbutton\"";
		}
		return " width=136 height=23 back=\"L2UI_ch3.bigbutton3_over\" fore=\"L2UI_ch3.bigbutton3\"";
	}

	private static String adena(long value)
	{
		return String.format(Locale.US, "%,d", value);
	}

	private static String page(Npc npc, String body)
	{
		return "<html><title>Luxury Shop</title><body><center><font color=\"LEVEL\">" + npc.getName() + " - Luxury Shop</font></center><br>" + body + "</body></html>";
	}

	public static void main(String[] args)
	{
		new LuxuryGoods();
	}
}
