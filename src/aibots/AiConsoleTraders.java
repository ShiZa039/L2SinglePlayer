/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * T2 (owner quiz 14.12): the path POST /api/ai/traders of the settings page (settings.html, the tab "Traders") - the goods of the Luxury
 * Shop while the GM shop is closed. Logic only: no Mobius core API, no state of its own; called only from AiConsole (the POST check and
 * the error of the server are there); the work and every refusal of a good or a price are AiTraders'.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The body: {@code {"op": "on" | "off" | "price" | "auto" | "add" | "remove", "id": <item>, "price": <adena a piece>}} - {@code price} only for
 * {@code price} (needed) and {@code add} (not given, {@code null} or "" - the auto price). A number is a JSON number or a text of digits, a
 * whole number within {@code int}; anything else is refused here before AiTraders.
 * <ul>
 * <li>done: {@code {"ok": true, "error": null, "traders": <AiTraders.state()>}};</li>
 * <li>refused: {@code {"ok": false, "error": "<the reason>"}} (HTTP 200, as every path of AiConsole) - the request's own faults in Russian,
 * the refusals of AiTraders in its own English words.</li>
 * </ul>
 */
final class AiConsoleTraders
{
	static final String OP_ON = "on";
	static final String OP_OFF = "off";
	static final String OP_PRICE = "price";
	static final String OP_AUTO = "auto";
	static final String OP_ADD = "add";
	static final String OP_REMOVE = "remove";
	/** Every action of the path. */
	static final List<String> OPS = List.of(OP_ON, OP_OFF, OP_PRICE, OP_AUTO, OP_ADD, OP_REMOVE);

	static final String ERR_OP = "нужно действие op: " + String.join(", ", OPS);
	static final String ERR_ID = "id — номер предмета, целое число";
	static final String ERR_PRICE = "price — цена за штуку, целое число адены";

	/** A text of a whole number: an optional sign and 1 - 10 digits (the range of int is checked after). */
	private static final Pattern WHOLE = Pattern.compile("[+-]?\\d{1,10}");

	private AiConsoleTraders()
	{
	}

	/** One request of POST /api/ai/traders. @return the JSON answer */
	static String handle(Object body)
	{
		if (!(body instanceof Map<?, ?> map))
		{
			return refused(AiConsole.ERR_NOT_OBJECT);
		}
		final String op = map.get("op") instanceof String s ? s.trim() : null;
		if ((op == null) || !OPS.contains(op))
		{
			return refused(ERR_OP);
		}
		final Integer id = whole(map.get("id"));
		if (id == null)
		{
			return refused(ERR_ID);
		}
		final Object rawPrice = map.get("price");
		final String why;
		switch (op)
		{
			case OP_ON:
			{
				why = AiTraders.setOn(id, true);
				break;
			}
			case OP_OFF:
			{
				why = AiTraders.setOn(id, false);
				break;
			}
			case OP_PRICE:
			{
				final Integer price = whole(rawPrice);
				if (price == null)
				{
					return refused(ERR_PRICE);
				}
				why = AiTraders.setPrice(id, price);
				break;
			}
			case OP_AUTO:
			{
				why = AiTraders.resetPrice(id);
				break;
			}
			case OP_ADD:
			{
				if (absent(rawPrice))
				{
					why = AiTraders.add(id, -1);
					break;
				}
				final Integer price = whole(rawPrice);
				if (price == null)
				{
					return refused(ERR_PRICE);
				}
				// A given price below 1 is AiTraders' refusal (-1 would mean "auto" there - a given -1 is not the auto price).
				why = price < 1 ? AiTraders.badPrice(id, price) : AiTraders.add(id, price);
				break;
			}
			default:
			{
				why = AiTraders.remove(id);
				break;
			}
		}
		if (why != null)
		{
			return refused(why);
		}
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("ok", true);
		m.put("error", null);
		m.put("traders", AiTraders.state());
		return AiConsole.json(m);
	}

	/** @return no price given: missing, {@code null} or an empty text */
	static boolean absent(Object raw)
	{
		return (raw == null) || ((raw instanceof String s) && s.isBlank());
	}

	/** @return the whole number within int of a JSON number or a text of digits, {@code null} for anything else (never an exception) */
	static Integer whole(Object raw)
	{
		if (raw instanceof Double d)
		{
			return !d.isNaN() && !d.isInfinite() && (d == Math.rint(d)) && (d >= Integer.MIN_VALUE) && (d <= Integer.MAX_VALUE) ? Integer.valueOf(d.intValue()) : null;
		}
		if ((raw instanceof String s) && WHOLE.matcher(s.trim()).matches())
		{
			final long n = Long.parseLong(s.trim());
			return (n >= Integer.MIN_VALUE) && (n <= Integer.MAX_VALUE) ? Integer.valueOf((int) n) : null;
		}
		return null;
	}

	private static String refused(String error)
	{
		final Map<String, Object> m = new LinkedHashMap<>();
		m.put("ok", false);
		m.put("error", error);
		return AiConsole.json(m);
	}
}
