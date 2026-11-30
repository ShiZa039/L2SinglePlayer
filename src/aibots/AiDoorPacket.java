/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * Core 27.11d (user 27.11: "no attack animation on the gates - for people, bots and machines"; quiz 27.11: "the core hook H13"): the
 * gates go to the client as gates (DoorInfo 0x4C + DoorStatusUpdate, as the classic Interlude cores send them), not as a static object
 * (StaticObjectInfo 0x99, what Mobius CT_0 sends) - the client then takes them as something to hit.
 * Logic file: the packet and its switch.
 */
package org.l2jmobius.gameserver.aibots;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;

import org.l2jmobius.commons.network.buffer.WriteBuffer;
import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.instance.Door;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.ServerPackets;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;
import org.l2jmobius.gameserver.network.serverpackets.StaticObjectInfo;

/**
 * The packet a door is shown with (hook H13 in {@code Door.sendInfo} / {@code Door.broadcastStatusUpdate}, ARCHITECTURE 18zo).
 * <ul>
 * <li><b>classic</b> (default): DoorInfo 0x4C - object id, door id, "can be hit by you" (the castle's siege zone active and the door
 * shows HP, or the core lets this player hit it), targetable 1, shut, max HP, HP, the same flag (the HP bar), the damage stage 0-6; the
 * core's DoorStatusUpdate follows it as before.</li>
 * <li><b>mobius</b>: the core's StaticObjectInfo 0x99 (back as it was).</li>
 * <li>The GM switches it: {@code //aibot doorpacket classic|mobius} (kept in {@code data\aibots\door_packet.txt}); every door is sent
 * again to the players near it.</li>
 * </ul>
 */
public final class AiDoorPacket
{
	private static final Logger LOGGER = Logger.getLogger(AiDoorPacket.class.getName());
	private static final Path FILE = Path.of("data", "aibots", "door_packet.txt");
	private static volatile Boolean _classic;

	private AiDoorPacket()
	{
	}

	/** Hook H13: the packet of this door for the players. */
	public static ServerPacket info(Door door)
	{
		return classic() ? new Info(door) : new StaticObjectInfo(door);
	}

	static boolean classic()
	{
		Boolean c = _classic;
		if (c == null)
		{
			c = true;
			try
			{
				if (Files.exists(FILE))
				{
					c = !"mobius".equalsIgnoreCase(Files.readString(FILE, StandardCharsets.UTF_8).trim());
				}
			}
			catch (Exception e)
			{
				LOGGER.warning("AiDoorPacket: cannot read " + FILE + ": " + e);
			}
			_classic = c;
		}
		return c;
	}

	/** The GM's switch: "classic" / "mobius"; the doors are sent again. @return the answer for the GM */
	static String set(String mode)
	{
		final boolean on = !"mobius".equalsIgnoreCase(mode == null ? "" : mode.trim());
		_classic = on;
		try
		{
			Files.createDirectories(FILE.getParent());
			Files.writeString(FILE, on ? "classic" : "mobius", StandardCharsets.UTF_8);
		}
		catch (Exception e)
		{
			LOGGER.warning("AiDoorPacket: cannot write " + FILE + ": " + e);
		}
		int n = 0;
		for (Door d : org.l2jmobius.gameserver.data.xml.DoorData.getInstance().getDoors())
		{
			if (!World.getVisibleObjects(d, Player.class).isEmpty())
			{
				d.broadcastStatusUpdate();
				n++;
			}
		}
		return "Двери показываются " + (on ? "как ворота (DoorInfo 0x4C, классика Interlude)" : "как статичный объект (StaticObjectInfo 0x99, как в Mobius)") + "; заново отправлено дверей: " + n + ". Нужен крючок H13 (сборка 09).";
	}

	/** DoorInfo 0x4C, the field order of the classic Interlude cores. */
	static final class Info extends ServerPacket
	{
		private final Door _door;

		Info(Door door)
		{
			_door = door;
		}

		@Override
		protected void writeImpl(GameClient client, WriteBuffer buffer)
		{
			final Player viewer = client == null ? null : client.getPlayer();
			final boolean hittable = _door.isEnemy() || ((viewer != null) && _door.isShowHp() && _door.isAutoAttackable(viewer));
			ServerPackets.DOOR_INFO.writeId(this, buffer);
			buffer.writeInt(_door.getObjectId());
			buffer.writeInt(_door.getId());
			buffer.writeInt(hittable);
			buffer.writeInt(1); // Targetable.
			buffer.writeInt(!_door.isOpen());
			buffer.writeInt(_door.getMaxHp());
			buffer.writeInt((int) _door.getCurrentHp());
			buffer.writeInt(hittable); // The HP bar.
			buffer.writeInt(_door.getDamage());
		}
	}
}
