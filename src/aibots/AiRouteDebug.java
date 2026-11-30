/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * In-game debugger of learned routes (U4a): shows the trails as ground markers for one GM and lets him re-walk a part of a route.
 */
package org.l2jmobius.gameserver.aibots;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicInteger;

import org.l2jmobius.commons.network.buffer.WriteBuffer;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.ServerPackets;
import org.l2jmobius.gameserver.network.serverpackets.DeleteObject;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

/**
 * Route debugger, {@code //aibot rdbg}. Everything is client-side only: the markers are fake ground items sent to this GM alone
 * (no world objects, nobody else sees them, nothing can be picked up). The item count of a marker is the point number of the route.
 * <p>
 * Edit flow: select a route - stand where it goes wrong - "record from here" (snaps to the nearest route point) - walk the right way -
 * "finish here" (snaps to the nearest route point again) - preview - save. The part between the two points is replaced by the walked
 * trail; the route start and its target stay. The last save can be undone.
 */
final class AiRouteDebug
{
	/** Routes with a point this close to the GM are shown. */
	private static final int VIEW_RADIUS = 6000;
	/** The view is redrawn when the GM moved this far from where it was drawn. */
	private static final int REDRAW_MOVE = 2500;
	private static final int STEP_OTHER = 220;
	private static final int STEP_SELECTED = 80;
	/** Recorded trail: a point every this many units. */
	private static final int REC_STEP = 120;
	/** A route point counts as "here" when it is this close. */
	private static final int SNAP_MAX = 1500;
	private static final int MAX_MARKERS = 1200;
	private static final int TICK_MS = 500;

	// Marker looks (item ids checked in kb\items.json, all stackable so the count is shown).
	private static final int ITEM_ROUTE = 1458; // Crystal: D-Grade - other routes
	private static final int ITEM_SELECTED = 1461; // Crystal: A-Grade - the selected route
	private static final int ITEM_OLD_PART = 1462; // Crystal: S Grade - the part that will be replaced
	private static final int ITEM_NEW_PART = 57; // Adena - your new trail
	private static final int ITEM_TARGET = 2132; // Gemstone B - the end of a route (its target)

	/** Fake object ids, far above the ids the server gives out. */
	private static final AtomicInteger NEXT_ID = new AtomicInteger(0x7E000000);
	private static final Map<Integer, Session> SESSIONS = new ConcurrentHashMap<>();

	private static final class Session
	{
		final Player gm;
		final List<Integer> ids = new ArrayList<>();
		boolean shown;
		int cx;
		int cy;
		AiLearned.Route sel;
		/** Recording: route point index where it starts (-1 = not recording). */
		int from = -1;
		final List<int[]> rec = new ArrayList<>();
		/** Preview after "finish": new points of the whole route (null = no preview). */
		List<int[]> preview;
		int prevFrom;
		int prevTo;
		/** Last save: the route before it and after it. */
		AiLearned.Route undoOld;
		AiLearned.Route undoNew;
		boolean confirmDelete;
		ScheduledFuture<?> task;

		Session(Player gm)
		{
			this.gm = gm;
		}
	}

	/** SpawnItem (0x0B) with our own object id and position - the client draws an item on the ground. */
	private static final class Marker extends ServerPacket
	{
		private final int _id;
		private final int _item;
		private final int _x;
		private final int _y;
		private final int _z;
		private final int _count;

		Marker(int id, int item, int x, int y, int z, int count)
		{
			_id = id;
			_item = item;
			_x = x;
			_y = y;
			_z = z;
			_count = count;
		}

		@Override
		protected void writeImpl(GameClient client, WriteBuffer buffer)
		{
			ServerPackets.SPAWN_ITEM.writeId(this, buffer);
			buffer.writeInt(_id);
			buffer.writeInt(_item);
			buffer.writeInt(_x);
			buffer.writeInt(_y);
			buffer.writeInt(_z);
			buffer.writeInt(1); // stackable: show the count
			buffer.writeInt(Math.max(1, _count));
			buffer.writeInt(0);
		}
	}

	private AiRouteDebug()
	{
	}

	// ---------------------------------------------------------------- command

	/** {@code //aibot rdbg [action] [arg]}; no action = open the panel. */
	static void command(Player gm, String action, String arg)
	{
		final Session s = SESSIONS.computeIfAbsent(gm.getObjectId(), k -> new Session(gm));
		synchronized (s)
		{
			commandLocked(s, action, arg);
		}
	}

