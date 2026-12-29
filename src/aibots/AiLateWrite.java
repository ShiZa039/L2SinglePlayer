/*
 * L2_Bot_Build - AI bots for L2J Mobius CT_0 Interlude.
 * The review of 29.12: a state file changed from a bot's tick is written by a background thread, not by the tick.
 */
package org.l2jmobius.gameserver.aibots;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The deferred write of small state files (CLAUDE.md, section 2: a state file changed from the walk is not written by the bot's
 * thread). The one who changes its state in memory calls {@link #later} with the file and the way to get its text; a daemon
 * thread writes every file asked for at most once in {@value #EVERY_MS} ms, through a temporary file, and a shutdown hook writes
 * what is still waiting when the server stops. Before {@link #start} (a harness) the file is written at once, as it was.
 * <p>
 * Logic file (CLAUDE.md 2.3): JDK only.
 */
final class AiLateWrite
{
	private static final Logger LOGGER = Logger.getLogger(AiLateWrite.class.getName());
	static final long EVERY_MS = 5_000;
	private static final Map<Path, Supplier<String>> WAITING = new LinkedHashMap<>();
	private static Thread _writer;

	private AiLateWrite()
	{
	}

	/** Server start: from now on the writes wait for the writer thread. */
	static synchronized void start()
	{
		if (_writer != null)
		{
			return;
		}
		Runtime.getRuntime().addShutdownHook(new Thread(AiLateWrite::flush, "AiLateWrite-shutdown"));
		_writer = new Thread(() ->
		{
			while (true)
			{
				try
				{
					Thread.sleep(EVERY_MS);
					flush();
				}
				catch (InterruptedException e)
				{
					return;
				}
				catch (Throwable e)
				{
					LOGGER.log(Level.WARNING, "AiLateWrite: a deferred write failed: " + e);
				}
			}
		}, "AiLateWrite-writer");
		_writer.setDaemon(true);
		_writer.start();
	}

	/**
	 * The file is to be written with the text {@code text} gives at the moment of the write (the newest state, however many
	 * times it was asked for meanwhile).
	 */
	static void later(Path file, Supplier<String> text)
	{
		synchronized (AiLateWrite.class)
		{
			if (_writer != null)
			{
				WAITING.put(file, text);
				return;
			}
		}
		write(file, text.get());
	}

	/** Writes everything that waits (the writer thread, the shutdown hook, a harness). */
	static void flush()
	{
		final Map<Path, Supplier<String>> due;
		synchronized (AiLateWrite.class)
		{
			due = new LinkedHashMap<>(WAITING);
			WAITING.clear();
		}
		for (Map.Entry<Path, Supplier<String>> e : due.entrySet())
		{
			try
			{
				write(e.getKey(), e.getValue().get());
			}
			catch (RuntimeException ex)
			{
				LOGGER.log(Level.WARNING, "AiLateWrite: cannot write " + e.getKey() + ": " + ex);
			}
		}
	}

	/** @return how many files wait for the writer */
	static synchronized int waiting()
	{
		return WAITING.size();
	}

	private static void write(Path file, String text)
	{
		try
		{
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			final Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tmp, text, StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
		}
		catch (IOException e)
		{
			LOGGER.log(Level.WARNING, "AiLateWrite: cannot write " + file + ": " + e.getMessage());
		}
	}
}