	private static void commandLocked(Session s, String action, String arg)
	{
		final Player gm = s.gm;
		final String a = action == null ? "" : action.toLowerCase();
		if (!a.equals("del") && !a.equals("delyes"))
		{
			s.confirmDelete = false;
		}
		switch (a)
		{
			case "on" -> show(s);
			case "off" -> stop(s);
			case "redraw" -> redraw(s);
			case "near" -> select(s, nearestRoute(gm.getX(), gm.getY()));
			case "sel" -> select(s, byTime(arg));
			case "unsel" -> select(s, null);
			case "rec" -> startRecording(s);
			case "fin" -> finishRecording(s);
			case "cancel" -> cancel(s);
			case "save" -> save(s);
			case "undo" -> undo(s);
			case "del" -> s.confirmDelete = s.sel != null;
			case "delyes" -> delete(s);
			default ->
			{
				// Just the panel.
			}
		}
		panel(s);
	}

	private static void show(Session s)
	{
		s.shown = true;
		if (s.task == null)
		{
			s.task = ThreadPool.scheduleAtFixedRate(() -> tick(s), TICK_MS, TICK_MS);
		}
		redraw(s);
	}

	/** Hides everything and forgets the session. */
	private static void stop(Session s)
	{
		clear(s);
		s.shown = false;
		s.from = -1;
		s.rec.clear();
		s.preview = null;
		if (s.task != null)
		{
			s.task.cancel(false);
			s.task = null;
		}
	}

	private static void select(Session s, AiLearned.Route route)
	{
		if (s.from >= 0)
		{
			s.gm.sendMessage("Сначала закончите или отмените запись.");
			return;
		}
		s.sel = route;
		s.preview = null;
		if (route == null)
		{
			s.gm.sendMessage("Маршрут не найден рядом (до " + VIEW_RADIUS + ").");
		}
		if (!s.shown)
		{
			show(s);
		}
		else
		{
			redraw(s);
		}
	}

	private static void startRecording(Session s)
	{
		if (s.sel == null)
		{
			s.gm.sendMessage("Сначала выберите маршрут.");
			return;
		}
		final int i = nearestPoint(s.sel, s.gm.getX(), s.gm.getY());
		if (i < 0)
		{
			s.gm.sendMessage("Вы дальше " + SNAP_MAX + " от выбранного маршрута - подойдите к месту, откуда путь неправильный.");
			return;
		}
		s.preview = null;
		s.from = i;
		s.rec.clear();
		s.rec.add(s.sel.pts().get(i).clone());
		if (!s.shown)
		{
			show(s);
		}
		else
		{
			redraw(s);
		}
		s.gm.sendMessage("Запись с точки #" + (i + 1) + ". Идите правильным путём и нажмите «Закончить» там, где он снова встречается с маршрутом.");
	}

	private static void finishRecording(Session s)
	{
		if ((s.from < 0) || (s.sel == null))
		{
			return;
		}
		addSample(s, true);
		final List<int[]> pts = s.sel.pts();
		final int j = nearestPoint(s.sel, s.gm.getX(), s.gm.getY());
		if (j < 0)
		{
			s.gm.sendMessage("Вы дальше " + SNAP_MAX + " от маршрута - дойдите до места, где правильный путь снова встречается с ним.");
			return;
		}
		if (j == s.from)
		{
			s.gm.sendMessage("Конец совпал с началом (точка #" + (j + 1) + "). Дойдите дальше по маршруту.");
			return;
		}
		List<int[]> trail = new ArrayList<>(s.rec);
		int a = s.from;
		int b = j;
		if (b < a)
		{
			// Walked against the route direction: turn the trail around.
			final List<int[]> rev = new ArrayList<>();
			for (int k = trail.size() - 1; k >= 0; k--)
			{
				rev.add(trail.get(k));
			}
			trail = rev;
			a = j;
			b = s.from;
		}
		final List<int[]> out = new ArrayList<>(pts.subList(0, a + 1));
		for (int[] p : trail)
		{
			final int[] last = out.get(out.size() - 1);
			if (Math.hypot(p[0] - last[0], p[1] - last[1]) >= REC_STEP)
			{
				out.add(p);
			}
		}
		for (int k = b; k < pts.size(); k++)
		{
			final int[] p = pts.get(k);
			final int[] last = out.get(out.size() - 1);
			if ((k == (pts.size() - 1)) || (Math.hypot(p[0] - last[0], p[1] - last[1]) >= 60))
			{
				out.add(p);
			}
		}
		s.preview = out;
		s.prevFrom = a;
		s.prevTo = b;
		s.from = -1;
		s.rec.clear();
		redraw(s);
		s.gm.sendMessage("Предпросмотр: точки #" + (a + 1) + "–#" + (b + 1) + " (" + (int) length(pts.subList(a, b + 1)) + ") заменятся вашим путём. Сохранить или отменить - в панели.");
	}

	private static void cancel(Session s)
	{
		s.from = -1;
		s.rec.clear();
		s.preview = null;
		redraw(s);
	}

	private static void save(Session s)
	{
		if ((s.preview == null) || (s.sel == null))
		{
			return;
		}
		final AiLearned.Route old = s.sel;
		final AiLearned.Route edited = new AiLearned.Route(old.to(), old.npcId(), old.x(), old.y(), old.z(), s.gm.getName(), "edited", System.currentTimeMillis(), s.preview);
		if (!AiLearned.swap(old, edited))
		{
			s.gm.sendMessage("Маршрут изменился, пока вы его правили (сервер перезаписал). Выберите его заново.");
			s.sel = null;
			s.preview = null;
			redraw(s);
			return;
		}
		s.undoOld = old;
		s.undoNew = edited;
		s.sel = edited;
		s.preview = null;
		redraw(s);
		s.gm.sendMessage("Сохранено: маршрут к " + old.to() + ", " + edited.pts().size() + " точек. Боты пойдут по нему сразу.");
	}

	private static void undo(Session s)
	{
		if ((s.undoOld == null) || !AiLearned.swap(s.undoNew, s.undoOld))
		{
			s.gm.sendMessage("Нечего отменять.");
			s.undoOld = null;
			return;
		}
		s.sel = s.undoOld;
		s.undoOld = null;
		s.undoNew = null;
		s.preview = null;
		redraw(s);
		s.gm.sendMessage("Последнее сохранение отменено.");
	}

	private static void delete(Session s)
	{
		if ((s.sel != null) && AiLearned.removeRoute(s.sel))
		{
			s.gm.sendMessage("Маршрут к " + s.sel.to() + " удалён.");
		}
		s.sel = null;
		s.preview = null;
		s.confirmDelete = false;
		s.undoOld = null;
		s.undoNew = null;
		redraw(s);
	}

	// ---------------------------------------------------------------- tick and drawing

	private static void tick(Session s)
	{
		synchronized (s)
		{
			tickLocked(s);
		}
	}

	private static void tickLocked(Session s)
	{
		if (s.gm.isOnlineInt() != 1)
		{
			stop(s);
			SESSIONS.remove(s.gm.getObjectId());
			return;
		}
		if (s.from >= 0)
		{
			addSample(s, false);
		}
		if (s.shown && (Math.hypot(s.gm.getX() - s.cx, s.gm.getY() - s.cy) > REDRAW_MOVE))
		{
			redraw(s);
		}
	}

	/** Adds the GM position to the recorded trail and draws it at once. */
	private static void addSample(Session s, boolean force)
	{
		final int[] p = new int[]
		{
			s.gm.getX(),
			s.gm.getY(),
			s.gm.getZ()
		};
		final int[] last = s.rec.isEmpty() ? null : s.rec.get(s.rec.size() - 1);
		if ((last == null) || (Math.hypot(p[0] - last[0], p[1] - last[1]) >= (force ? 30 : REC_STEP)))
		{
			s.rec.add(p);
			if (s.shown)
			{
				put(s, ITEM_NEW_PART, p[0], p[1], p[2], s.rec.size());
			}
		}
	}

	private static void redraw(Session s)
	{
		clear(s);
		s.cx = s.gm.getX();
		s.cy = s.gm.getY();
		if (!s.shown)
		{
			return;
		}
		// The selected route (or its preview) first - it must fit under the marker limit.
		if (s.sel != null)
		{
			if (s.preview != null)
			{
				drawLine(s, s.sel.pts().subList(s.prevFrom, s.prevTo + 1), ITEM_OLD_PART, STEP_SELECTED, s.prevFrom);
				drawLine(s, s.preview, ITEM_SELECTED, STEP_SELECTED, 0);
				drawNewPart(s);
			}
			else
			{
				drawLine(s, s.sel.pts(), ITEM_SELECTED, STEP_SELECTED, 0);
			}
			final int[] end = s.sel.pts().get(s.sel.pts().size() - 1);
			put(s, ITEM_TARGET, end[0], end[1], end[2], s.sel.pts().size());
		}
		for (int[] p : s.rec)
		{
			put(s, ITEM_NEW_PART, p[0], p[1], p[2], 1);
		}
		for (AiLearned.Route r : nearRoutes(s.cx, s.cy))
		{
			if (r != s.sel)
			{
				drawLine(s, r.pts(), ITEM_ROUTE, STEP_OTHER, 0);
				final int[] end = r.pts().get(r.pts().size() - 1);
				put(s, ITEM_TARGET, end[0], end[1], end[2], r.pts().size());
			}
		}
	}

	/** Preview: the new part (between prevFrom and the first old point after it) in adena. */
	private static void drawNewPart(Session s)
	{
		final int tail = s.sel.pts().size() - s.prevTo;
		final int endIdx = s.preview.size() - tail;
		for (int k = s.prevFrom + 1; (k < endIdx) && (k < s.preview.size()); k++)
		{
			final int[] p = s.preview.get(k);
			put(s, ITEM_NEW_PART, p[0], p[1], p[2], k + 1);
		}
	}

	/** Markers along a polyline, only near the GM; count = number of the route point the marker follows. */
	private static void drawLine(Session s, List<int[]> pts, int item, int step, int firstIndex)
	{
		for (int i = 0; i < pts.size(); i++)
		{
			final int[] a = pts.get(i);
			if (i == (pts.size() - 1))
			{
				if (near(s, a))
				{
					put(s, item, a[0], a[1], a[2], firstIndex + i + 1);
				}
				break;
			}
			final int[] b = pts.get(i + 1);
			final double len = Math.hypot(b[0] - a[0], b[1] - a[1]);
			final int n = Math.max(1, (int) (len / step));
			for (int k = 0; k < n; k++)
			{
				final double t = (double) k / n;
				final int x = (int) (a[0] + ((b[0] - a[0]) * t));
				final int y = (int) (a[1] + ((b[1] - a[1]) * t));
				final int z = (int) (a[2] + ((b[2] - a[2]) * t));
				if (Math.hypot(x - s.cx, y - s.cy) <= VIEW_RADIUS)
				{
					put(s, item, x, y, z, firstIndex + i + 1);
				}
			}
		}
	}

	private static boolean near(Session s, int[] p)
	{
		return Math.hypot(p[0] - s.cx, p[1] - s.cy) <= VIEW_RADIUS;
	}

	private static void put(Session s, int item, int x, int y, int z, int count)
	{
		if (s.ids.size() >= MAX_MARKERS)
		{
			return;
		}
		final int id = NEXT_ID.getAndIncrement();
		s.ids.add(id);
		s.gm.sendPacket(new Marker(id, item, x, y, z + 8, count));
	}

	private static void clear(Session s)
	{
		for (int id : s.ids)
		{
			s.gm.sendPacket(new DeleteObject(id));
		}
		s.ids.clear();
	}

	// ---------------------------------------------------------------- routes

	private static List<AiLearned.Route> nearRoutes(int x, int y)
	{
		final List<AiLearned.Route> out = new ArrayList<>();
		for (AiLearned.Route r : AiLearned.routes())
		{
			for (int[] p : r.pts())
			{
				if (Math.hypot(p[0] - x, p[1] - y) <= VIEW_RADIUS)
				{
					out.add(r);
					break;
				}
			}
		}
		return out;
	}

	private static AiLearned.Route nearestRoute(int x, int y)
	{
		AiLearned.Route best = null;
		double bestDist = VIEW_RADIUS;
		for (AiLearned.Route r : AiLearned.routes())
		{
			for (int[] p : r.pts())
			{
				final double d = Math.hypot(p[0] - x, p[1] - y);
				if (d < bestDist)
				{
					bestDist = d;
					best = r;
				}
			}
		}
		return best;
	}

	private static AiLearned.Route byTime(String arg)
	{
		if (arg == null)
		{
			return null;
		}
		for (AiLearned.Route r : AiLearned.routes())
		{
			if (String.valueOf(r.time()).equals(arg))
			{
				return r;
			}
		}
		return null;
	}

	/** @return index of the route point nearest to (x, y), or -1 if farther than {@value #SNAP_MAX} */
	private static int nearestPoint(AiLearned.Route r, int x, int y)
	{
		int best = -1;
		double bestDist = SNAP_MAX;
		for (int i = 0; i < r.pts().size(); i++)
		{
			final double d = Math.hypot(r.pts().get(i)[0] - x, r.pts().get(i)[1] - y);
			if (d < bestDist)
			{
				bestDist = d;
				best = i;
			}
		}
		return best;
	}

	private static double length(List<int[]> pts)
	{
		double len = 0;
		for (int i = 1; i < pts.size(); i++)
		{
			len += Math.hypot(pts.get(i)[0] - pts.get(i - 1)[0], pts.get(i)[1] - pts.get(i - 1)[1]);
		}
		return len;
	}

	// ---------------------------------------------------------------- panel

	private static String button(String text, String cmd)
	{
		return "<a action=\"bypass -h admin_aibot rdbg " + cmd + "\">" + text + "</a>";
	}

	private static void panel(Session s)
	{
		final StringBuilder sb = new StringBuilder(4000);
		sb.append("<html><title>Отладчик маршрутов</title><body>");
		sb.append("Показ: <font color=LEVEL>").append(s.shown ? "ВКЛ" : "ВЫКЛ").append("</font> &nbsp; ");
		sb.append(s.shown ? button("Скрыть", "off") : button("Показать", "on")).append(" &nbsp; ").append(button("Обновить", "redraw")).append("<br>");
		if (s.from >= 0)
		{
			sb.append("<br><font color=LEVEL>Идёт запись</font> с точки #").append(s.from + 1).append(", записано ").append(s.rec.size()).append(" точек.<br>");
			sb.append("Идите правильным путём (адена на земле - ваш след). Где путь снова встретился с маршрутом:<br>");
			sb.append(button("[Закончить здесь]", "fin")).append(" &nbsp; ").append(button("[Отмена]", "cancel")).append("<br>");
		}
		else if (s.preview != null)
		{
			sb.append("<br><font color=LEVEL>Предпросмотр</font>: точки #").append(s.prevFrom + 1).append("–#").append(s.prevTo + 1);
			sb.append(" (кристаллы S) заменятся вашим путём (адена).<br>Было ").append(s.sel.pts().size()).append(" точек, станет ").append(s.preview.size()).append(".<br>");
			sb.append(button("[Сохранить]", "save")).append(" &nbsp; ").append(button("[Отмена]", "cancel")).append("<br>");
		}
		if (s.sel != null)
		{
			final AiLearned.Route r = s.sel;
			final int i = nearestPoint(r, s.gm.getX(), s.gm.getY());
			sb.append("<br>Выбран: <font color=LEVEL>").append(r.to()).append("</font><br>");
			sb.append(r.pts().size()).append(" точек, длина ").append((int) length(r.pts())).append(", ").append(r.how()).append(" (").append(r.by()).append(")<br>");
			sb.append("Ближайшая к вам точка: ").append(i < 0 ? "далеко" : "#" + (i + 1)).append("<br>");
			if ((s.from < 0) && (s.preview == null))
			{
				sb.append(button("[Записать участок отсюда]", "rec")).append("<br>");
				sb.append(s.confirmDelete ? "Точно удалить? " + button("[Да, удалить]", "delyes") + " " + button("[Нет]", "") : button("[Удалить маршрут]", "del"));
				sb.append(" &nbsp; ").append(button("[Снять выбор]", "unsel")).append("<br>");
			}
		}
		if (s.undoOld != null)
		{
			sb.append(button("[Отменить последнее сохранение]", "undo")).append("<br>");
		}
		if (s.from < 0)
		{
			final List<AiLearned.Route> near = nearRoutes(s.gm.getX(), s.gm.getY());
			sb.append("<br>Маршрутов рядом: ").append(near.size()).append(" &nbsp; ").append(button("[Ближайший]", "near")).append("<br>");
			int n = 0;
			for (AiLearned.Route r : near)
			{
				if (++n > 12)
				{
					sb.append("...и ещё ").append(near.size() - 12).append("<br>");
					break;
				}
				sb.append(n).append(". ").append(button(r.to(), "sel " + r.time())).append(" - ").append(r.pts().size()).append(" т.<br>");
			}
		}
		sb.append("<br><font color=808080>Кристалл D - маршруты, A - выбранный, S - заменяемый участок, адена - ваш путь, самоцвет B - цель. Число на предмете = номер точки.</font>");
		sb.append("</body></html>");
		final NpcHtmlMessage msg = new NpcHtmlMessage(0);
		msg.setHtml(sb.toString());
		s.gm.sendPacket(msg);
	}
}
